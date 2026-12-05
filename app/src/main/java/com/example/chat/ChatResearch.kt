package com.example.chat

import com.example.data.ChatMessageEntity
import com.example.grounding.*
import kotlinx.coroutines.CancellationException

internal enum class ChatMode(val label: String, val grounding: GroundingMode) {
    AUTO("Auto", GroundingMode.AUTO), LOCAL("Local only", GroundingMode.OFF),
    WEB("Web search", GroundingMode.ON), DEEP("Deep research", GroundingMode.ON);

    companion object {
        fun saved(value: String?): ChatMode = when (value) {
            "OFF" -> LOCAL
            "ON" -> WEB
            else -> entries.firstOrNull { it.name == value } ?: AUTO
        }
    }
}

/** Research admission, retrieval and verification are independent of model ownership. */
internal class ChatResearch(private val coordinator: GroundingCoordinator, private val deepCoordinator: GroundingCoordinator) {
    fun route(question: String, history: List<ChatMessageEntity>, mode: ChatMode, allowed: Boolean): AnswerRoute {
        return AnswerRoutingPolicy.decide(question, allowed && !privateText(question), mode.grounding, history,
            conversationId = history.lastOrNull()?.conversationId).let { route ->
            if (privateText(route.question)) route.copy(path = AnswerPath.LOCAL, question = question, researchAllowed = false,
                privacyBlocked = true) else route
        }
    }

    suspend fun answer(route: AnswerRoute, mode: ChatMode, progress: (String) -> Unit,
        report: suspend (GroundingResult, CheckedAnswer?) -> Unit = { _, _ -> },
        synthesize: suspend (String, List<EvidenceSource>) -> ChatOutput): ChatOutput {
        check(route.researchAllowed)
        val search = if (mode == ChatMode.DEEP) deepCoordinator else coordinator
        val evidence = if (route.reusedSources.isEmpty()) search.retrieve(route.question, true, GroundingMode.ON, SearchProviderId.WEB) {
            progress("${it.label}…")
        } else GroundingResult("SOURCES_RETRIEVED", route.reusedSources)
        if (evidence.sources.isEmpty()) {
            report(evidence, null)
            val missing = evidence.status in setOf("NEEDS_LOCATION", "NEEDS_SUBJECT")
            if (missing) return ChatOutput(evidence.notice, status = evidence.status)
            val recovery = AnswerRoutingPolicy.recover(route, evidence.failure)
            return ChatOutput(recovery.notice.ifBlank { evidence.notice }, status = "WEB_UNAVAILABLE", fallbackLink = evidence.fallbackLink)
        }

        val bestLink by lazy { ResearchLink.bestRead(route.question, evidence.sources) ?: evidence.fallbackLink }

        // A scoped observation or schedule can answer directly from the full publisher passages.
        val direct = CurrentWeatherAnswer.resolve(route.question, evidence.sources) ?:
            CurrentOfficeAnswer.resolve(route.question, evidence.sources)
        if (direct != null) {
            report(evidence, direct)
            return ChatOutput(direct.text, sources = evidence.sources,
                status = if (direct.support == AnswerSupport.CITED) "EVIDENCE_CITED" else "PARTIALLY_SUPPORTED",
                fallbackLink = if (direct.support == AnswerSupport.CITED) null else bestLink)
        }
        if (SoftwareReleaseAnswer.reference(route.question) != null) {
            val release = SoftwareReleaseAnswer.resolve(route.question, evidence.sources)
            report(evidence, release)
            return ChatOutput(release?.text ?: "I found related pages, but could not confirm which version the official release index lists as stable.",
                sources = evidence.sources, status = if (release == null) "SOURCES_ONLY" else "EVIDENCE_CITED",
                fallbackLink = if (release == null) bestLink else null)
        }
        if (EventQuery.parse(route.question) != null) {
            val extracted = EvidenceAnswer.resolve("", evidence.sources, route.question)
            if (extracted.support == AnswerSupport.CITED && extracted.sourceExtract) {
                report(evidence, extracted)
                return ChatOutput(extracted.text, sources = evidence.sources, status = "SOURCE_EXCERPTS")
            }
        }
        val draft = try { synthesize(route.question, evidence.sources) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { ChatOutput("") }
        progress("Checking citations…")
        val checked = EvidenceAnswer.resolve(draft.text, draft.sources.ifEmpty { evidence.sources }, route.question)
        // Check for a complete answer in the original passages even when
        // verification retained a partial answer from the compressed packet.
        val final = if (checked.support == AnswerSupport.CITED) checked else {
            val extracted = EvidenceAnswer.resolve("", evidence.sources, route.question)
            if (extracted.support == AnswerSupport.CITED || checked.support == AnswerSupport.INSUFFICIENT) extracted else checked
        }
        report(evidence, final)
        return when (final.support) {
            AnswerSupport.CITED -> ChatOutput(final.text, draft.model, evidence.sources, "EVIDENCE_CITED")
            AnswerSupport.PARTIAL -> ChatOutput(final.text, draft.model, evidence.sources, "PARTIALLY_SUPPORTED", fallbackLink = bestLink)
            AnswerSupport.INSUFFICIENT -> ChatOutput("I found relevant pages, but they did not establish the requested facts.",
                sources = evidence.sources, status = "SOURCES_ONLY", fallbackLink = bestLink)
        }
    }

    fun clear() { coordinator.clearTemporaryData(); deepCoordinator.clearTemporaryData() }

    companion object {
        private val privateInfo = Regex("(?i)\\b[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}\\b|\\b(?:my|our) (?:medical records?|diagnosis|prescriptions?|health records?|private files?|bank account|passport|account number|social security)\\b")
        fun privateText(text: String) = GroundingPolicy.containsCredential(text) || privateInfo.containsMatchIn(text)
    }
}
