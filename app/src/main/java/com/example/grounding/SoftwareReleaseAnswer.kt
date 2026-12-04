package com.example.grounding

import java.time.LocalDate
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.nodes.Element

/** Reads explicitly published release records, without inferring that any recent mention is stable. */
internal object SoftwareReleaseAnswer {
    private enum class Index(val product: String, val url: String, val title: String) {
        ANDROID("Android", "https://source.android.com/docs/setup/reference/build-numbers", "Android Open Source Project release tags"),
        PYTHON("Python", "https://www.python.org/downloads/source/", "Python source releases")
    }

    private val request = Regex(
        """(?i)^\s*(?:what(?: is|['’]s) )?(?:the )?(?:latest|current) (?:stable )?(?:(android|python) (?:version|release)|(?:version|release) of (android|python))[?.! ]*$"""
    )
    private val pythonRelease = Regex("""Latest Python 3 Release\s*[-–—]\s*Python (3\.\d+\.\d+)""", RegexOption.IGNORE_CASE)
    private val androidRelease = Regex(
        """\S{1,35} android-(\d{1,3})\.\d+\.\d+_r\d+ Android\s*(\d{1,3})(?: QPR\d+)? (\d{4}-\d{2}-\d{2})""",
        RegexOption.IGNORE_CASE
    )

    private fun requested(question: String): Index? {
        val match = request.matchEntire(question) ?: return null
        val name = match.groupValues[1].ifBlank { match.groupValues[2] }
        return Index.entries.firstOrNull { it.product.equals(name, true) }
    }

    fun reference(question: String): ResearchCandidate? =
        requested(question)?.let { ResearchCandidate(it.url, it.title, provider = "Official release index") }

    private fun Index.matches(url: String): Boolean {
        val expected = this.url.toHttpUrl()
        val actual = url.toHttpUrl()
        return actual.host == expected.host && actual.encodedPath.trimEnd('/') == expected.encodedPath.trimEnd('/')
    }

    private fun version(index: Index, line: String, today: LocalDate): String? = when (index) {
        Index.PYTHON -> pythonRelease.matchEntire(line.trim())?.groupValues?.get(1)
        Index.ANDROID -> androidRelease.matchEntire(line.trim())?.let { tag ->
            val date = ResearchQuery.date(tag.groupValues[3])
            tag.groupValues[1].takeIf { it == tag.groupValues[2] && date != null && date <= today }
        }
    }

    fun passage(root: Element, url: String, question: String, today: LocalDate, budget: Int): String? {
        val index = requested(question)?.takeIf { it.matches(url) } ?: return null
        val selector = if (index == Index.PYTHON) "a[href^=/downloads/release/]" else "table tr"
        val records = root.select(selector).asSequence().map { it.text() }
            .filter { it.length <= budget }.mapNotNull { line -> version(index, line, today)?.let { it to line } }
        return if (index == Index.PYTHON) records.firstOrNull()?.second
        else records.maxByOrNull { it.first.toInt() }?.second
    }

    fun resolve(question: String, sources: List<EvidenceSource>, today: LocalDate = LocalDate.now()): CheckedAnswer? {
        val index = requested(question) ?: return null
        val source = sources.firstOrNull { it.kind == "WEB_PAGE" && index.matches(it.url) && version(index, it.excerpt, today) != null }
            ?: return null
        val version = version(index, source.excerpt, today) ?: return null
        val channel = if (index == Index.ANDROID) "The latest major stable Android release is" else "The latest stable Python release is"
        return CheckedAnswer("$channel **${index.product} $version**. [${source.id}]", AnswerSupport.CITED, emptyList(),
            sourceExtract = true, recoveredClaims = 1)
    }
}
