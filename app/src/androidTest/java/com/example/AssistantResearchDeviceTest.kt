package com.example

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.example.grounding.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Public, fixed queries exercise real Android HTTPS and deterministic synthesis. */
class AssistantResearchDeviceTest {
    @Test fun measureLiveExtractionAndCitations() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("assistantLiveWeb") == "true")
        val context = instrumentation.targetContext
        check(context.packageName.endsWith(".validation"))
        val timeout = ResearchTimeouts(discoveryMs = 7_000, retryMs = 4_000, overallMs = 25_000)
        val new = PublicWebResearch(timeouts = timeout, researchBudgetMs = 25_000, configuredFallback = { fetcher ->
            listOf(ConfiguredDiscovery("Wikipedia", JsonSearchProvider(SearchApi.WIKIPEDIA, fetcher)))
        })
        val corpus = listOf("When is the next event in O2 Greenwich?", "Who is acting as Doom in Avengers Doomsday?",
            "What's the latest Android version?", "Find documentation for zxqvbi-nonexistent-73928461")
        val rows = JSONArray()
        for ((index, question) in corpus.withIndex()) {
            val start = SystemClock.elapsedRealtime()
            val evidence = withTimeoutOrNull(25_000) { new.research(question) {} }
                ?: ResearchOutcome(emptyList(), ResearchFailure.PROVIDER_TIMEOUT)
            val checked = EvidenceAnswer.resolve("", evidence.sources, question)
            val ids = evidence.sources.map { it.id }.toSet()
            val citations = Regex("\\[(\\d+)]").findAll(checked.text).map { it.groupValues[1].toInt() }.toList()
            val elapsed = SystemClock.elapsedRealtime() - start
            assertTrue("Invalid citation ID for $question", citations.all { it in ids })
            if (index == corpus.lastIndex) assertTrue("Unsupported claim about invented entity", checked.support == AnswerSupport.INSUFFICIENT)
            rows.put(JSONObject().put("fixture", index).put("elapsedMs", elapsed)
                .put("sources", ids.size).put("citations", citations.size).put("support", checked.support.name)
                .put("failure", evidence.failure?.name.orEmpty()).put("providers", JSONArray(evidence.metrics.providers)))
            context.openFileOutput("assistant-research.json", 0).use { it.write(rows.toString(2).toByteArray()) }
        }
    }
}
