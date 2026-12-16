package com.betterintelligence.chat

import android.content.Context
import android.net.Uri
import com.betterintelligence.data.ChatMessageEntity
import com.betterintelligence.data.ConversationEntity
import com.betterintelligence.grounding.EvidenceSource
import com.betterintelligence.grounding.GroundingPolicy
import com.betterintelligence.grounding.GroundingResult
import java.io.ByteArrayOutputStream
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Neuron's exported JSON is explicitly user supplied. No package-storage access. */
internal object ConversationTransfer {
    private const val limit = 2 * 1024 * 1024
    suspend fun read(context: Context, uri: Uri): List<Pair<ConversationEntity, List<ChatMessageEntity>>> = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val bytes = checkNotNull(context.contentResolver.openInputStream(uri)).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = input.read(buffer)
                if (size <= 0) break
                require(output.size() + size <= limit)
                output.write(buffer, 0, size)
            }
            output.toString(Charsets.UTF_8.name())
        }
        parse(bytes)
    }

    internal fun parse(json: String): List<Pair<ConversationEntity, List<ChatMessageEntity>>> {
        require(json.length in 2..limit)
        val root = JSONTokener(json.trimStart('\uFEFF')).nextValue()
        val rows = when (root) { is JSONArray -> root; is JSONObject -> JSONArray().put(root); else -> error("Invalid export") }
        require(rows.length() in 1..40)
        var messages = 0
        return (0 until rows.length()).map { index ->
            val item = rows.getJSONObject(index)
            val id = item.getString("id").also { require(it.matches(Regex("[A-Za-z0-9._-]{1,128}"))) }
            val time = item.getLong("createdAt").coerceAtLeast(0)
            val conversation = ConversationEntity(title = item.getString("title").take(100).ifBlank { "Imported conversation" },
                createdAt = time, updatedAt = item.optLong("updatedAt", time).coerceAtLeast(time),
                groundingMode = ChatMode.AUTO.name, importedKey = "neuron:$id")
            val turns = item.getJSONArray("messages")
            messages += turns.length()
            require(messages <= 1000)
            conversation to (0 until turns.length()).mapNotNull { n ->
                val turn = turns.getJSONObject(n)
                val role = turn.getString("role").takeIf { it in setOf("user", "assistant") } ?: return@mapNotNull null
                val citations = if (role == "assistant") sources(turn.optJSONArray("citations")) else emptyList()
                val content = turn.getString("content").take(24_000)
                if (content.isBlank()) return@mapNotNull null
                val normalized = Regex("\\[source_0*(\\d+)\\]", RegexOption.IGNORE_CASE).replace(content) { match ->
                    val source = match.groupValues[1].toIntOrNull()
                    if (citations.any { it.id == source }) "[$source]" else ""
                }
                ChatMessageEntity(role = role, content = normalized, timestamp = turn.optLong("createdAt", time),
                    modelName = if (turn.isNull("modelName")) "" else turn.optString("modelName").take(120),
                    groundingStatus = if (citations.isEmpty()) "LOCAL" else "IMPORTED_SOURCES",
                    sourcesJson = GroundingResult(sources = citations).json())
            }
        }
    }

    private fun sources(rows: JSONArray?): List<EvidenceSource> = (0 until (rows?.length() ?: 0).coerceAtMost(16)).mapNotNull { index ->
        val item = rows?.optJSONObject(index) ?: return@mapNotNull null
        val id = Regex("source_(\\d+)").matchEntire(item.optString("sourceId"))?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..99 } ?: return@mapNotNull null
        val url = item.optString("url").takeIf(GroundingPolicy::publicHttpsUrl) ?: return@mapNotNull null
        EvidenceSource(id, item.optString("title").take(180), url, item.optString("relevantExtract").take(1500),
            runCatching { Instant.parse(item.optString("retrievedAt")).toEpochMilli() }.getOrDefault(0),
            kind = "IMPORTED", updatedAt = item.optString("publishedAt").take(30))
    }.distinctBy { it.id }.take(4)
}
