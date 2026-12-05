package com.example

import com.example.chat.ChatMode
import com.example.chat.ChatOutput
import com.example.chat.ChatResearch
import com.example.grounding.*
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResearchLinkTest {
    private val question = "What is Orion battery capacity?"
    private val read = EvidenceSource(1, "Orion battery capacity", "https://docs.example/orion/battery",
        "The Orion battery capacity is 80 watt-hours, measured at the factory during the specified test procedure.", 10, kind = "WEB_PAGE")
    private val lead = ResearchCandidate("https://publisher.example/orion/battery?utm_source=search", "Orion battery capacity")

    @Test fun picksThePublisherPageWithoutTrackingAndKeepsItSeparateFromCitations() {
        val link = ResearchLink.bestUnread(question, listOf(lead), emptySet(), ResearchQuery(question))
        assertEquals("https://publisher.example/orion/battery", link?.url)
        assertEquals(false, link?.wasRead)
        val saved = GroundingResult(sources = listOf(read), fallbackLink = link).json()
        assertEquals(listOf(read), GroundingResult.sources(saved))
        assertEquals(link, GroundingResult.fallbackLink(saved))
        assertNull(GroundingResult.fallbackLink(GroundingResult(sources = listOf(read)).json()))
        assertEquals(listOf(read), GroundingResult.sources(GroundingResult(sources = listOf(read)).json()))
        val linkOnly = GroundingResult(fallbackLink = link).json()
        assertTrue(GroundingResult.sources(linkOnly).isEmpty())
        assertEquals(link, GroundingResult.fallbackLink(linkOnly))
    }

    @Test fun wrongSubjectStaleAndRejectedPagesAreNeverOffered() {
        val query = ResearchQuery(question)
        val offTopic = ResearchCandidate("https://publisher.example/other/recipes", "Recipes for an ordinary weekend", routingHint = question)
        assertNull(ResearchLink.bestUnread(question, listOf(offTopic), emptySet(), query))
        assertNull(ResearchLink.bestUnread(question, listOf(lead), setOf("https://publisher.example/orion/battery"), query))
        val recent = "Latest Orion battery capacity this week"
        assertNull(ResearchLink.bestUnread(recent, listOf(lead.copy(publishedAt = "2021-08-02")), emptySet(),
            ResearchQuery(recent, LocalDate.of(2026, 12, 5))))
    }

    @Test fun privateURLsSessionLinksAndRedirectPagesAreNeverStoredOrOpened() {
        for (url in listOf("http://publisher.example/orion", "https://127.0.0.1/orion",
            "https://publisher.example/redirect?to=orion", "https://publisher.example/orion?access_token=value",
            "https://publisher.example/orion?X-Amz-Signature=test")) {
            assertNull(url, ResearchLink.create("Orion", url, false))
        }
        assertNull(GroundingResult.fallbackLink(
            """{"sources":[],"fallbackLink":{"title":"Fake","url":"https://127.0.0.1/orion","wasRead":true}}"""
        ))
    }

    @Test fun readEvidenceIsPreferredAndSearchExcerptsDoNotCountAsRead() {
        assertEquals(read.url, ResearchLink.bestRead(question, listOf(read))?.url)
        assertEquals(true, ResearchLink.bestRead(question, listOf(read))?.wasRead)
        assertNull(ResearchLink.bestRead(question, listOf(read.copy(kind = "SEARCH_EXCERPT"))))
    }

    @Test fun failureReturnsAClickableLeadWithoutPassingItToTheModel() = runBlocking {
        val link = ResearchLink.create(lead.title, lead.url, false)
        val provider = object : SearchProvider {
            override suspend fun search(question: String): List<EvidenceSource> = emptyList()
            override suspend fun research(question: String, progress: (ResearchStage) -> Unit) =
                ResearchOutcome(emptyList(), ResearchFailure.PUBLISHER_TIMEOUT, fallbackLink = link)
        }
        val coordinator = GroundingCoordinator(mapOf(SearchProviderId.WEB to provider))
        val route = AnswerRoutingPolicy.decide(question, true, GroundingMode.ON)
        val output: ChatOutput = ChatResearch(coordinator, coordinator).answer(route, ChatMode.WEB, {}) { _, _ ->
            error("A discovery-only link is not model evidence.")
        }
        assertEquals("WEB_UNAVAILABLE", output.status)
        assertTrue(output.sources.isEmpty())
        assertEquals(link, output.fallbackLink)
    }
}
