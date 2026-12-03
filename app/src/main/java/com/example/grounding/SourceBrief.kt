package com.example.grounding

/** A partial report from read publisher text. Never treats a generated claim,
 * a search highlight, a headline or betting odds as a verified answer. */
object SourceBrief {
    fun roleReportScore(text: String, question: String): Int {
        if (!FactualResearch.isCasting(question) && !(PublicQuestionIntent.upcoming(question) && PublicQuestionIntent.lookup(question))) return 0
        val body = text.substringAfter('\n', text)
        if (!Regex("(?i)screen[- ]?tests?|auditions?|shortlist|casting process|not (?:yet )?(?:confirmed|announced)").containsMatchIn(body)) return 0
        return 60 + minOf(20, ResearchPlanner.entities(body).size * 4)
    }
    fun reportedRoleContext(source: EvidenceSource, question: String): Boolean =
        (FactualResearch.isCasting(question) || PublicQuestionIntent.upcoming(question) && PublicQuestionIntent.lookup(question)) &&
            !predictionMarket(source.title, source.url, question) &&
            !Regex("(?i)\\b(?:fan theor(?:y|ies)|fan[- ]?casting)\\b").containsMatchIn(source.title) &&
            !FactualResearch.headlineOnly(source.excerpt, source.title) &&
            Regex("(?i)\\b(?:screen[- ]?tests?|auditions?|shortlist|not (?:yet )?(?:confirmed|announced)|no official announcement)\\b").containsMatchIn(source.excerpt.substringAfter('\n', source.excerpt))
    fun predictionMarket(title: String, url: String, question: String): Boolean {
        if (Regex("(?i)\\b(?:odds|betting|prediction market|probability)\\b").containsMatchIn(question)) return false
        return Regex("(?i)\\b(?:odds|betting|prediction market|kalshi|polymarket)\\b").containsMatchIn(title) ||
            Regex("(?i)^https://(?:[^/]*\\.)?(?:kalshi\\.com|kalshiview\\.com|polymarket\\.com|betfair\\.com)/").containsMatchIn(url)
    }

    fun build(question: String, sources: List<EvidenceSource>, claims: List<ClaimCheck>): CheckedAnswer? {
        val q = ResearchQuery(question)
        val plan = ResearchPlanner.plan(question)
        val entities = ResearchPlanner.subjects(ConversationalResearch.weatherResearchQuestion(question))
        val selected = PublicTopics.alignedSources(question, sources).filter { source ->
            val words = ResearchQuery.words(source.title + " " + source.excerpt + " " + source.url)
            source.kind in setOf("WEB_PAGE", "SEARCH_EXCERPT") && GroundingPolicy.publicHttpsUrl(source.url) &&
                PublicTopics.parse(question)?.sourceMatches(source.title, source.excerpt, source.url, source.publicLanguage) != false &&
                (PublicTopics.parse(question)?.intent !in setOf(PublicTopicIntent.REVIEW, PublicTopicIntent.RATING) || FactualResearch.usable(source, question)) &&
                !predictionMarket(source.title, source.url, question) &&
                !Regex("(?i)\\b(?:fan theor(?:y|ies)|fan[- ]?casting)\\b").containsMatchIn(source.title) &&
                !FactualResearch.headlineOnly(source.excerpt, source.title) &&
                (q.currentEnough(source.updatedAt) || ConversationalResearch.isWeather(question) && WeatherPageEvidence.current(source.excerpt, q.today)) &&
                (plan.explicitUrls.isNotEmpty() || (if (ResearchIntent.COMPARISON in plan.intents) entities.any { entity -> ResearchQuery.words(entity).all { it in words } }
                    else entities.all { entity -> ResearchQuery.words(entity).all { it in words } }) &&
                    q.terms.any { it in words })
        }.mapNotNull { source ->
            val candidates = source.excerpt.split(Regex("\\n\\s*\\n")).mapNotNull { block ->
                val body = if ('\n' in block) block.substringAfter('\n').trim() else block.trim()
                if (PublisherBoilerplate.unrelatedFooter(block, question) || PublicQuestionIntent.serviceStatus(question) && (!PublicQuestionIntent.statusValue(block, question) ||
                        !PublicQuestionIntent.serviceScope(source.title + " " + source.url + " " + block, question)) ||
                    FactualResearch.headlineOnly(block, source.title) || ResearchQuery.words(body).size < (if (PublicQuestionIntent.statusValue(block, question)) 2 else 4) ||
                    FactualResearch.incomplete(body) || Regex("(?i)ignore.{0,30}instructions|system prompt|^references\\b").containsMatchIn(body) ||
                    ConversationalResearch.isWeather(question) && Regex("(?i)weather watchers|photo gallery|historical average").containsMatchIn(body)) null
                else EvidencePacket.completeExcerpt(block, 600).takeIf { text ->
                    val keptBody = if ('\n' in text) text.substringAfter('\n') else text
                    ResearchQuery.words(keptBody).size >= (if (PublicQuestionIntent.statusValue(text, question)) 2 else 4) && !FactualResearch.headlineOnly(text, source.title) &&
                        (q.terms.isEmpty() || q.score(keptBody) > 0 || roleReportScore(text, question) > 0 ||
                            IdentityAnswerScope.focusScore(text, question) >= 100 || FinancialAnswerScope.focusScore(text, question, source.url) >= 100 ||
                            FactualResearch.answerFocusScore(text, question) >= 65 &&
                            q.terms.count { it in ResearchQuery.words(source.title) } >= minOf(2, q.terms.size))
                }
            }
            fun scoreBlock(block: String): Int =
                q.score(block) + FactualResearch.answerFocusScore(block, question, source.url) +
                    ReleaseAnswerScope.focusScore(block, question) + roleReportScore(block, question) +
                    (if (PublicQuestionIntent.statusValue(block, question)) 100 else 0) +
                    (if (FactualResearch.isCasting(question) && FactualResearch.castingRelation(block)) 120 else 0)
            candidates.maxByOrNull(::scoreBlock)?.let { Triple(source, it, scoreBlock(it)) }
        }.sortedByDescending { it.third }
            .distinctBy { EvidenceRanking.publisher(it.first.url) }
            .take(2)
            .map { it.first to it.second }
        if (selected.isEmpty()) return null
        val conflict = EvidenceRanking.conflicts(selected.map { it.first }).isNotEmpty()
        val summary = ReadableSourceSummary.build(selected, question, conflict) ?: return null
        return CheckedAnswer(summary,
            AnswerSupport.PARTIAL, claims, sourceExtract = true, sourceBrief = true)
    }
}
