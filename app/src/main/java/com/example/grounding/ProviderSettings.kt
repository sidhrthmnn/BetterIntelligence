package com.example.grounding

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup

internal class ProviderSettings(private val context: Context) {
    private val settings = context.getSharedPreferences("web_providers", Context.MODE_PRIVATE)
    private val secret = AtomicFile(File(context.noBackupFilesDir, "brave-search-key"))
    val searx get() = settings.getString("searx", "").orEmpty()
    val wikipedia get() = settings.getBoolean("wikipedia", true)
    val mwmbl get() = settings.getBoolean("mwmbl", true)
    fun setWikipedia(value: Boolean) { settings.edit().putBoolean("wikipedia", value).apply() }
    fun setMwmbl(value: Boolean) { settings.edit().putBoolean("mwmbl", value).apply() }
    fun setSearx(value: String) {
        val input = value.trim()
        val url = input.toHttpUrlOrNull()
        require(input.isEmpty() || url != null && GroundingPolicy.publicHttpsUrl(input) && url.query == null && url.fragment == null) {
            "Enter the public HTTPS address of your SearXNG instance, without query parameters."
        }
        settings.edit().putString("searx", input).apply()
    }

    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val alias = "bi-brave-search-v1"
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }

    @Synchronized fun hasBrave(): Boolean = braveKey() != null
    private fun braveKey(): String? = runCatching {
        val bytes = secret.readFully()
        require(bytes.size in 29..512)
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(false) ?: return null, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
        }
    }.getOrNull()

    @Synchronized fun storeBrave(value: String) {
        val token = value.trim()
        if (token.isEmpty()) { secret.delete(); return }
        require(token.length in 12..256 && token.all { it.code in 33..126 }) { "Enter a valid Brave Search API key." }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(true)) }
        check(cipher.iv.size == 12)
        val out = secret.startWrite()
        try { out.write(cipher.iv + cipher.doFinal(token.toByteArray())); secret.finishWrite(out) }
        catch (e: Exception) { secret.failWrite(out); throw e }
    }

    @Synchronized fun preferred(fetcher: WebFetcher): List<ConfiguredDiscovery> = buildList {
        braveKey()?.let { add(ConfiguredDiscovery("Brave", JsonSearchProvider(SearchApi.BRAVE, fetcher, key = it))) }
        searx.takeIf(String::isNotBlank)?.let { add(ConfiguredDiscovery("SearXNG", JsonSearchProvider(SearchApi.SEARXNG, fetcher, endpoint = it))) }
    }

    fun fallback(fetcher: WebFetcher): List<ConfiguredDiscovery> = buildList {
        if (wikipedia) add(ConfiguredDiscovery("Wikipedia", JsonSearchProvider(SearchApi.WIKIPEDIA, fetcher)))
        add(ConfiguredDiscovery("DuckDuckGo API", JsonSearchProvider(SearchApi.DUCKDUCKGO_API, fetcher)))
        if (mwmbl) add(ConfiguredDiscovery("Mwmbl", JsonSearchProvider(SearchApi.MWMBL, fetcher)))
    }
}

internal enum class SearchApi(val providerName: String, val endpoint: String) {
    BRAVE("Brave", "https://api.search.brave.com/res/v1/web/search"),
    SEARXNG("SearXNG", ""),
    DUCKDUCKGO_API("DuckDuckGo API", "https://api.duckduckgo.com/"),
    MWMBL("Mwmbl", "https://api.mwmbl.org/api/v2/search/"),
    WIKIPEDIA("Wikipedia", "https://en.wikipedia.org/w/rest.php/v1/search/page")
}

internal class JsonSearchProvider(private val api: SearchApi, private val fetcher: WebFetcher,
    private val endpoint: String = api.endpoint, private val key: String? = null) : DiscoveryProvider {
    override suspend fun discover(query: ResearchQuery, broad: Boolean): DiscoveryResult {
        val text = ExaDiscovery.searchText(query, broad)
        if (text.isBlank()) return DiscoveryResult(emptyList(), DiscoveryState.EMPTY)
        val url = endpoint.toHttpUrl()
        val request = url.newBuilder().apply {
            if (api == SearchApi.SEARXNG && !url.encodedPath.trimEnd('/').endsWith("/search")) addPathSegment("search")
            addQueryParameter("q", text)
            when (api) {
                SearchApi.BRAVE -> addQueryParameter("count", "8")
                SearchApi.SEARXNG -> addQueryParameter("format", "json")
                SearchApi.DUCKDUCKGO_API -> {
                    addQueryParameter("format", "json")
                    addQueryParameter("no_html", "1")
                    addQueryParameter("skip_disambig", "1")
                }
                SearchApi.WIKIPEDIA -> addQueryParameter("limit", "6")
                SearchApi.MWMBL -> Unit
            }
        }.build()
        val header = if (api == SearchApi.BRAVE && url.host == "api.search.brave.com")
            mapOf("X-Subscription-Token" to requireNotNull(key)) else emptyMap()
        for (attempt in 1..2) {
            try {
                return parse(fetcher.fetchApi(request.toString(), header).text).copy(attempts = attempt)
            } catch (e: CancellationException) { throw e }
            catch (e: WebRequestException) {
                if (attempt == 1 && e.statusCode in setOf(500, 502, 503, 504) && e.retryAfterMs < 1000) {
                    delay(maxOf(450, e.retryAfterMs)); continue
                }
                return DiscoveryResult(emptyList(), when (e.statusCode) {
                    429 -> DiscoveryState.RATE_LIMITED
                    401, 403 -> DiscoveryState.BLOCKED
                    else -> DiscoveryState.UNAVAILABLE
                }, attempts = attempt, retryAfterMs = e.retryAfterMs, httpCategory = ResearchErrors.httpCategory(e.statusCode))
            } catch (_: java.net.UnknownHostException) { return DiscoveryResult(emptyList(), DiscoveryState.NETWORK_UNAVAILABLE) }
            catch (_: java.io.InterruptedIOException) { return DiscoveryResult(emptyList(), DiscoveryState.TIMEOUT) }
            catch (_: Exception) { return DiscoveryResult(emptyList(), DiscoveryState.UNAVAILABLE) }
        }
        return DiscoveryResult(emptyList(), DiscoveryState.UNAVAILABLE)
    }

    internal fun parse(text: String): DiscoveryResult = runCatching {
        val body = JSONTokener(text).nextValue()
        if (api == SearchApi.DUCKDUCKGO_API) return parseDuckDuckGoApi(body as JSONObject)
        val rows = when (api) {
            SearchApi.BRAVE -> (body as JSONObject).optJSONObject("web")?.optJSONArray("results") ?: JSONArray()
            SearchApi.SEARXNG -> (body as JSONObject).getJSONArray("results")
            SearchApi.WIKIPEDIA -> (body as JSONObject).getJSONArray("pages")
            SearchApi.MWMBL -> (body as? JSONArray) ?: (body as JSONObject).getJSONArray("results")
            SearchApi.DUCKDUCKGO_API -> JSONArray()
        }
        val links = (0 until minOf(rows.length(), 12)).mapNotNull { index ->
            val item = rows.optJSONObject(index) ?: return@mapNotNull null
            val url = if (api == SearchApi.WIKIPEDIA) item.optString("key").takeIf(String::isNotBlank)?.let {
                "https://en.wikipedia.org/wiki/".toHttpUrl().newBuilder().addPathSegment(it).build().toString()
            }.orEmpty().replace("/wiki//", "/wiki/") else item.optString("url")
            val title = item.optString("title").let { Jsoup.parse(it).text().take(200) }
            if (!GroundingPolicy.publicHttpsUrl(url) || title.isBlank()) return@mapNotNull null
            val rawHint = listOf("description", "content", "excerpt", "extract").firstNotNullOfOrNull { field ->
                item.optString(field).takeIf(String::isNotBlank)
            }.orEmpty()
            val cleanHint = Jsoup.parse(rawHint.take(1500)).text()
            ResearchCandidate(
                url = HtmlDiscovery.canonicalUrl(url),
                title = title,
                routingHint = cleanHint.take(300),
                provider = api.providerName,
                snippet = if (cleanHint.length >= 80) ExaDiscovery.cleanSnippet(cleanHint).take(1200) else ""
            )
        }.distinctBy { it.url }
        DiscoveryResult(links, if (links.isEmpty()) DiscoveryState.EMPTY else DiscoveryState.FOUND)
    }.getOrElse { DiscoveryResult(emptyList(), DiscoveryState.MALFORMED) }

    private fun parseDuckDuckGoApi(json: JSONObject): DiscoveryResult {
        val links = mutableListOf<ResearchCandidate>()
        fun addTopic(rawUrl: String, title: String, desc: String) {
            if (links.size >= 8 || !GroundingPolicy.publicHttpsUrl(rawUrl) || "(disambiguation)" in rawUrl.lowercase()) return
            val canonical = HtmlDiscovery.canonicalUrl(rawUrl)
            val host = canonical.toHttpUrl().host
            if (host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")) return
            val cleanDesc = Jsoup.parse(desc.take(1800)).text().trim()
            val cleanTitle = Jsoup.parse(title).text().trim().take(200)
            if (cleanTitle.isBlank()) return
            links += ResearchCandidate(
                url = canonical,
                title = cleanTitle,
                routingHint = cleanDesc.take(300),
                provider = api.providerName,
                snippet = if (cleanDesc.length >= 80) ExaDiscovery.cleanSnippet(cleanDesc).take(1400) else ""
            )
        }
        val abstractText = json.optString("AbstractText").trim()
        val abstractUrl = json.optString("AbstractURL").trim()
        val type = json.optString("Type").trim()
        if (abstractUrl.isNotBlank() && !(type == "D" && abstractText.isBlank())) {
            val heading = json.optString("Heading").ifBlank { abstractText.take(120) }
            addTopic(abstractUrl, heading, abstractText)
        }
        fun walk(arr: JSONArray?, depth: Int = 0) {
            if (arr == null || depth > 2) return
            for (i in 0 until minOf(arr.length(), 16)) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.has("Topics")) {
                    walk(obj.optJSONArray("Topics"), depth + 1)
                } else {
                    val u = obj.optString("FirstURL")
                    val t = obj.optString("Text")
                    if (u.isNotBlank() && t.isNotBlank()) addTopic(u, t.substringBefore(" - ").take(160), t)
                }
                if (links.size >= 8) break
            }
        }
        walk(json.optJSONArray("Results"))
        walk(json.optJSONArray("RelatedTopics"))
        val distinct = links.distinctBy { it.url }
        return DiscoveryResult(distinct, if (distinct.isEmpty()) DiscoveryState.EMPTY else DiscoveryState.FOUND)
    }
}
