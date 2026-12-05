package com.example.grounding

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A user-clicked lead, never a citation or input to answer synthesis. */
@ConsistentCopyVisibility
data class ResearchLink private constructor(val title: String, val url: String, val wasRead: Boolean) {
    companion object {
        private val privateParam = Regex(
            "(?i)(?:^|[_-])(?:token|keys?|secret|password|auth|authorization|email|session|signature|sig|credential|code)(?:$|[_-])"
        )
        private val pageSeparators = Regex("[/_-]+")
        private val whitespace = Regex("[\\p{Cntrl}\\p{Cf}\\s]+")
        private val nonArticle = setOf("search", "login", "signin", "signup", "redirect", "out", "privacy", "terms", "consent")

        fun create(title: String, url: String, wasRead: Boolean): ResearchLink? {
            if (url.length > 1500 || !GroundingPolicy.publicHttpsUrl(url)) return null
            val parsed = url.toHttpUrlOrNull() ?: return null
            if (parsed.queryParameterNames.any { privateParam.containsMatchIn(it) } ||
                parsed.pathSegments.any { it.lowercase() in nonArticle }) return null
            return ResearchLink(title.replace(whitespace, " ").trim().take(150).ifBlank { parsed.host },
                HtmlDiscovery.canonicalUrl(url), wasRead)
        }

        internal fun bestRead(question: String, sources: List<EvidenceSource>, query: ResearchQuery = ResearchQuery(question)): ResearchLink? {
            val plan = ResearchPlanner.plan(question, query.today)
            return sources.asSequence().filter { source ->
                source.kind == "WEB_PAGE" && source.excerpt.isNotBlank() && EvidenceRanking.acceptable(source, plan) &&
                    !EvidenceRanking.contextOnly(source, plan)
            }.mapNotNull { source -> create(source.title, source.url, true)?.let { it to EvidenceRanking.score(source, plan) } }
                .maxByOrNull { it.second }?.first
        }

        internal fun bestUnread(question: String, candidates: List<ResearchCandidate>, rejected: Set<String>,
            query: ResearchQuery): ResearchLink? {
            val plan = ResearchPlanner.plan(question, query.today)
            return candidates.asSequence().mapNotNull { candidate ->
                val link = create(candidate.title, candidate.url, false) ?: return@mapNotNull null
                if (link.url in rejected || candidate.title.isBlank()) return@mapNotNull null
                val path = link.url.toHttpUrlOrNull()?.encodedPath.orEmpty()
                if (path == "/" || path.isBlank()) return@mapNotNull null
                val titleAndPath = "${candidate.title} ${path.replace(pageSeparators, " ")}"
                if (!ExactIdentity.accepts(question, titleAndPath) || ExactIdentity.urlConflicts(question, link.url) ||
                    query.isPrediction(candidate.title) || SourceBrief.predictionMarket(candidate.title, link.url, question) ||
                    !WeatherPageEvidence.requestedDay(candidate.title, question) ||
                    query.publicTopic?.subjectMatches(titleAndPath) == false ||
                    !query.currentEnough(candidate.publishedAt)) return@mapNotNull null
                val titleWords = ResearchQuery.words(titleAndPath)
                val subjectMatch = plan.entities.isEmpty() || plan.entities.any {
                    val words = ResearchQuery.words(it)
                    words.isNotEmpty() && titleWords.containsAll(words)
                }
                // Snippets can contain untrusted claims or unrelated text; only
                // the actual result title and path can qualify an unread lead.
                val facets = plan.coverage(titleAndPath).size
                if (!subjectMatch || facets == 0 || !query.relevant(titleAndPath) &&
                    !(plan.focuses.size > 1 && plan.entities.isNotEmpty())) return@mapNotNull null
                link to (facets * 18 + query.score(candidate.title) * 2 + EvidenceRanking.primaryRelevance(link.url, question))
            }.maxByOrNull { it.second }?.first
        }
    }
}
