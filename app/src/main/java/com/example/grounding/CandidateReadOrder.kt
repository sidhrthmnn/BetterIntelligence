package com.example.grounding

import java.time.temporal.ChronoUnit

/** Discovery metadata orders a bounded reading queue. It is not evidence. */
internal object CandidateReadOrder {
    fun ranked(
        candidates: List<ResearchCandidate>,
        plan: ResearchPlan,
        query: ResearchQuery,
        question: String,
        attempted: Set<String>,
        publisherReads: Map<String, Int>,
        covered: Set<Int>,
        limit: Int,
    ): List<ResearchCandidate> {
        if (limit <= 0) return emptyList()
        data class Lead(val candidate: ResearchCandidate, val url: String, val publisher: String,
            val score: Int, val facets: Set<Int>)
        val leads = candidates.mapNotNull { candidate ->
            if (!GroundingPolicy.publicHttpsUrl(candidate.url)) return@mapNotNull null
            val url = HtmlDiscovery.canonicalUrl(candidate.url)
            val publisher = EvidenceRanking.publisher(url)
            if (url in attempted || publisherReads.getOrDefault(publisher, 0) >= 2) return@mapNotNull null
            val combined = "${candidate.title} ${candidate.routingHint} ${url.substringBefore('?')}"
            val facets = plan.coverage(combined)
            val date = ResearchQuery.date(candidate.publishedAt)
            val recent = date?.takeIf { ResearchIntent.RECENT in plan.intents }?.let {
                when {
                    !query.currentEnough(it.toString()) -> -22
                    ChronoUnit.DAYS.between(it, query.today) in 0..7 -> 8
                    else -> 0
                }
            } ?: 0
            val score = facets.size * 8 + query.score(candidate.title) * 2 + query.score(combined) +
                EvidenceRanking.primaryRelevance(url, question) + EvidenceRanking.weatherPlaceScore(candidate.title, question) +
                FactualResearch.reviewPriority(candidate.title, url, question) + recent
            Lead(candidate, url, publisher, score, facets)
        }.sortedByDescending { it.score }.distinctBy { it.url }.toMutableList()
        val scheduled = publisherReads.toMutableMap()
        val projected = covered.toMutableSet()
        val ordered = mutableListOf<ResearchCandidate>()
        while (leads.isNotEmpty() && ordered.size < limit) {
            val best = leads.filter { scheduled.getOrDefault(it.publisher, 0) < 2 }.maxByOrNull {
                val additional = if (plan.focuses.size > 1) (it.facets - projected).size * 22 else 0
                val novelty = if (scheduled.getOrDefault(it.publisher, 0) == 0) 15 else 0
                it.score + additional + novelty
            } ?: break
            leads.remove(best)
            scheduled.merge(best.publisher, 1, Int::plus)
            projected += best.facets
            ordered += best.candidate
        }
        return ordered
    }
}
