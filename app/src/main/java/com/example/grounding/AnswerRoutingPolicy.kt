package com.example.grounding

import com.example.data.ChatMessageEntity
import java.time.LocalDate

enum class AnswerPath { LOCAL, WEB_GROUNDED, CLARIFICATION }

enum class RequestCategory {
    GENERAL_KNOWLEDGE,
    EXPLANATION_OR_REASONING,
    CALCULATION,
    CREATIVE_WRITING,
    CONVERSATION_FOLLOW_UP,
    CURRENT_INFORMATION,
    EXPLICIT_RESEARCH,
    SOURCE_VERIFICATION
}

data class AnswerRoute(val path: AnswerPath, val question: String, val reason: String,
    val requiresLive: Boolean = false, val requiresVerification: Boolean = false,
    val clarification: String = "", val localPart: String? = null,
    val reusedSources: List<EvidenceSource> = emptyList(), val privacyBlocked: Boolean = false,
    val researchAllowed: Boolean = false, val webDisabled: Boolean = false,
    val category: RequestCategory = RequestCategory.GENERAL_KNOWLEDGE)
data class AnswerRecovery(val localQuestion: String?, val notice: String, val status: String)

/** Chat-only intent routing. No additional model run; private history stays on device. */
object AnswerRoutingPolicy {
    private val transformation = Regex("(?i)^\\s*(?:please\\s+)?(?:write|draft|compose|imagine|brainstorm|translate|rewrite|improve|correct|rephrase|edit|polish|proofread|summari[sz]e|format|extract|convert)\\b|^(?:എഴുത|വിവർത്തനം|തിരുത്ത)|(?:^\\s*(?:please\\s+)?(?:give(?:\\s+me|\\s+us)?|suggest|share|list)\\s+(?:\\d+\\s+|some\\s+|a\\s+few\\s+)?(?:daily\\s+|practical\\s+|simple\\s+|quick\\s+|good\\s+|best\\s+|effective\\s+)*(?:productivity\\s+|study\\s+|focus\\s+|time\\s+management\\s+|morning\\s+|work\\s+|life\\s+|writing\\s+|coding\\s+)*(?:tips|ideas|habits|ways\\s+to\\s+improve|affirmations|prompts)\\b)")
    private val explicitResearch = Regex("(?i)(?:^\\s*(?:please\\s+)?|\\b(?:can|could|would) you\\s+|\\b(?:and|also)\\s+)(?:search(?: the web| online| for)?|look up|check online|research|find (?:the )?(?:(?:official|public) (?:[\\p{L}-]{1,24} ){0,3})?(?:sources|documentation))\\b|\\b(?:with|using|cite|give|provide|include) (?:cited |official |reliable )?(?:sources|citations|references)\\b|വെബിൽ|തിരയുക|അന്വേഷിക്കുക")
    private val verification = Regex("(?i)(?:^\\s*(?:please\\s+)?|\\b(?:can|could|would) you\\s+|\\b(?:and|also)\\s+)(?:verify|fact[- ]?check|cite|check (?:this|the) claim)\\b|\\b(?:with|using) (?:official )?(?:sources|citations|evidence)\\b|\\bofficial documentation\\b|സത്യമാണോ|സ്ഥിരീകരിക്കുക")
    private val fresh = Regex("(?i)\\b(?:latest|today|tonight|yesterday|currently|recent|this (?:week|month|year)|right now|news|headlines|current)\\b|ഇന്ന്|ഇപ്പോൾ|ഇപ്പോഴത്തെ|നിലവിലെ|ഏറ്റവും പുതിയ|പുതിയ വാർത്ത")
    private val technicalContext = Regex("(?i)\\b(?:current|recent|latest) (?:code|flow|messages?|conversation|example|implementation|function|snippet|draft|project|request|sentence|text)\\b")
    private val explanation = Regex("(?i)^\\s*(?:explain|define|describe|help me|how (?:does|do|can|could|to)|why (?:does|do|is|are)|what (?:is|are|does)|what['’]s the difference)\\b|വിശദീകരി|എങ്ങനെ|എന്താണ്|എന്തുകൊണ്ട്")
    private val concept = Regex("(?i)\\b(?:work|works|working|concept|definition|meaning|role|forecasting|measured|calculate|calculated|measurement|difference between|stand for|elasticity|cost basis)\\b")
    private val changing = Regex("(?i)\\b(?:weather|forecast|temperature|exchange rates?|stock prices?|price of|cost of|population|security patch|security update|support end|latest stable|supported (?:android |runtime )?versions?)\\b|കാലാവസ്ഥ|താപനില|വില|ജനസംഖ്യ")
    private val compatibility = Regex("(?i)\\b(?:compatible|compatibility|supports?|supported|requirements?|specifications?|benchmarks?|release date|launch date|available)\\b")
    private val product = Regex("(?i)\\b(?:android|phones?|pixel|iphone|litert(?:-lm)?|llama\\.cpp|gguf|qwen|gemma|runtimes?|gpu|npu|snapdragon|adreno)\\b")
    private val followUp = Regex("(?i)^\\s*(?:what about|how about|and |can it|does it|is it|explain it|explain that|make it|why is that)|\\b(?:he|she|his|her|there|that|it|its|previous example)\\b|അത്|അതിന്റെ|അവൻ|അവൾ")
    fun localOnly(question: String): Boolean = Regex("(?i)\\b(?:offline|without (?:web|search)|do not search|don't search)\\b|(?:^|[.;]\\s*|\\bplease\\s+)(?:(?:work|answer|respond|stay)\\s+)?locally\\b|(?:do not|don't) (?:use|search) (?:the )?(?:web|internet)|ഓഫ്‌ലൈൻ|വെബ് വേണ്ട").containsMatchIn(question)

    fun categorize(question: String, history: List<ChatMessageEntity> = emptyList()): RequestCategory {
        val q = question.trim()
        val instruction = q.substringBefore('\n')
        val task = q.replace(Regex("(?i)^\\s*(?:(?:can|could|would) you\\s+|please\\s+)+"), "")
        if (com.example.engine.LocalCalculation.evaluate(q) != null || com.example.engine.DeviceClock.recognises(q)) {
            return RequestCategory.CALCULATION
        }
        if (verification.containsMatchIn(instruction) || Regex("https?://").containsMatchIn(instruction)) {
            return RequestCategory.SOURCE_VERIFICATION
        }
        if (explicitResearch.containsMatchIn(instruction) || PublicQuestionIntent.externalRequest(instruction)) {
            return RequestCategory.EXPLICIT_RESEARCH
        }
        if (transformation.containsMatchIn(task) && !explicitResearch.containsMatchIn(q.substringBefore('\n').substringBefore(": "))) {
            return RequestCategory.CREATIVE_WRITING
        }
        if (ConversationalResearch.isContinue(q) || followUp.containsMatchIn(q) || (history.isNotEmpty() && Regex("(?i)^\\s*(?:what about|how about|and|can it|does it|is it|why)\\b").containsMatchIn(q))) {
            return RequestCategory.CONVERSATION_FOLLOW_UP
        }
        val signals = q.substringBefore('\n').replace(Regex("(?i)^\\s*(?:(?:can|could|would) you\\s+|please\\s+)+"), "").replace(technicalContext, "task context")
        val current = fresh.containsMatchIn(signals) || NewsIntent.isLiveRequest(signals) || PublicQuestionIntent.serviceStatus(signals) || PublicQuestionIntent.upcoming(signals) || changing.containsMatchIn(signals) || ConversationalResearch.isWeather(signals)
        if (current) {
            return RequestCategory.CURRENT_INFORMATION
        }
        val general = explanation.containsMatchIn(signals) && !current && (concept.containsMatchIn(signals) ||
            Regex("(?i)^\\s*(?:explain|define|describe|how (?:does|do|to)|why)\\b|വിശദീകരി|എങ്ങനെ|എന്താണ്").containsMatchIn(signals))
        if (general || explanation.containsMatchIn(signals)) {
            return RequestCategory.EXPLANATION_OR_REASONING
        }
        return RequestCategory.GENERAL_KNOWLEDGE
    }

    fun decide(question: String, allowed: Boolean = true, mode: GroundingMode = GroundingMode.AUTO,
        history: List<ChatMessageEntity> = emptyList(), today: LocalDate = LocalDate.now(), now: Long = System.currentTimeMillis(), conversationId: Long? = null): AnswerRoute {
        val q = question.trim()
        val category = categorize(q, history)
        if (Regex("(?i)^how much is on ai worth[?!. ]*$").matches(q))
            return AnswerRoute(AnswerPath.CLARIFICATION, q, "Ambiguous company name",
                clarification = "Do you mean OpenAI, xAI, or a different company? Please give its name.", category = category)
        if (ConversationalResearch.isContinue(q)) {
            val sameChat = history.filter { conversationId == null || it.conversationId == conversationId }
            val lastAssistant = sameChat.lastOrNull { it.role == "assistant" }
            val priorSources = lastAssistant?.takeIf { !it.groundingStatus.startsWith("LOCAL") && it.sourcesJson != "[]" }
                ?.let { GroundingResult.sources(it.sourcesJson) }.orEmpty()
            val priorQuestion = ConversationalResearch.question(q, history, conversationId)
            return if (allowed && mode != GroundingMode.OFF && priorSources.isNotEmpty() && !ConversationalResearch.isWeather(priorQuestion))
                AnswerRoute(AnswerPath.WEB_GROUNDED, priorQuestion, "Continue from retrieved sources", reusedSources = priorSources, researchAllowed = true, category = category)
            else AnswerRoute(AnswerPath.LOCAL, q, "Established knowledge, reasoning or conversation", researchAllowed = false, webDisabled = !allowed || mode == GroundingMode.OFF, category = category)
        }
        val instruction = q.substringBefore('\n')
        // Polite writing requests remain local even when their supplied subject
        // mentions news/today. Explicit research retains priority.
        val task = q.replace(Regex("(?i)^\\s*(?:(?:can|could|would) you\\s+|please\\s+)+"), "")
        val explicit = explicitResearch.containsMatchIn(instruction) || PublicQuestionIntent.externalRequest(instruction) || verification.containsMatchIn(instruction) || Regex("https?://").containsMatchIn(instruction)
        val verify = verification.containsMatchIn(instruction) || Regex("https?://").containsMatchIn(instruction)
        val privateInput = GroundingPolicy.containsCredential(q) || !explicit && Regex("(?i)\\b(?:my|our)\\s+(?:(?:current|recent|latest|private)\\s+)?(?:password|secret|key|token|chat|messages|notes|project|code|email|salary|medical)\\b").containsMatchIn(q)
        val calculation = com.example.engine.LocalCalculation.evaluate(q) != null || com.example.engine.DeviceClock.recognises(q)
        val conversational = Regex("(?i)^\\s*(?:hi|hello|hey|yes|no|ok(?:ay)?|sure|thanks?(?: you)?|thank you|good (?:morning|evening|night)|who are you|what can you do|how are you)[.!? ]*$").matches(q)
        val transform = transformation.containsMatchIn(task) && !explicitResearch.containsMatchIn(q.substringBefore('\n').substringBefore(": ")) && !Regex("https?://").containsMatchIn(q.substringBefore('\n'))
        val resolved = if (transform || calculation || privateInput || localOnly(q)) q else ConversationalResearch.question(q, history, conversationId)
        val publicTopic = PublicTopics.parse(resolved)
        if (conversational && history.lastOrNull { conversationId == null || it.conversationId == conversationId }?.groundingStatus == "NEEDS_SUBJECT")
            return AnswerRoute(AnswerPath.CLARIFICATION, q, "Title confirmation needs a named subject", clarification = ConversationalResearch.askSubject)
        val publicQuestion = resolved.substringBefore("(Public source topic:").trim()
        val signals = publicQuestion.substringBefore('\n').replace(Regex("(?i)^\\s*(?:(?:can|could|would) you\\s+|please\\s+)+"), "").replace(technicalContext, "task context")
        // Only mask an explicitly requested public title containing "I'm".
        // Arbitrary first-person descriptions of a film remain private.
        val personalSignals = if (publicTopic?.type == PublicEntityType.FILM &&
            Regex("(?i)^i[’']m\\s").containsMatchIn(publicTopic.subject) &&
            Regex("(?i)^(?:when|what|who|how|is|was|find|search)\\b").containsMatchIn(instruction))
            instruction.replace(Regex(Regex.escape(publicTopic.subject), RegexOption.IGNORE_CASE), " ") else instruction
        val personalContext = !explicit && Regex("(?i)\\b(?:my|our|I|we)\\b|എന്റെ|ഞാൻ|നമ്മുടെ").containsMatchIn(personalSignals) &&
            !changing.containsMatchIn(signals) && !ConversationalResearch.isWeather(signals) && !product.containsMatchIn(signals) && !ResearchQuery.isCurrentIncumbentQuery(signals)
        val current = fresh.containsMatchIn(signals) || NewsIntent.isLiveRequest(signals) || PublicQuestionIntent.serviceStatus(signals) || PublicQuestionIntent.upcoming(signals)
        val general = explanation.containsMatchIn(signals) && !current && (concept.containsMatchIn(signals) ||
            Regex("(?i)^\\s*(?:explain|define|describe|how (?:does|do|to)|why)\\b|വിശദീകരി|എങ്ങനെ|എന്താണ്").containsMatchIn(signals))
        val historic = !current && (Regex("(?i)\\b(?:history|historical|who was|when did|what year did)\\b").containsMatchIn(signals) ||
            Regex("\\b(?:18|19|20)\\d{2}\\b").findAll(signals).any { it.value.toInt() < today.year - 1 })
        val weatherRequest = ConversationalResearch.isWeather(signals) && !general
        val publicLookup = !general && !historic && !transform && !personalContext && PublicQuestionIntent.lookup(signals)
        val live = !transform && !calculation && !historic && !general && !personalContext && (current || changing.containsMatchIn(signals) || weatherRequest ||
            Regex("(?i)\\b(?:who won|winner of)\\b").containsMatchIn(signals) ||
            ResearchQuery.isCurrentIncumbentQuery(signals) || FactualResearch.isCasting(signals) ||
            product.containsMatchIn(signals) && (compatibility.containsMatchIn(signals) || Regex("(?i)\\b(?:costs?|prices?)\\b").containsMatchIn(signals)) ||
            Regex("(?i)\\b(?:what(?:['’]s| is)? (?:the )?(?:price|cost)|how much (?:is|does|for)|(?:movie|film|series|game|album).{0,35}(?:releas\\w*|review)|(?:releas\\w*|review).{0,35}(?:movie|film|series|game|album)|how is .{1,70}(?:movie|film)|when .{0,80}releas\\w*)\\b").containsMatchIn(signals))
        val localPart = if (live && !verify) mixedLocalPart(q) else null
        val publicFacetFollowUp = followUp.containsMatchIn(q) && resolved.contains("(Public source topic:") &&
            Regex("(?i)\\b(?:prices?|costs?|temperature|forecast|actors?|cast|releas\\w*|elections?|results?|votes?|seats?|counts?|compatibility|supported)\\b").containsMatchIn(q)
        val wantsWeb = explicit || publicTopic != null || live || weatherRequest || publicLookup || publicFacetFollowUp || ConversationalResearch.isRecheck(q) && resolved.contains("(Public source topic:") || mode == GroundingMode.ON
        val canSearch = allowed && mode != GroundingMode.OFF && !localOnly(q) && !privateInput && !personalContext && (!transform || explicit) && !calculation && !conversational
        if (PublicTopics.missingSubject(resolved) || history.none { it.role == "user" } && ConversationalResearch.needsSubject(q))
            return AnswerRoute(AnswerPath.CLARIFICATION, q, "Missing subject", clarification = ConversationalResearch.askSubject)
        val rustSearch = com.example.rustcore.RustIntelligence.queryRoute(canSearch, wantsWeb, privateInput,
            localOnly(q), calculation, transform, mode == GroundingMode.ON)
        // Android privacy/permission admission is never overridden by native policy.
        if (canSearch && (rustSearch ?: wantsWeb)) {
            val clarification = when {
                ConversationalResearch.needsSubject(resolved) -> ConversationalResearch.askSubject
                ConversationalResearch.needsPlace(resolved) -> ConversationalResearch.askPlace
                ConversationalResearch.needsNewsTopic(resolved) -> ConversationalResearch.askNewsTopic
                ConversationalResearch.isWeather(resolved) && !general && ConversationalResearch.weatherCity(resolved) == null &&
                    !Regex("https?://").containsMatchIn(resolved) -> ConversationalResearch.askCity
                else -> ""
            }
            if (clarification.isNotBlank()) return AnswerRoute(AnswerPath.CLARIFICATION, resolved, "Missing public subject or place", live, verify, clarification, category = category)
            val reuse = if (mode != GroundingMode.ON && !explicit && !current && followUp.containsMatchIn(q)) reusableEvidence(resolved, history, now) else emptyList()
            return AnswerRoute(AnswerPath.WEB_GROUNDED, resolved, if (explicit) "Requested external evidence" else if (publicTopic != null) "Public ${publicTopic.type.name.lowercase()} ${publicTopic.intent.name.lowercase()} lookup" else "Changing facts or runtime compatibility", live, verify, localPart = localPart, reusedSources = reuse, researchAllowed = true, category = category)
        }
        return AnswerRoute(AnswerPath.LOCAL, q, when {
            privateInput -> "Possible credentials stay on device"
            !canSearch && wantsWeb -> "Web unavailable or explicitly disabled"
            transform -> "Writing or supplied-text task"
            calculation -> "Local calculation"
            else -> "Established knowledge, reasoning or conversation"
        }, live, verify, localPart = localPart, privacyBlocked = GroundingPolicy.containsCredential(q),
            researchAllowed = canSearch, webDisabled = !allowed || mode == GroundingMode.OFF, category = category)
    }

    /** One recovery search when the local model cannot answer a public question.
     * Eligibility is fixed before inference: model text cannot override privacy/offline choices. */
    fun shouldResearchAfterLocalAnswer(route: AnswerRoute, answer: String): Boolean =
        route.path == AnswerPath.LOCAL && route.researchAllowed && !route.privacyBlocked &&
            !transformation.containsMatchIn(route.question) &&
            !ConversationalResearch.needsSubject(route.question) &&
            (LocalAnswerUncertainty.needsResearch(answer) || !ResponseQualityValidator.validate(route.question, answer, isLocalOnly = true).isValid)

    private fun mixedLocalPart(question: String): String? {
        val parts = question.split(Regex("(?i),?\\s+and\\s+(?=(?:(?:also )?(?:tell|give|show) me )?(?:what|which|who|when|where|the latest|latest|the current|current))|;\\s*|\\s+കൂടാതെ\\s+"), limit = 2)
        return parts.firstOrNull()?.trim(' ', ',', '?')?.takeIf {
            parts.size == 2 && explanation.containsMatchIn(it) && !fresh.containsMatchIn(it) && !changing.containsMatchIn(it) &&
                !verification.containsMatchIn(it) && !compatibility.containsMatchIn(it)
        }
    }

    /** Failure recovery never manufactures evidence or current observations. */
    fun recover(route: AnswerRoute, failure: ResearchFailure? = null): AnswerRecovery {
        val ml = Regex("[\\u0D00-\\u0D7F]").containsMatchIn(route.question)
        val failedStatus = (failure ?: ResearchFailure.INSUFFICIENT_EVIDENCE).name
        val failureNotice = failure?.notice.orEmpty()
        if (route.webDisabled && (route.requiresLive || route.requiresVerification)) return AnswerRecovery(route.localPart,
            if (ml) "വെബ് ഗവേഷണം ഓഫാണ്. ക്രമീകരണങ്ങളിൽ അത് പ്രവർത്തനക്ഷമമാക്കാം." else
                "Web research is off. Enable it in Web & grounding to check current sources.", "WEB_DISABLED")
        PublicTopics.parse(route.question)?.let { topic ->
            val reason = if (failure == null || failure == ResearchFailure.INSUFFICIENT)
                "I couldn't verify matching sources for ${topic.identity}. Check the title, language or release year, or share a public HTTPS source."
            else "I couldn't research ${topic.identity} right now. ${failure.notice}"
            return AnswerRecovery(null, reason, failedStatus)
        }
        val liveNotice = if (ml) "തത്സമയ വിവരങ്ങൾ ഇപ്പോൾ പരിശോധിക്കാൻ കഴിഞ്ഞില്ല." else if (ConversationalResearch.isWeather(route.question))
            "I couldn't check the live weather or temperature right now." else "I couldn't check the current information right now."
        if (route.requiresVerification) return AnswerRecovery(null, if (ml) "ആവശ്യപ്പെട്ട സ്രോതസ്സുകൾ പരിശോധിച്ച് ഉറപ്പിക്കാൻ കഴിഞ്ഞില്ല." else
            "I couldn't verify this from the requested sources right now. $failureNotice", failedStatus)
        if (route.requiresLive && route.localPart == null) return AnswerRecovery(null, "$liveNotice $failureNotice".trim(), failedStatus)
        if (route.localPart != null) return AnswerRecovery(route.localPart, "$liveNotice $failureNotice".trim(), "LOCAL_WITH_WEB_GAP")
        return AnswerRecovery(route.question, if (route.privacyBlocked) "" else if (failure != null) {
            if (ml) "വെബ് പരിശോധിക്കാനായില്ല; ഈ മറുപടി ഉപകരണത്തിലെ മോഡലിൽ നിന്നുള്ളതാണ്." else "Live sources weren't checked; this answer uses on-device knowledge. $failureNotice"
        } else "", if (route.privacyBlocked) "PRIVACY_BLOCKED" else if (failure != null) "LOCAL_UNVERIFIED" else "LOCAL")
    }

    private fun reusableEvidence(question: String, history: List<ChatMessageEntity>, now: Long): List<EvidenceSource> {
        val last = history.lastOrNull { it.role == "assistant" && it.groundingStatus in setOf("EVIDENCE_CITED", "PARTIALLY_SUPPORTED", "SOURCE_EXCERPTS", "SOURCE_BRIEF") } ?: return emptyList()
        val age = if (ConversationalResearch.isWeather(question)) 60_000L else 300_000L
        return GroundingResult.sources(last.sourcesJson).filter { now - it.retrievedAt in 0..age &&
            !SourceBrief.predictionMarket(it.title, it.url, question) &&
            FactualResearch.usable(it, question) && ResearchQuery(question).relevant(it.title + " " + it.excerpt) &&
            ResearchQuery(question).score(it.title + " " + it.excerpt) > 0 }
    }
}
