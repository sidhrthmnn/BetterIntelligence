package com.betterintelligence.cloud

import android.net.Uri
import android.util.Base64
import com.betterintelligence.engine.ChatTurn
import com.betterintelligence.grounding.EvidenceSource
import com.betterintelligence.grounding.GroundingPolicy
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-provider cloud LLM HTTP/SSE client supporting native web search, live model discovery,
 * vision attachments, and redacted error handling.
 */
internal class CloudLlmClient(
    private val httpClient: OkHttpClient = defaultClient()
) {
    suspend fun generateStream(
        request: CloudChatRequest,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse = withContext(Dispatchers.IO) {
        val base = request.baseUrl.trim().trimEnd('/')
        require(GroundingPolicy.publicHttpsUrl(base)) {
            "Cloud endpoint must be a public HTTPS URL."
        }
        try {
            when (request.provider) {
                CloudProviderId.OPENAI -> streamOpenAi(request, base, onToken)
                CloudProviderId.ANTHROPIC -> streamAnthropic(request, base, onToken)
                CloudProviderId.GEMINI -> streamGemini(request, base, onToken)
                CloudProviderId.XAI -> streamXai(request, base, onToken)
                else -> streamOpenAiCompatible(request, base, onToken)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Exception) {
            com.betterintelligence.reportRecoverable("Cloud request", t)
            throw CloudApiException(sanitizeError(t.message, request.apiKey), t)
        }
    }

    suspend fun fetchModels(
        provider: CloudProviderId,
        baseUrl: String,
        apiKey: String
    ): List<String> = withContext(Dispatchers.IO) {
        if (!provider.supportsFetchModels) return@withContext provider.presetModels
        val base = baseUrl.trim().trimEnd('/')
        require(GroundingPolicy.publicHttpsUrl(base)) { "Endpoint must be a public HTTPS URL." }
        val url = "$base/models"
        val builder = Request.Builder().url(url).get()
        when (provider) {
            CloudProviderId.ANTHROPIC -> builder
                .header("x-api-key", apiKey)
                .header("anthropic-version", ANTHROPIC_VERSION)
            CloudProviderId.GEMINI -> builder.header("x-goog-api-key", apiKey)
            else -> builder.header("Authorization", "Bearer $apiKey")
        }
        if (provider == CloudProviderId.OPENROUTER) {
            builder.header("HTTP-Referer", OPENROUTER_REFERER).header("X-Title", APP_TITLE)
        }
        val response = awaitCall(httpClient.newCall(builder.build()))
        response.use { res ->
            val bodyText = res.body?.string().orEmpty()
            if (!res.isSuccessful) {
                throw CloudApiException(formatHttpError(res.code, bodyText, apiKey))
            }
            parseModelsList(provider, bodyText).ifEmpty { provider.presetModels }
        }
    }

    suspend fun testConnection(
        provider: CloudProviderId,
        baseUrl: String,
        apiKey: String,
        modelId: String
    ): Result<String> = runCatching {
        val cleanModel = modelId.trim().ifBlank { provider.defaultModel }
        require(cleanModel.isNotBlank()) { "Enter a model ID to test." }
        val response = generateStream(
            CloudChatRequest(
                provider = provider,
                modelId = cleanModel,
                baseUrl = baseUrl,
                apiKey = apiKey,
                systemPrompt = "Reply with OK.",
                history = emptyList(),
                userMessage = "Reply OK.",
                enableWebSearch = false,
                temperature = 0f,
                maxOutputTokens = 16
            )
        ) {}
        if (response.text.isBlank()) "Connected to ${provider.displayName} ($cleanModel)"
        else "Connected · ${provider.shortName} ($cleanModel)"
    }

    private suspend fun streamOpenAi(
        request: CloudChatRequest,
        base: String,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse {
        val payload = buildOpenAiResponsesPayload(request)
        val httpRequest = Request.Builder()
            .url("$base/responses")
            .header("Authorization", "Bearer ${request.apiKey}")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val response = awaitCall(httpClient.newCall(httpRequest))
        response.use { res ->
            if (res.code == 404 || res.code == 405) {
                return streamOpenAiCompatible(request, base, onToken)
            }
            if (!res.isSuccessful) {
                val errBody = res.body?.string().orEmpty()
                throw CloudApiException(formatHttpError(res.code, errBody, request.apiKey))
            }
            val buffer = StringBuilder()
            val sources = LinkedHashMap<String, EvidenceSource>()
            var resolvedModel = request.modelId
            var sawWebSearch = false
            val source = res.body?.source() ?: throw CloudApiException("Empty response stream.")
            while (!source.exhausted()) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                val type = obj.optString("type")
                when (type) {
                    "response.output_text.delta" -> {
                        val delta = obj.optString("delta")
                        if (delta.isNotEmpty()) {
                            buffer.append(delta)
                            onToken(delta)
                        }
                    }
                    "response.web_search_call.in_progress",
                    "response.web_search_call.searching",
                    "response.web_search_call.completed" -> sawWebSearch = true
                    "response.content_part.done",
                    "response.output_item.done" -> {
                        extractOpenAiResponsesCitations(obj, sources)
                        if (obj.optJSONObject("item")?.optString("type") == "web_search_call") {
                            sawWebSearch = true
                        }
                    }
                    "response.completed" -> {
                        val respObj = obj.optJSONObject("response")
                        if (respObj != null) {
                            resolvedModel = respObj.optString("model").ifBlank { resolvedModel }
                            val outputArr = respObj.optJSONArray("output")
                            if (outputArr != null) {
                                for (i in 0 until outputArr.length()) {
                                    val item = outputArr.optJSONObject(i) ?: continue
                                    if (item.optString("type") == "web_search_call") sawWebSearch = true
                                    extractOpenAiItemCitations(item, sources)
                                }
                            }
                        }
                    }
                    "error" -> {
                        val msg = obj.optJSONObject("error")?.optString("message") ?: obj.optString("message")
                        if (msg.isNotBlank()) throw CloudApiException(sanitizeError(msg, request.apiKey))
                    }
                }
            }
            return CloudChatResponse(
                text = buffer.toString().trim(),
                modelId = resolvedModel,
                provider = request.provider,
                sources = finalizeSources(sources.values.toList()),
                usedWebSearch = sawWebSearch || (request.enableWebSearch && sources.isNotEmpty())
            )
        }
    }

    private suspend fun streamAnthropic(
        request: CloudChatRequest,
        base: String,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse {
        val payload = buildAnthropicPayload(request)
        val httpRequest = Request.Builder()
            .url("$base/messages")
            .header("x-api-key", request.apiKey)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val response = awaitCall(httpClient.newCall(httpRequest))
        response.use { res ->
            if (!res.isSuccessful) {
                val errBody = res.body?.string().orEmpty()
                throw CloudApiException(formatHttpError(res.code, errBody, request.apiKey))
            }
            val buffer = StringBuilder()
            val sources = LinkedHashMap<String, EvidenceSource>()
            var resolvedModel = request.modelId
            var sawWebSearch = false
            val streamSource = res.body?.source() ?: throw CloudApiException("Empty response stream.")
            while (!streamSource.exhausted()) {
                currentCoroutineContext().ensureActive()
                val line = streamSource.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                when (obj.optString("type")) {
                    "message_start" -> {
                        resolvedModel = obj.optJSONObject("message")?.optString("model").orEmpty().ifBlank { resolvedModel }
                    }
                    "content_block_start" -> {
                        val block = obj.optJSONObject("content_block")
                        if (block != null) {
                            val blockType = block.optString("type")
                            if (blockType == "server_tool_use" && block.optString("name") == "web_search") {
                                sawWebSearch = true
                            }
                            if (blockType == "web_search_tool_result") {
                                sawWebSearch = true
                                val content = block.optJSONArray("content")
                                if (content != null) {
                                    for (i in 0 until content.length()) {
                                        val entry = content.optJSONObject(i) ?: continue
                                        addEvidenceSource(
                                            sources = sources,
                                            url = entry.optString("url"),
                                            title = entry.optString("title"),
                                            excerpt = entry.optString("page_age")
                                        )
                                    }
                                }
                            }
                        }
                    }
                    "content_block_delta" -> {
                        val delta = obj.optJSONObject("delta") ?: continue
                        when (delta.optString("type")) {
                            "text_delta" -> {
                                val text = delta.optString("text")
                                if (text.isNotEmpty()) {
                                    buffer.append(text)
                                    onToken(text)
                                }
                            }
                            "citations_delta" -> {
                                val citation = delta.optJSONObject("citation")
                                if (citation != null) {
                                    addEvidenceSource(
                                        sources = sources,
                                        url = citation.optString("url"),
                                        title = citation.optString("title"),
                                        excerpt = citation.optString("cited_text")
                                    )
                                }
                            }
                        }
                    }
                    "error" -> {
                        val msg = obj.optJSONObject("error")?.optString("message") ?: obj.optString("message")
                        if (msg.isNotBlank()) throw CloudApiException(sanitizeError(msg, request.apiKey))
                    }
                }
            }
            return CloudChatResponse(
                text = buffer.toString().trim(),
                modelId = resolvedModel,
                provider = request.provider,
                sources = finalizeSources(sources.values.toList()),
                usedWebSearch = sawWebSearch || sources.isNotEmpty()
            )
        }
    }

    private suspend fun streamGemini(
        request: CloudChatRequest,
        base: String,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse {
        val payload = buildGeminiPayload(request)
        val encodedModel = Uri.encode(request.modelId)
        val httpRequest = Request.Builder()
            .url("$base/models/$encodedModel:streamGenerateContent?alt=sse")
            .header("x-goog-api-key", request.apiKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val response = awaitCall(httpClient.newCall(httpRequest))
        response.use { res ->
            if (!res.isSuccessful) {
                val errBody = res.body?.string().orEmpty()
                throw CloudApiException(formatHttpError(res.code, errBody, request.apiKey))
            }
            val buffer = StringBuilder()
            val sources = LinkedHashMap<String, EvidenceSource>()
            var sawWebSearch = false
            val streamSource = res.body?.source() ?: throw CloudApiException("Empty response stream.")
            while (!streamSource.exhausted()) {
                currentCoroutineContext().ensureActive()
                val line = streamSource.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                val err = obj.optJSONObject("error")
                if (err != null) {
                    throw CloudApiException(sanitizeError(err.optString("message"), request.apiKey))
                }
                val candidates = obj.optJSONArray("candidates") ?: continue
                val candidate = candidates.optJSONObject(0) ?: continue
                val parts = candidate.optJSONObject("content")?.optJSONArray("parts")
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val text = parts.optJSONObject(i)?.optString("text").orEmpty()
                        if (text.isNotEmpty()) {
                            buffer.append(text)
                            onToken(text)
                        }
                    }
                }
                val groundingMeta = candidate.optJSONObject("groundingMetadata")
                if (groundingMeta != null) {
                    val queries = groundingMeta.optJSONArray("webSearchQueries")
                    if (queries != null && queries.length() > 0) sawWebSearch = true
                    val chunks = groundingMeta.optJSONArray("groundingChunks")
                    if (chunks != null) {
                        for (i in 0 until chunks.length()) {
                            val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                            sawWebSearch = true
                            addEvidenceSource(
                                sources = sources,
                                url = web.optString("uri"),
                                title = web.optString("title")
                            )
                        }
                    }
                }
            }
            return CloudChatResponse(
                text = buffer.toString().trim(),
                modelId = request.modelId,
                provider = request.provider,
                sources = finalizeSources(sources.values.toList()),
                usedWebSearch = sawWebSearch || sources.isNotEmpty()
            )
        }
    }

    private suspend fun streamXai(
        request: CloudChatRequest,
        base: String,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse {
        val payload = buildOpenAiCompatiblePayload(request, includeXaiSearch = request.enableWebSearch)
        return runCatching {
            executeOpenAiCompatibleStream(request, base, payload, onToken)
        }.recoverCatching { err ->
            if (request.enableWebSearch && err is CloudApiException && err.httpCode in setOf(400, 422)) {
                executeOpenAiCompatibleStream(
                    request,
                    base,
                    buildOpenAiCompatiblePayload(request, includeXaiSearch = false),
                    onToken
                )
            } else {
                throw err
            }
        }.getOrThrow()
    }

    private suspend fun streamOpenAiCompatible(
        request: CloudChatRequest,
        base: String,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse {
        val payload = buildOpenAiCompatiblePayload(request, includeXaiSearch = false)
        return executeOpenAiCompatibleStream(request, base, payload, onToken)
    }

    private suspend fun executeOpenAiCompatibleStream(
        request: CloudChatRequest,
        base: String,
        payload: JSONObject,
        onToken: suspend (String) -> Unit
    ): CloudChatResponse {
        val builder = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer ${request.apiKey}")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (request.provider == CloudProviderId.OPENROUTER) {
            builder.header("HTTP-Referer", OPENROUTER_REFERER).header("X-Title", APP_TITLE)
        }
        val response = awaitCall(httpClient.newCall(builder.build()))
        response.use { res ->
            if (!res.isSuccessful) {
                val errBody = res.body?.string().orEmpty()
                throw CloudApiException(formatHttpError(res.code, errBody, request.apiKey), httpCode = res.code)
            }
            val buffer = StringBuilder()
            val sources = LinkedHashMap<String, EvidenceSource>()
            var resolvedModel = request.modelId
            val contentType = res.header("Content-Type").orEmpty()
            if (!contentType.contains("event-stream", ignoreCase = true) &&
                contentType.contains("json", ignoreCase = true)
            ) {
                val bodyText = res.body?.string().orEmpty()
                val obj = runCatching { JSONObject(bodyText) }.getOrNull()
                if (obj != null) {
                    obj.optJSONObject("error")?.let { err ->
                        throw CloudApiException(sanitizeError(err.optString("message"), request.apiKey))
                    }
                    resolvedModel = obj.optString("model").ifBlank { resolvedModel }
                    extractTopLevelCitations(obj, sources)
                    val message = obj.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
                    val text = message?.optString("content").orEmpty()
                    if (text.isNotEmpty()) {
                        buffer.append(text)
                        onToken(text)
                    }
                    extractAnnotationCitations(message?.optJSONArray("annotations"), sources)
                    return CloudChatResponse(
                        text = buffer.toString().trim(),
                        modelId = resolvedModel,
                        provider = request.provider,
                        sources = finalizeSources(sources.values.toList()),
                        usedWebSearch = sources.isNotEmpty() || (request.provider == CloudProviderId.PERPLEXITY)
                    )
                }
            }
            val streamSource = res.body?.source() ?: throw CloudApiException("Empty response stream.")
            while (!streamSource.exhausted()) {
                currentCoroutineContext().ensureActive()
                val line = streamSource.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val obj = runCatching { JSONObject(data) }.getOrNull() ?: continue
                obj.optJSONObject("error")?.let { err ->
                    throw CloudApiException(sanitizeError(err.optString("message"), request.apiKey))
                }
                resolvedModel = obj.optString("model").ifBlank { resolvedModel }
                extractTopLevelCitations(obj, sources)
                val choice = obj.optJSONArray("choices")?.optJSONObject(0) ?: continue
                val delta = choice.optJSONObject("delta")
                if (delta != null) {
                    val content = delta.optString("content")
                    if (content.isNotEmpty()) {
                        buffer.append(content)
                        onToken(content)
                    }
                    extractAnnotationCitations(delta.optJSONArray("annotations"), sources)
                }
                val message = choice.optJSONObject("message")
                if (message != null) {
                    if (buffer.isEmpty()) {
                        val content = message.optString("content")
                        if (content.isNotEmpty()) {
                            buffer.append(content)
                            onToken(content)
                        }
                    }
                    extractAnnotationCitations(message.optJSONArray("annotations"), sources)
                }
            }
            return CloudChatResponse(
                text = buffer.toString().trim(),
                modelId = resolvedModel,
                provider = request.provider,
                sources = finalizeSources(sources.values.toList()),
                usedWebSearch = sources.isNotEmpty() || (request.provider == CloudProviderId.PERPLEXITY)
            )
        }
    }

    // Generation is separate from chat. Only the fixed provider URL ever receives the key.
    private suspend fun imagine(path: String, key: String, payload: JSONObject? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder().url("${CloudProviderId.XAI.defaultBaseUrl}/$path")
                .header("Authorization", "Bearer $key")
            if (payload != null) builder.post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            try {
                awaitCall(httpClient.newCall(builder.build())).use { response ->
                    if (!response.isSuccessful) throw CloudApiException("Grok returned HTTP ${response.code}. Check access and billing.")
                    JSONObject(response.body?.string().orEmpty())
                }
            } catch (e: IOException) {
                throw CloudApiException("Grok did not respond. Check the provider before retrying a paid request.")
            }
        }

    suspend fun creationModels(key: String): Set<String> {
        val data = imagine("models", key).getJSONArray("data")
        return (0 until data.length()).map { data.getJSONObject(it).getString("id") }
            .filter { it.startsWith("grok-imagine-") }.toSet()
    }

    suspend fun createMedia(model: String, prompt: String, video: Boolean, key: () -> String): String {
        val payload = JSONObject().put("model", model).put("prompt", prompt)
        val link = if (!video) {
            imagine("images/generations", key(), payload).getJSONArray("data").getJSONObject(0).getString("url")
        } else {
            val id = imagine("videos/generations", key(), payload.put("duration", 5)).getString("request_id")
            require(id.matches(Regex("[A-Za-z0-9_-]{1,150}")))
            var result: String? = null
            for (attempt in 1..72) {
                kotlinx.coroutines.delay(5000)
                val status = imagine("videos/$id", key())
                when (status.optString("status")) {
                    "done" -> { result = status.getJSONObject("video").getString("url"); break }
                    "failed", "expired" -> throw CloudApiException("Grok could not finish the video.")
                }
            }
            result ?: throw CloudApiException("Video still pending. Check your Grok account before retrying.")
        }
        if (!GroundingPolicy.publicHttpsUrl(link)) throw CloudApiException("No valid media link was returned.")
        return link
    }

    private suspend fun awaitCall(call: Call): Response =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
        }

    companion object {
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private const val OPENROUTER_REFERER = "https://betterintelligence.app"
        private const val APP_TITLE = "Better Intelligence"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        internal fun buildOpenAiResponsesPayload(request: CloudChatRequest): JSONObject {
            val input = JSONArray()
            request.history.forEach { turn ->
                val role = if (turn.role == "assistant") "assistant" else "user"
                input.put(JSONObject().put("role", role).put("content", turn.content))
            }
            val userContent = if (request.images.isEmpty()) {
                request.userMessage
            } else {
                JSONArray().apply {
                    put(JSONObject().put("type", "input_text").put("text", request.userMessage))
                    request.images.forEach { img ->
                        val b64 = Base64.encodeToString(img.bytes, Base64.NO_WRAP)
                        put(
                            JSONObject()
                                .put("type", "input_image")
                                .put("image_url", "data:${img.mimeType};base64,$b64")
                        )
                    }
                }
            }
            input.put(JSONObject().put("role", "user").put("content", userContent))
            return JSONObject().apply {
                put("model", request.modelId)
                put("input", input)
                put("stream", true)
                put("max_output_tokens", request.maxOutputTokens)
                if (request.systemPrompt.isNotBlank()) put("instructions", request.systemPrompt)
                if (supportsSamplingTemperature(request.modelId)) {
                    put("temperature", request.temperature.toDouble())
                }
                if (request.enableWebSearch) {
                    put("tools", JSONArray().put(JSONObject().put("type", "web_search")))
                }
            }
        }

        internal fun buildAnthropicPayload(request: CloudChatRequest): JSONObject {
            val messages = normalizeAlternatingMessages(request.history, request.userMessage, request.images)
            val anthropicMessages = JSONArray()
            messages.forEach { (role, text, images) ->
                val content = if (images.isEmpty()) {
                    text
                } else {
                    JSONArray().apply {
                        images.forEach { img ->
                            val b64 = Base64.encodeToString(img.bytes, Base64.NO_WRAP)
                            put(
                                JSONObject()
                                    .put("type", "image")
                                    .put(
                                        "source",
                                        JSONObject()
                                            .put("type", "base64")
                                            .put("media_type", img.mimeType)
                                            .put("data", b64)
                                    )
                            )
                        }
                        if (text.isNotBlank()) put(JSONObject().put("type", "text").put("text", text))
                    }
                }
                anthropicMessages.put(JSONObject().put("role", role).put("content", content))
            }
            return JSONObject().apply {
                put("model", request.modelId)
                put("max_tokens", request.maxOutputTokens.coerceAtLeast(1024))
                put("stream", true)
                if (request.systemPrompt.isNotBlank()) put("system", request.systemPrompt)
                put("messages", anthropicMessages)
                if (request.enableWebSearch) {
                    put(
                        "tools",
                        JSONArray().put(
                            JSONObject()
                                .put("type", "web_search_20250305")
                                .put("name", "web_search")
                                .put("max_uses", 5)
                        )
                    )
                }
            }
        }

        internal fun buildGeminiPayload(request: CloudChatRequest): JSONObject {
            val contents = JSONArray()
            request.history.forEach { turn ->
                val role = if (turn.role == "assistant") "model" else "user"
                contents.put(
                    JSONObject()
                        .put("role", role)
                        .put("parts", JSONArray().put(JSONObject().put("text", turn.content)))
                )
            }
            val userParts = JSONArray().apply {
                put(JSONObject().put("text", request.userMessage))
                request.images.forEach { img ->
                    val b64 = Base64.encodeToString(img.bytes, Base64.NO_WRAP)
                    put(
                        JSONObject().put(
                            "inlineData",
                            JSONObject().put("mimeType", img.mimeType).put("data", b64)
                        )
                    )
                }
            }
            contents.put(JSONObject().put("role", "user").put("parts", userParts))
            return JSONObject().apply {
                put("contents", contents)
                if (request.systemPrompt.isNotBlank()) {
                    put(
                        "systemInstruction",
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", request.systemPrompt)))
                    )
                }
                put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", request.temperature.toDouble())
                        .put("maxOutputTokens", request.maxOutputTokens)
                )
                if (request.enableWebSearch) {
                    put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                }
            }
        }

        internal fun buildOpenAiCompatiblePayload(
            request: CloudChatRequest,
            includeXaiSearch: Boolean = false
        ): JSONObject {
            val messages = JSONArray()
            if (request.systemPrompt.isNotBlank()) {
                messages.put(JSONObject().put("role", "system").put("content", request.systemPrompt))
            }
            request.history.forEach { turn ->
                val role = if (turn.role == "assistant") "assistant" else "user"
                messages.put(JSONObject().put("role", role).put("content", turn.content))
            }
            val userContent: Any = if (request.images.isNotEmpty() && request.provider.supportsVision) {
                JSONArray().apply {
                    put(JSONObject().put("type", "text").put("text", request.userMessage))
                    request.images.forEach { img ->
                        val b64 = Base64.encodeToString(img.bytes, Base64.NO_WRAP)
                        put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:${img.mimeType};base64,$b64"))
                        )
                    }
                }
            } else {
                request.userMessage
            }
            messages.put(JSONObject().put("role", "user").put("content", userContent))
            return JSONObject().apply {
                put("model", request.modelId)
                put("messages", messages)
                put("stream", true)
                put("max_tokens", request.maxOutputTokens)
                if (supportsSamplingTemperature(request.modelId)) {
                    put("temperature", request.temperature.toDouble())
                }
                if (request.provider == CloudProviderId.OPENROUTER && request.enableWebSearch) {
                    put(
                        "plugins",
                        JSONArray().put(JSONObject().put("id", "web").put("max_results", 5))
                    )
                }
                if (includeXaiSearch && request.provider == CloudProviderId.XAI && request.enableWebSearch) {
                    put(
                        "search_parameters",
                        JSONObject().put("mode", "auto").put("return_citations", true)
                    )
                }
            }
        }

        internal fun parseModelsList(provider: CloudProviderId, json: String): List<String> {
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
            if (provider == CloudProviderId.GEMINI) {
                val models = obj.optJSONArray("models") ?: return emptyList()
                val filtered = (0 until models.length()).mapNotNull { index ->
                    val item = models.optJSONObject(index) ?: return@mapNotNull null
                    val methods = item.optJSONArray("supportedGenerationMethods")
                    val supportsGenerate = methods == null || (0 until methods.length()).any {
                        methods.optString(it) == "generateContent"
                    }
                    if (!supportsGenerate) return@mapNotNull null
                    val id = item.optString("name").removePrefix("models/").trim()
                    if (id.isBlank() || isFilteredOutModel(provider, id)) return@mapNotNull null
                    id
                }.distinct()
                return filtered.sortedWith(compareBy { geminiTierRank(it) })
            }
            val data = obj.optJSONArray("data") ?: return emptyList()
            data class Candidate(val id: String, val created: Long, val createdAt: String)
            val candidates = (0 until data.length()).mapNotNull { index ->
                val item = data.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").trim()
                if (id.isBlank() || isFilteredOutModel(provider, id)) return@mapNotNull null
                Candidate(
                    id = id,
                    created = item.optLong("created", 0L),
                    createdAt = item.optString("created_at", "")
                )
            }.distinctBy { it.id }

            val sorted = when (provider) {
                CloudProviderId.OPENAI -> candidates.sortedWith(
                    compareBy<Candidate> { openAiTierRank(it.id) }
                        .thenBy { if (DATE_SUFFIX_REGEX.containsMatchIn(it.id)) 1 else 0 }
                        .thenByDescending { it.created }
                )
                CloudProviderId.ANTHROPIC -> candidates.sortedWith(
                    compareBy<Candidate> { anthropicTierRank(it.id) }
                        .thenByDescending { it.createdAt }
                        .thenBy { if (DATE_SUFFIX_REGEX.containsMatchIn(it.id)) 1 else 0 }
                )
                else -> if (candidates.any { it.created > 0L }) {
                    candidates.sortedByDescending { it.created }
                } else {
                    candidates
                }
            }
            return sorted.map { it.id }
        }

        private val DATE_SUFFIX_REGEX = Regex("""-\d{4}-\d{2}-\d{2}$|-\d{8}$""")

        private fun isFilteredOutModel(provider: CloudProviderId, id: String): Boolean {
            if (id in provider.retiredModels) return true
            val lower = id.lowercase()
            return when (provider) {
                CloudProviderId.OPENAI -> listOf(
                    "embedding", "whisper", "tts", "dall-e", "moderation",
                    "transcribe", "realtime", "audio", "sora", "gpt-image",
                    "babbage", "davinci", "computer-use"
                ).any { it in lower }
                CloudProviderId.GEMINI -> listOf(
                    "embedding", "aqa", "imagen", "veo", "tts",
                    "live-translate", "robotics", "decision", "gemini-1.0", "gemini-1.5"
                ).any { it in lower }
                CloudProviderId.XAI -> "imagine" in lower || "image" in lower || "video" in lower || "embed" in lower
                CloudProviderId.GROQ,
                CloudProviderId.MISTRAL,
                CloudProviderId.DEEPSEEK -> listOf(
                    "embed", "whisper", "tts", "ocr", "moderation", "guard", "image"
                ).any { it in lower }
                else -> false
            }
        }

        private fun openAiTierRank(id: String): Int {
            val lower = id.lowercase()
            return when {
                lower.startsWith("gpt-6") -> 0
                lower.startsWith("gpt-5") -> 1
                lower.startsWith("o4") -> 2
                lower.startsWith("o3") -> 3
                lower.startsWith("gpt-4.1") -> 4
                lower.startsWith("gpt-4o") -> 5
                else -> 6
            }
        }

        private fun anthropicTierRank(id: String): Int {
            val lower = id.lowercase()
            return when {
                "-5-5" in lower || ".5-5" in lower -> 0
                lower.contains("-5") -> 1
                "-4-6" in lower -> 2
                "-4-5" in lower -> 3
                lower.contains("-4") -> 4
                else -> 5
            }
        }

        private fun geminiTierRank(id: String): Int {
            val lower = id.lowercase()
            return when {
                lower.startsWith("gemini-5") -> 0
                lower.startsWith("gemini-4") -> 1
                lower.startsWith("gemini-3") -> 2
                lower.startsWith("gemini-2.5") -> 3
                lower.startsWith("gemini-2") -> 4
                else -> 5
            }
        }

        private fun supportsSamplingTemperature(modelId: String): Boolean {
            val lower = modelId.lowercase().trim().substringAfter('/')
            return !lower.startsWith("o1") && !lower.startsWith("o3") &&
                !lower.startsWith("o4") && !lower.startsWith("gpt-5") &&
                !lower.startsWith("gpt-6")
        }

        private fun normalizeAlternatingMessages(
            history: List<ChatTurn>,
            userMessage: String,
            images: List<CloudImageInput>
        ): List<Triple<String, String, List<CloudImageInput>>> {
            val merged = mutableListOf<Triple<String, String, List<CloudImageInput>>>()
            history.forEach { turn ->
                val role = if (turn.role == "assistant") "assistant" else "user"
                val content = turn.content.trim()
                if (content.isBlank()) return@forEach
                if (merged.isEmpty() && role == "assistant") return@forEach
                val last = merged.lastOrNull()
                if (last != null && last.first == role) {
                    merged[merged.lastIndex] = Triple(role, "${last.second}\n\n$content", emptyList())
                } else {
                    merged += Triple(role, content, emptyList())
                }
            }
            val last = merged.lastOrNull()
            if (last != null && last.first == "user") {
                merged[merged.lastIndex] = Triple("user", "${last.second}\n\n$userMessage", images)
            } else {
                merged += Triple("user", userMessage, images)
            }
            return merged
        }

        private fun extractOpenAiResponsesCitations(obj: JSONObject, sources: MutableMap<String, EvidenceSource>) {
            obj.optJSONObject("item")?.let { extractOpenAiItemCitations(it, sources) }
            obj.optJSONObject("part")?.let { part ->
                extractAnnotationCitations(part.optJSONArray("annotations"), sources)
            }
        }

        private fun extractOpenAiItemCitations(item: JSONObject, sources: MutableMap<String, EvidenceSource>) {
            val content = item.optJSONArray("content")
            if (content != null) {
                for (i in 0 until content.length()) {
                    val part = content.optJSONObject(i) ?: continue
                    extractAnnotationCitations(part.optJSONArray("annotations"), sources)
                }
            }
            val actionSources = item.optJSONObject("action")?.optJSONArray("sources")
            if (actionSources != null) {
                for (i in 0 until actionSources.length()) {
                    val s = actionSources.optJSONObject(i) ?: continue
                    addEvidenceSource(sources, s.optString("url"), s.optString("title"))
                }
            }
        }

        private fun extractAnnotationCitations(annotations: JSONArray?, sources: MutableMap<String, EvidenceSource>) {
            if (annotations == null) return
            for (i in 0 until annotations.length()) {
                val ann = annotations.optJSONObject(i) ?: continue
                val urlCitation = ann.optJSONObject("url_citation")
                if (urlCitation != null) {
                    addEvidenceSource(
                        sources = sources,
                        url = urlCitation.optString("url"),
                        title = urlCitation.optString("title"),
                        excerpt = urlCitation.optString("content")
                    )
                } else if (ann.optString("type") == "url_citation") {
                    addEvidenceSource(
                        sources = sources,
                        url = ann.optString("url"),
                        title = ann.optString("title"),
                        excerpt = ann.optString("content")
                    )
                }
            }
        }

        private fun extractTopLevelCitations(obj: JSONObject, sources: MutableMap<String, EvidenceSource>) {
            val searchResults = obj.optJSONArray("search_results")
            if (searchResults != null) {
                for (i in 0 until searchResults.length()) {
                    val sr = searchResults.optJSONObject(i) ?: continue
                    addEvidenceSource(
                        sources = sources,
                        url = sr.optString("url"),
                        title = sr.optString("title"),
                        excerpt = sr.optString("snippet"),
                        updatedAt = sr.optString("date")
                    )
                }
            }
            val citations = obj.optJSONArray("citations")
            if (citations != null) {
                for (i in 0 until citations.length()) {
                    val url = citations.optString(i)
                    addEvidenceSource(sources = sources, url = url, title = "")
                }
            }
        }

        internal fun addEvidenceSource(
            sources: MutableMap<String, EvidenceSource>,
            url: String,
            title: String,
            excerpt: String = "",
            updatedAt: String = ""
        ) {
            if (sources.size >= 12) return
            val cleanUrl = url.trim()
            if (!GroundingPolicy.publicHttpsUrl(cleanUrl)) return
            if (sources.containsKey(cleanUrl)) return
            val host = cleanUrl.removePrefix("https://").substringBefore('/').removePrefix("www.")
            val cleanTitle = title.trim().ifBlank { host }.take(180)
            sources[cleanUrl] = EvidenceSource(
                id = sources.size + 1,
                title = cleanTitle,
                url = cleanUrl,
                excerpt = excerpt.trim().take(1500),
                retrievedAt = System.currentTimeMillis(),
                updatedAt = updatedAt.trim().take(32),
                kind = "CLOUD_WEB",
                domain = host
            )
        }

        private fun finalizeSources(list: List<EvidenceSource>): List<EvidenceSource> =
            list.take(12).mapIndexed { index, source -> source.copy(id = index + 1) }

        internal fun formatHttpError(code: Int, body: String, secret: String): String {
            val serverMessage = runCatching {
                val root = JSONObject(body)
                root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: root.optString("message").takeIf { it.isNotBlank() }
            }.getOrNull()
            val detail = when (code) {
                401, 403 -> "Authentication failed (HTTP $code). Check your API key and permissions."
                404 -> "Model or endpoint not found (HTTP 404). Verify the model ID."
                429 -> "Rate limit reached or quota exceeded (HTTP 429)."
                else -> serverMessage ?: "Cloud request failed (HTTP $code)."
            }
            return sanitizeError(detail, secret)
        }

        internal fun sanitizeError(message: String?, secret: String): String {
            var clean = message?.trim().orEmpty().ifBlank { "Cloud request failed." }
            if (secret.isNotBlank()) clean = clean.replace(secret, "[redacted]")
            clean = clean.replace(
                Regex("(?i)(sk-[a-zA-Z0-9_-]{8,}|AIza[0-9A-Za-z_-]{12,}|xai-[a-zA-Z0-9_-]{8,}|pplx-[a-zA-Z0-9_-]{8,}|gsk_[a-zA-Z0-9_-]{8,}|bearer\\s+\\S+)"),
                "[redacted]"
            )
            return clean.take(240)
        }
    }
}

internal class CloudApiException(
    override val message: String,
    cause: Throwable? = null,
    val httpCode: Int = 0
) : RuntimeException(message, cause)
