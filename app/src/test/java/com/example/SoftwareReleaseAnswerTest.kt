package com.example

import com.example.grounding.AnswerSupport
import com.example.grounding.DiscoveryProvider
import com.example.grounding.PublicWebResearch
import com.example.grounding.SoftwareReleaseAnswer
import com.example.grounding.WebDocument
import com.example.grounding.WebFetcher
import com.example.grounding.WebPageExtractor
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SoftwareReleaseAnswerTest {
    private val androidQuestion = "What is the latest stable Android version?"
    private val androidUrl = "https://source.android.com/docs/setup/reference/build-numbers"

    @Test fun publishedBuildTagsExcludeFuturePreviewAndSecurityRows() {
        val published = LocalDate.now().minusDays(3)
        val future = LocalDate.now().plusDays(3)
        val html = """
            <title>Codenames, tags, and build numbers</title><main><table>
            <tr><td>AB1A.0101</td><td>android-18.0.0_r1</td><td>Android18</td><td>$future</td></tr>
            <tr><td>AB1A.0102</td><td>android-19.0.0-beta</td><td>Android19</td><td>$published</td></tr>
            <tr><td>AB1A.0103</td><td>android-security-20.0.0_r1</td><td>Android20</td><td>$published</td></tr>
            <tr><td>AB1A.0104</td><td>android-17.0.0_r1</td><td>Android17</td><td>$published</td></tr>
            </table></main>
        """.trimIndent()
        val article = requireNotNull(WebPageExtractor.article(WebDocument(androidUrl, html, "text/html"), 4, androidQuestion))
        val result = requireNotNull(SoftwareReleaseAnswer.resolve(androidQuestion, listOf(article)))
        assertEquals(AnswerSupport.CITED, result.support)
        assertTrue(result.text.contains("**Android 17**"))
        assertTrue(result.text.contains("[4]"))
        assertNull(SoftwareReleaseAnswer.resolve(androidQuestion, listOf(article.copy(kind = "SEARCH_EXCERPT"))))
        assertNull(SoftwareReleaseAnswer.resolve(androidQuestion, listOf(article.copy(url = "https://example.com/build-numbers"))))
        assertNull(SoftwareReleaseAnswer.reference("What's new in the latest release of Android Studio?"))
    }

    @Test fun officialPythonIndexAnswersBeforeSearchAndDoesNotSelectPrerelease() = runBlocking {
        val question = "What is the latest stable version of Python?"
        val url = "https://www.python.org/downloads/source/"
        val visited = mutableListOf<String>()
        val fetcher = WebFetcher { address ->
            visited += address
            if (address.endsWith("/robots.txt")) WebDocument(address, "User-agent: *\nAllow: /", "text/plain")
            else {
                assertEquals(url, address)
                WebDocument(url, """<title>Python Source Releases</title><main><ul>
                    <li><a href="/downloads/release/python-3160/">Python 3.16.0a1</a></li>
                    <li><a href="/downloads/release/python-3152/">Latest Python 3 Release - Python 3.15.2</a></li>
                    </ul></main>""", "text/html")
            }
        }
        val research = PublicWebResearch(fetcher, DiscoveryProvider { _, _ ->
            error("A complete, freshly read official index needs no search")
        })
        val result = research.research(question) {}
        val answer = requireNotNull(SoftwareReleaseAnswer.resolve(question, result.sources))
        assertTrue(answer.text.contains("**Python 3.15.2**"))
        assertEquals("Official release index", result.metrics.provider)
        assertEquals(listOf("https://www.python.org/robots.txt", url), visited)
    }
}
