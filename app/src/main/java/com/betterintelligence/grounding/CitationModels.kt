package com.betterintelligence.grounding

import java.net.Inet6Address
import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

data class EvidenceSource(
    val id: Int,
    val title: String,
    val url: String,
    val excerpt: String = "",
    val retrievedAt: Long = 0L,
    val updatedAt: String = "",
    val kind: String = "WEB",
    val domain: String = url.toHttpUrlOrNull()?.host.orEmpty()
)

data class GroundingResult(
    val status: String = "",
    val sources: List<EvidenceSource> = emptyList()
) {
    fun json(): String = JSONArray().apply {
        sources.take(12).forEach { source ->
            put(
                JSONObject()
                    .put("id", source.id)
                    .put("title", source.title)
                    .put("url", source.url)
                    .put("excerpt", source.excerpt)
                    .put("retrievedAt", source.retrievedAt)
                    .put("updatedAt", source.updatedAt)
                    .put("kind", source.kind)
                    .put("domain", source.domain)
            )
        }
    }.toString()

    companion object {
        fun sources(json: String?): List<EvidenceSource> {
            val raw = json?.trim().orEmpty()
            if (raw.isEmpty() || raw == "[]") return emptyList()
            val array = runCatching {
                when (val token = JSONTokener(raw).nextValue()) {
                    is JSONArray -> token
                    is JSONObject -> token.optJSONArray("sources") ?: JSONArray()
                    else -> JSONArray()
                }
            }.getOrNull() ?: return emptyList()
            return (0 until array.length().coerceAtMost(12)).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val url = obj.optString("url").takeIf(GroundingPolicy::publicHttpsUrl) ?: return@mapNotNull null
                val id = obj.optInt("id", index + 1).takeIf { it > 0 } ?: (index + 1)
                val title = obj.optString("title").ifBlank { url.toHttpUrlOrNull()?.host ?: url }
                val excerpt = obj.optString("excerpt")
                val retrievedAt = obj.optLong("retrievedAt", 0L)
                val updatedAt = obj.optString("updatedAt")
                val kind = obj.optString("kind").ifBlank { "WEB" }
                val domain = obj.optString("domain").ifBlank { url.toHttpUrlOrNull()?.host.orEmpty() }
                EvidenceSource(
                    id = id,
                    title = title,
                    url = url,
                    excerpt = excerpt,
                    retrievedAt = retrievedAt,
                    updatedAt = updatedAt,
                    kind = kind,
                    domain = domain
                )
            }
        }
    }
}

object GroundingPolicy {
    private val credentialPattern = Regex(
        "(?i)(sk-[a-zA-Z0-9_-]{12,}|AIza[0-9A-Za-z_-]{20,}|xai-[a-zA-Z0-9_-]{12,}|pplx-[a-zA-Z0-9_-]{12,}|gsk_[a-zA-Z0-9_-]{12,}|sk-ant-[a-zA-Z0-9_-]{12,}|sk-or-[a-zA-Z0-9_-]{12,}|bearer\\s+[a-zA-Z0-9._-]{16,}|api[_-]?key\\s*[:=]\\s*\\S{8,})"
    )

    fun publicHttpsUrl(raw: String): Boolean {
        val url = raw.trim().toHttpUrlOrNull() ?: return false
        if (!url.isHttps) return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        val host = url.host.lowercase()
        if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal")) return false
        if (host.startsWith("[") || ':' in host) {
            val bare = host.trim('[', ']')
            val addr = runCatching { InetAddress.getByName(bare) }.getOrNull() ?: return false
            if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress || addr.isMulticastAddress
            ) {
                return false
            }
            if (addr is Inet6Address) {
                val firstByte = addr.address.firstOrNull()?.toInt()?.and(0xFF) ?: return false
                if ((firstByte and 0xFE) == 0xFC) return false
            }
            return true
        }
        val ipv4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(host)
        if (ipv4 != null) {
            val parts = ipv4.groupValues.drop(1).mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
            if (parts.size != 4) return false
            val (a, b, _, _) = parts
            if (a == 0 || a == 10 || a == 127 || a >= 224) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a == 100 && b in 64..127) return false
        }
        return '.' in host
    }

    fun containsCredential(text: String): Boolean = credentialPattern.containsMatchIn(text)
}
