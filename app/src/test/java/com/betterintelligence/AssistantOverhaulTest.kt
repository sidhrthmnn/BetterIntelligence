package com.betterintelligence

import com.betterintelligence.chat.ChatAttachment
import com.betterintelligence.chat.ConversationTransfer
import com.betterintelligence.engine.ChatAnswerPolicy
import com.betterintelligence.grounding.EvidenceSource
import com.betterintelligence.grounding.GroundingPolicy
import com.betterintelligence.grounding.GroundingResult
import com.betterintelligence.ipc.ClientRequestFailure
import com.betterintelligence.ipc.ClientRequests
import com.betterintelligence.ui.components.allowsReportNavigation
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AssistantOverhaulTest {
    @Test fun reportFormStaysOnTheConfiguredHttpsOrigin() {
        val form = "https://reports.example.org/form".toHttpUrl()
        assertTrue(form.allowsReportNavigation("https://reports.example.org/done"))
        for (url in listOf(
            "http://reports.example.org/form",
            "https://reports.example.org:8443/form",
            "https://reports.example.org.other.test/form",
            "https://user@reports.example.org/form",
            "file:///report"
        )) {
            assertFalse(url, form.allowsReportNavigation(url))
        }
    }

    @Test fun groundingPolicyFiltersUnsafeUrlsAndDetectsCredentials() {
        assertTrue(GroundingPolicy.publicHttpsUrl("https://api.openai.com/v1"))
        assertTrue(GroundingPolicy.publicHttpsUrl("https://example.org/article?page=1"))
        for (bad in listOf(
            "http://api.openai.com/v1",
            "https://localhost/v1",
            "https://127.0.0.1:8080/v1",
            "https://10.0.0.1/v1",
            "https://192.168.1.50/v1",
            "https://user:pass@example.com/",
            "https://[::1]/v1"
        )) {
            assertFalse(bad, GroundingPolicy.publicHttpsUrl(bad))
        }
        assertTrue(GroundingPolicy.containsCredential("Here is my key sk-1234567890abcdef"))
        assertTrue(GroundingPolicy.containsCredential("AIzaSyD12345678901234567890123456"))
        assertFalse(GroundingPolicy.containsCredential("What is the weather in Tokyo?"))
    }

    @Test fun groundingResultParsesArrayAndLegacyObjectFormatsSafely() {
        val sources = listOf(
            EvidenceSource(1, "Docs", "https://example.org/docs", "Details", 10L, kind = "CLOUD_WEB"),
            EvidenceSource(2, "Bad", "http://127.0.0.1/secret", "No", 10L)
        )
        val wrappedJson = """{"status":"CLOUD_WEB","sources":${GroundingResult(sources = sources).json()}}"""
        val decoded = GroundingResult.sources(wrappedJson)
        assertEquals(1, decoded.size)
        assertEquals("https://example.org/docs", decoded.single().url)
    }

    @Test fun chatAnswerPolicyFormatsJsonAndDistinguishesCloudFromLocal() {
        val cloudWeb = ChatAnswerPolicy.system("Latest Kotlin release", cloud = true, webSearch = true)
        val local = ChatAnswerPolicy.system("Explain recursion", cloud = false, webSearch = false)
        assertTrue(cloudWeb.contains("web search", ignoreCase = true))
        assertTrue(local.contains("on-device", ignoreCase = true))
        assertEquals(
            """{"ok":true}""",
            ChatAnswerPolicy.finish("Return JSON only", "```json\n{\"ok\":true}\n```")
        )
    }

    @Test fun importPreservesTextAndOnlyPublicCitationTargets() {
        val imported = ConversationTransfer.parse("""{"id":"neuron-1","title":"Test","createdAt":1,"updatedAt":2,"messages":[
            {"role":"user","content":"Question","createdAt":1},
            {"role":"assistant","content":"Answer [source_01] [source_02]","createdAt":2,"citations":[
                {"sourceId":"source_01","title":"Publisher","url":"https://example.org/article","relevantExtract":"Evidence"},
                {"sourceId":"source_02","title":"Local service","url":"https://127.0.0.1/admin"}]}]}""").single()
        assertEquals("neuron:neuron-1", imported.first.importedKey)
        val answer = imported.second.last()
        assertEquals("IMPORTED_SOURCES", answer.groundingStatus)
        assertTrue("[1]" in answer.content)
        assertFalse("[2]" in answer.content)
        assertEquals("https://example.org/article", GroundingResult.sources(answer.sourcesJson).single().url)
    }

    @Test fun documentPromptStaysBoundedAndKeepsRelevantExcerpt() {
        val doc = ChatAttachment.Document("Report", "Unrelated news. ".repeat(155) + "Mercury test specification: 42 millimetres.", false)
        val prompt = doc.prompt("What is the Mercury specification?", 1200, String::length)
        assertTrue(prompt.length <= 1200)
        assertTrue("42 millimetres" in prompt)
        assertTrue("\"partial\":true" in prompt)
    }

    @Test fun schedulerWaitsAcrossTransportsAndCancellationDoesNotReleaseTheActiveModel() = runBlocking {
        val queue = ClientRequests(waitMs = 1000)
        val finish = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) { queue.task("chat") { queue.phase("PROCESSING"); finish.await() } }
        val gone = launch(start = CoroutineStart.UNDISPATCHED) { queue.legacy("old-client") { fail("Cancelled waiter ran") } }
        val follow = async(start = CoroutineStart.UNDISPATCHED) { queue.legacy("type-client") { queue.work.value?.packageName } }
        gone.cancelAndJoin()
        assertEquals("chat", queue.work.value?.packageName)
        assertFalse(follow.isCompleted)
        finish.complete(Unit)
        first.join()
        assertEquals("type-client", follow.await())
        assertNull(queue.work.value)
        assertFalse(queue.isInUse)
    }

    @Test fun fullQueueReturnsRetryableBusyAndRecovers() = runBlocking {
        val queue = ClientRequests(legacySlots = 1, waitMs = 1000)
        val done = CompletableDeferred<Unit>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) { queue.legacy("first") { done.await() } }
        val denied = runCatching { queue.legacy("second") { fail() } }.exceptionOrNull() as ClientRequestFailure
        assertEquals("BUSY", denied.status)
        done.complete(Unit)
        task.join()
        assertEquals(42, queue.legacy("second") { 42 })
    }
}
