package com.example

import com.example.grounding.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Collections

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResearchReadBudgetTest {
    private val robots = "User-agent: *\nAllow: /"

    @Test fun ranksBestPageFromAPublisherInsteadOfItsFirstResult() {
        val question = "What is the Orion battery capacity?"
        val plan = ResearchPlanner.plan(question)
        val hub = ResearchCandidate("https://docs.example/orion/home", "Orion home")
        val detailed = ResearchCandidate("https://docs.example/orion/battery-capacity", "Orion battery capacity specifications")
        val secondary = ResearchCandidate("https://reviews.example/orion-battery", "Orion battery capacity measurements")
        val ranked = CandidateReadOrder.ranked(listOf(hub, secondary, detailed), plan, ResearchQuery(question),
            question, emptySet(), emptyMap(), emptySet(), limit = 2)
        assertEquals(setOf(detailed.url, secondary.url), ranked.map { it.url }.toSet())
    }

    @Test fun reservesPublisherReadsForTheMissingHalfOfAMultiPartQuestion() = runBlocking {
        val question = "What is Orion battery capacity? Where is Orion manufactured?"
        val plan = ResearchPlanner.plan(question)
        assertEquals(2, plan.focuses.size)
        val broadFirst = (1..9).map {
            ResearchCandidate("https://pub$it.example/orion-battery-capacity", "Orion battery capacity specification")
        }
        val factory = ResearchCandidate("https://factory.example/orion-manufactured", "Where Orion is manufactured")
        val readers = Collections.synchronizedList(mutableListOf<String>())
        val searches = mutableListOf<String>()
        val search = PublicWebResearch(WebFetcher { url ->
            if (url.endsWith("/robots.txt")) WebDocument(url, robots, "text/plain")
            else {
                readers += url
                if (url == factory.url) page(url, "Orion manufacturing", "Orion is manufactured in Bristol. The manufacturing facility in Bristol assembles the Orion product and publishes this factory information.")
                else page(url, "Orion battery capacity specification", "The Orion battery capacity is 80 watt-hours. Published measurements describe Orion battery capacity under normal operating conditions.")
            }
        }, DiscoveryProvider { query, broad ->
            val text = ExaDiscovery.searchText(query, broad)
            searches += text
            DiscoveryResult(if ("manufactured" in text.lowercase() && "battery" !in text.lowercase()) listOf(factory) else broadFirst, DiscoveryState.FOUND)
        }, biFallback = false).research(question) {}

        assertTrue(searches.toString(), searches.size >= 2)
        assertTrue(readers.toString(), readers.contains(factory.url))
        assertTrue(search.sources.toString(), search.sources.any { "Bristol" in it.excerpt })
        assertTrue(readers.size <= 8)
    }

    @Test fun broadRetryUsesDifferentTermsInsteadOfDeduplicatingTheRawPlanEntry() = runBlocking {
        val broadModes = mutableListOf<Boolean>()
        val question = "What is Orion battery capacity?"
        val candidate = ResearchCandidate("https://docs.example/orion-battery", "Orion battery capacity specification")
        val result = PublicWebResearch(WebFetcher { url ->
            if (url.endsWith("/robots.txt")) WebDocument(url, robots, "text/plain")
            else page(url, "Orion battery capacity specification", "The Orion battery capacity is 80 watt-hours. Published measurements describe Orion battery capacity under normal operating conditions.")
        }, DiscoveryProvider { _, broad ->
            broadModes += broad
            if (broad) DiscoveryResult(listOf(candidate), DiscoveryState.FOUND) else DiscoveryResult(emptyList(), DiscoveryState.EMPTY)
        }, biFallback = false).research(question) {}
        assertEquals(listOf(false, true), broadModes)
        assertEquals(candidate.url, result.sources.single().url)
    }

    @Test fun publisherRulesAndReadPageRejectionCannotBeReplacedWithSnippets() = runBlocking {
        val snippet = "Orion battery capacity is 87 watt-hours. Orion battery capacity can be measured with standard equipment under ordinary operating conditions."
        val excluded = "https://private.example/orion/battery"
        val unrelated = "https://wrong.example/orion/battery"
        val blocked = "https://limited.example/orion/battery"
        val readers = Collections.synchronizedList(mutableListOf<String>())
        val result = PublicWebResearch(WebFetcher { url ->
            readers += url
            when {
                url == "https://private.example/robots.txt" ->
                    WebDocument(url, "User-agent: *\nDisallow: /orion", "text/plain")
                url.endsWith("/robots.txt") -> WebDocument(url, robots, "text/plain")
                url == blocked -> throw WebRequestException(403)
                url == unrelated -> page(url, "An article about cooking", "An unrelated article explains why tomatoes and onions are used in cooking. It contains preparation notes, timing suggestions, and other useful kitchen information.")
                else -> error("A publisher that forbids this read must not be visited.")
            }
        }, DiscoveryProvider { _, _ -> DiscoveryResult(listOf(excluded, unrelated, blocked).map {
            ResearchCandidate(it, "Orion battery capacity", snippet = snippet)
        }, DiscoveryState.FOUND) }, allowSnippetFallback = true, biFallback = false).research("Orion battery capacity") {}
        assertFalse(readers.contains(excluded))
        assertEquals(listOf(blocked), result.sources.map { it.url })
        assertEquals("SEARCH_EXCERPT", result.sources.single().kind)
    }

    @Test fun directResearchReadsAllThreeRequestedPagesFromTheSamePublisher() = runBlocking {
        val requested = (1..3).map { "https://docs.example/orion/battery-$it" }
        val readers = Collections.synchronizedList(mutableListOf<String>())
        PublicWebResearch(WebFetcher { url ->
            if (url.endsWith("/robots.txt")) WebDocument(url, robots, "text/plain")
            else {
                readers += url
                page(url, "Orion battery", "The Orion battery supports all documented device modes. The reference explains how a power supply is selected and where a user can find the rated capacity.")
            }
        }, DiscoveryProvider { _, _ -> error("Direct questions must not use discovery.") }).research(
            "Summarize " + requested.joinToString(" ")
        ) {}
        assertEquals(requested.toSet(), readers.toSet())
    }

    @Test fun aFloodFromOnePublisherDoesNotPreventSearchingAnotherProvider() = runBlocking {
        val calls = mutableListOf<String>()
        val chain = DiscoveryChain(listOf(
            ConfiguredDiscovery("First") { _, _ ->
                calls += "first"
                DiscoveryResult((1..8).map { ResearchCandidate("https://one.example/orion-battery-$it", "Orion battery capacity") }, DiscoveryState.FOUND)
            },
            ConfiguredDiscovery("Second") { _, _ ->
                calls += "second"
                DiscoveryResult(listOf(ResearchCandidate("https://two.example/orion-battery", "Orion battery capacity")), DiscoveryState.FOUND)
            },
        ), ResearchTimeouts())
        val result = chain.discover(ResearchQuery("Orion battery capacity"), false)
        assertEquals(listOf("first", "second"), calls)
        assertTrue(result.candidates.any { it.url.startsWith("https://two.example/") })
        assertEquals(4, result.candidates.count { it.url.startsWith("https://one.example/") })
    }

    @Test fun emptyFallbackDoesNotEraseThePrimaryDiagnostic() = runBlocking {
        val chain = DiscoveryChain(listOf(
            ConfiguredDiscovery("Primary") { _, _ -> DiscoveryResult(emptyList(), DiscoveryState.MALFORMED) },
            ConfiguredDiscovery("Fallback") { _, _ -> DiscoveryResult(emptyList(), DiscoveryState.EMPTY) },
        ), ResearchTimeouts())
        assertEquals(DiscoveryState.MALFORMED, chain.discover(ResearchQuery("Orion battery"), false).state)
    }


    private fun page(url: String, title: String, body: String, date: String = "") =
        WebDocument(url, "<head><title>$title</title><meta property=\"article:published_time\" content=\"$date\"></head><main><p>$body</p></main>", "text/html")
}
