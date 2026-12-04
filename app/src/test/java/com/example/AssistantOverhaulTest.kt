package com.example

import com.example.chat.ChatAttachment
import com.example.chat.ChatMode
import com.example.chat.ChatOutput
import com.example.chat.ChatResearch
import com.example.chat.ConversationTransfer
import com.example.grounding.*
import com.example.ipc.ClientRequestFailure
import com.example.ipc.ClientRequests
import com.example.ui.components.allowsReportNavigation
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
        for (url in listOf("http://reports.example.org/form", "https://reports.example.org:8443/form",
            "https://reports.example.org.other.test/form", "https://user@reports.example.org/form", "file:///report")) {
            assertFalse(url, form.allowsReportNavigation(url))
        }
    }

    @Test fun automaticRoutingProtectsPrivateInputAndUsesWebForCurrentFacts() {
        val empty = GroundingCoordinator(emptyMap())
        val research = ChatResearch(empty, empty)
        for (question in listOf("What's the latest Android version?", "When is the next event in O2 Greenwich?",
            "What is the weather in Greenwich today?", "Who is the current UK prime minister?",
            "Find the official airport sources: how many terminals does Heathrow have?")) {
            assertEquals(question, AnswerPath.WEB_GROUNDED, research.route(question, emptyList(), ChatMode.AUTO, true).path)
        }
        for (question in listOf("Write a short thank you note", "Translate hello into French", "How does photosynthesis work?")) {
            assertEquals(question, AnswerPath.LOCAL, research.route(question, emptyList(), ChatMode.AUTO, true).path)
        }
        val sensitive = research.route("Search for my diagnosis, account@example.org", emptyList(), ChatMode.DEEP, true)
        assertTrue(sensitive.privacyBlocked)
        assertFalse(sensitive.researchAllowed)
        assertFalse(research.route("What's the latest Android version?", emptyList(), ChatMode.LOCAL, true).researchAllowed)
    }

    @Test fun poorProviderMatchesCannotSuppressRelevantFallback() = runBlocking {
        val calls = mutableListOf<String>()
        fun provider(name: String, url: String, title: String) = ConfiguredDiscovery(name, DiscoveryProvider { _, _ ->
            calls += name
            DiscoveryResult(listOf(ResearchCandidate(url, title)), DiscoveryState.FOUND)
        })
        val query = ResearchQuery("When is the next event in O2 Greenwich?")
        val chain = DiscoveryChain(listOf(provider("Unrelated", "https://example.com/walk", "Walk your dog"),
            provider("Venue", "https://www.theo2.co.uk/events", "The O2 Greenwich upcoming events")), ResearchTimeouts())
        val result = chain.discover(query, false)
        assertEquals(listOf("Unrelated", "Venue"), calls)
        assertEquals("https://www.theo2.co.uk/events", result.candidates.first().url)
    }

    @Test fun researchReturnsActualPublisherWeatherWhenDraftInventsData() = runBlocking {
        val source = EvidenceSource(1, "London weather", "https://example.com/london", "London weather\nObserved at 09:00 GMT. Observed temperature: 11 °C.", 1)
        val provider = object : SearchProvider { override suspend fun search(question: String) = listOf(source) }
        val coordinator = GroundingCoordinator(mapOf(SearchProviderId.WEB to provider))
        val research = ChatResearch(coordinator, coordinator)
        val route = research.route("Weather in London?", emptyList(), ChatMode.WEB, true)
        val result = research.answer(route, ChatMode.WEB, {}) { _, evidence -> ChatOutput("The temperature is 99 °C [88].", sources = evidence) }
        assertTrue(result.text, "11 °C" in result.text)
        assertFalse("99 °C" in result.text)
        assertFalse("[88]" in result.text)
        assertEquals("https://example.com/london", result.sources.single().url)
    }

    @Test fun aPartialModelAnswerDoesNotHideACompleteComparisonInTheOriginalEvidence() = runBlocking {
        val orion = EvidenceSource(1, "Orion memory", "https://example.com/orion", "Orion requires 4 GB RAM.", 1)
        val vega = EvidenceSource(2, "Vega memory", "https://example.org/vega", "Vega requires 6 GB RAM.", 1)
        val provider = object : SearchProvider { override suspend fun search(question: String) = listOf(orion, vega) }
        val coordinator = GroundingCoordinator(mapOf(SearchProviderId.WEB to provider))
        val research = ChatResearch(coordinator, coordinator)
        val route = research.route("Compare Orion vs Vega RAM", emptyList(), ChatMode.WEB, true)
        val draft = "Orion requires 4 GB RAM [1]. Vega requires 8 GB RAM [2]."
        assertEquals(AnswerSupport.PARTIAL, EvidenceAnswer.resolve(draft, listOf(orion), route.question).support)
        val result = research.answer(route, ChatMode.WEB, {}) { _, _ -> ChatOutput(draft, sources = listOf(orion)) }
        assertEquals(result.text, "EVIDENCE_CITED", result.status)
        assertTrue(result.text.contains("Orion requires 4 GB RAM"))
        assertTrue(result.text.contains("Vega requires 6 GB RAM"))
        assertFalse(result.text.contains("8 GB"))
    }

    @Test fun presentOfficeHolderWinsOverHistoricalOfficeFacts() = runBlocking {
        val question = "Who is the current UK prime minister?"
        val official = EvidenceSource(2, "Prime Minister - GOV.UK", "https://www.gov.uk/government/ministers/prime-minister",
            "Prime Minister\nCurrent role holder: The Rt Hon Ada Miller MP", 1, kind = "WEB_PAGE")
        val history = EvidenceSource(1, "Prime Minister of the United Kingdom", "https://example.org/pm",
            "Prime Minister of the United Kingdom\nWalpole took office in 1721.", 1, kind = "WEB_PAGE")
        val provider = object : SearchProvider { override suspend fun search(question: String) = listOf(history, official) }
        val coordinator = GroundingCoordinator(mapOf(SearchProviderId.WEB to provider))
        val research = ChatResearch(coordinator, coordinator)
        val result = research.answer(research.route(question, emptyList(), ChatMode.AUTO, true), ChatMode.AUTO, {}) { _, _ ->
            error("Explicit office-holder records do not need model synthesis")
        }
        assertEquals("EVIDENCE_CITED", result.status)
        assertTrue(result.text.contains("Ada Miller"))
        assertTrue(result.text.contains("[2]"))
        assertFalse(result.text.contains("Walpole"))
        assertNull(CurrentOfficeAnswer.resolve(question, listOf(official.copy(kind = "SEARCH_EXCERPT"))))
        assertNull(CurrentOfficeAnswer.resolve(question, listOf(
            official.copy(excerpt = "Deputy Prime Minister\nCurrent role holder: Calvin Cole"))))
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
