package com.example.grounding

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetAddress
import java.net.UnknownHostException

/** Checked at DNS resolution time, including every manually followed redirect. */
object PublicWebDns : Dns {
    fun isPublic(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val b = address.address.map { it.toInt() and 255 }
        return when (b.size) {
            4 -> b[0] !in setOf(0, 10, 127) && b[0] < 224 &&
                !(b[0] == 100 && b[1] in 64..127) && !(b[0] == 169 && b[1] == 254) &&
                !(b[0] == 172 && b[1] in 16..31) && !(b[0] == 192 && b[1] in setOf(0, 168)) &&
                !(b[0] == 198 && b[1] in 18..19)
            16 -> b[0] and 0xfe != 0xfc && !(b[0] == 0x20 && b[1] == 1 && b[2] == 0x0d && b[3] == 0xb8)
            else -> false
        }
    }
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = Dns.SYSTEM.lookup(hostname)
        if (addresses.isEmpty() || addresses.any { !isPublic(it) }) throw UnknownHostException("Public website required")
        return addresses
    }
}

data class WebDocument(val url: String, val text: String, val contentType: String, val robotsTag: String = "")
fun interface WebFetcher {
    suspend fun fetch(url: String): WebDocument
    suspend fun fetchApi(url: String, headers: Map<String, String> = emptyMap()): WebDocument {
        require(headers.isEmpty())
        return fetch(url)
    }
    suspend fun postJson(url: String, json: String, permitted: suspend (String) -> Boolean): WebDocument {
        check(permitted(url)) { "Search permission is off" }
        return fetch(url)
    }
    fun session(maxRequests: Int): WebFetcher = this
    // Production transport invokes the guard BEFORE every redirect target is read.
    suspend fun fetchPage(url: String, permitted: suspend (String) -> Boolean): WebDocument {
        check(permitted(url)) { "Publisher does not permit this read" }
        return fetch(url).also { check(it.url == url || permitted(it.url)) }
    }
}

/** Bounded local page reading with anonymous discovery and real publisher evidence.
 * No cloud model, API key, proxy, account, scripts, cookies or background crawling.
 */
class PublicWebResearch(private val fetcher: WebFetcher = SearchHttp(), private val discoveryOverride: DiscoveryProvider? = null,
    private val discoveryAllowed: suspend () -> Boolean = { true }, private val researchBudgetMs: Long = 55_000,
    private val timeouts: ResearchTimeouts = ResearchTimeouts(), private val biFallback: Boolean = true,
    private val alternativeProviders: List<ConfiguredDiscovery> = emptyList(),
    private val clock: java.time.Clock = java.time.Clock.systemDefaultZone(),
    private val localRanking: ((String, List<EvidenceSource>) -> Map<String, Double>)? = null,
    val maxSearchAttempts: Int = 3,
    private val configuredProviders: suspend (WebFetcher) -> List<ConfiguredDiscovery> = { emptyList() },
    private val configuredFallback: suspend (WebFetcher) -> List<ConfiguredDiscovery> = { emptyList() },
    private val confirmAcrossProviders: Boolean = false,
    private val allowSnippetFallback: Boolean = false) : SearchProvider {
    private val robots = ResearchRobots(fetcher)
    private val discoveryCircuits = mutableMapOf<String, DiscoveryCircuit>()
    private val biIndex = BiDiscovery(fetcher, robots, discoveryAllowed, timeouts)
    override fun clearTemporaryData() { biIndex.clear() }
    companion object {
        fun article(page: WebDocument, id: Int, question: String): EvidenceSource? = WebPageExtractor.article(page, id, question)
    }

    override suspend fun search(question: String): List<EvidenceSource> = research(question) {}.sources

    override suspend fun research(question: String, progress: (ResearchStage) -> Unit): ResearchOutcome {
        val inherited = kotlinx.coroutines.currentCoroutineContext()[ResearchDeadline]
        return withContext(Dispatchers.IO + (inherited ?: ResearchDeadline(minOf(researchBudgetMs, timeouts.overallMs)))) {
        progress(ResearchStage.UNDERSTANDING)
        // Finish with the evidence already read before the outer deadline.
        // Previously a slow final page could discard all successful earlier reads.
        val started = System.nanoTime() / 1_000_000
        val deadline = checkNotNull(kotlinx.coroutines.currentCoroutineContext()[ResearchDeadline])
        fun remaining() = deadline.remainingMs()
        require(!GroundingPolicy.containsCredential(question)) { "Do not search for credentials" }
        if (ConversationalResearch.needsSubject(question)) return@withContext ResearchOutcome(emptyList(), ResearchFailure.INSUFFICIENT)
        val basePlan = ResearchPlanner.plan(question, java.time.LocalDate.now(clock))
        val local = kotlinx.coroutines.currentCoroutineContext()[LocalPlanContext]?.plan
        val plan = if (local != null && basePlan.event == null && basePlan.explicitUrls.isEmpty()) basePlan.copy(
            searches = (basePlan.searches.take(1) + local.queries + basePlan.searches.drop(1)).distinct().take(3)) else basePlan
        val transport = fetcher.session(24)
        val permitted: suspend (String) -> Boolean = { discoveryAllowed() && robots.requireAllowed(it, transport) }
        val explicit = plan.explicitUrls
        val predecessor = if (explicit.isEmpty()) ExactIdentity.sequelFallback(question) else null
        // A broad reformulation must leave room for an explicit predecessor
        // lookup. That evidence can explain uncertainty, not confirm a sequel.
        val targetedSearchLimit = maxSearchAttempts - if (predecessor != null && maxSearchAttempts > 1) 1 else 0
        val targetedReadLimit = if (predecessor != null) 6 else 8
        val query = ResearchQuery(question, java.time.LocalDate.now(clock))
        val possibleSpellings = linkedSetOf<String>()
        val rawDiscovered = java.util.Collections.synchronizedList(mutableListOf<ResearchCandidate>())
        val apiTransport = object : WebFetcher by transport {
            override suspend fun fetchApi(url: String, headers: Map<String, String>): WebDocument {
                if (!discoveryAllowed()) throw PublisherPermissionException()
                return transport.fetchApi(url, headers)
            }
        }
        val configured = configuredProviders(apiTransport) +
            listOf(ConfiguredDiscovery("Exa", discoveryOverride ?: ExaDiscovery(transport, discoveryAllowed, timeouts, includeSnippets = allowSnippetFallback))) +
            alternativeProviders + configuredFallback(apiTransport)
        val discovery = DiscoveryChain(configured, timeouts, discoveryCircuits, discoveryAllowed, confirmAcrossProviders)
        var providerFailure: ResearchFailure? = null
        var discoveredCount = 0
        var retryCount = 0
        var httpCategory = ""
        var fallbackUsed = false
        val publisherFailures = java.util.Collections.synchronizedList(mutableListOf<ResearchFailure>())
        val access = java.util.concurrent.ConcurrentHashMap<String, Int>()
        var discoveryFailed = false
        var blocked = false
        var discoveryTimedOut = false
        val readTimeouts = java.util.concurrent.atomic.AtomicInteger()
        val failedReads = java.util.concurrent.atomic.AtomicInteger()
        var rounds = 0
        var recoveryAttempts = 0
        val executedSearches = mutableSetOf<String>()
        fun eligible(candidates: List<ResearchCandidate>, activeQuery: ResearchQuery = query, activeQuestion: String = question) =
            candidates.filter { WeatherPageEvidence.requestedDay(it.title, activeQuestion) && !SourceBrief.predictionMarket(it.title, it.url, activeQuestion) && !ExactIdentity.urlConflicts(activeQuestion, it.url) && activeQuery.candidateRelevant("${it.title} ${it.url}", it.routingHint) && !activeQuery.isPrediction(it.title) &&
                (!FactualResearch.speculativeCasting(activeQuestion, it.title) || Regex("(?i)screen[- ]?tests?|auditions?|shortlist|not (?:yet )?(?:confirmed|announced)").containsMatchIn(it.title)) }
        suspend fun discover(search: String, broad: Boolean, activeQuery: ResearchQuery = query, activeQuestion: String = question,
            alternativeFirst: Boolean = false): List<ResearchCandidate>? {
            val resolvedQuery = ResearchQuery(activeQuestion, java.time.LocalDate.now(clock), searchOverride = search)
            val outgoing = ExaDiscovery.searchText(resolvedQuery, broad).lowercase(java.util.Locale.ROOT)
            if (outgoing.isBlank() || !executedSearches.add("$outgoing|$alternativeFirst")) return emptyList()
            if (!discoveryAllowed()) { discoveryFailed = true; providerFailure = ResearchFailure.PROVIDER_ACCESS_DENIED; return null }
            val searchLimit = if (activeQuestion == question) targetedSearchLimit else maxSearchAttempts
            if (rounds >= searchLimit) return emptyList()
            rounds++
            if (!deadline.permits()) { discoveryTimedOut = true; providerFailure = ResearchFailure.PROVIDER_TIMEOUT; return null }
            val result = withTimeoutOrNull(remaining().coerceAtLeast(1)) {
                try { discovery.discover(resolvedQuery, broad, alternativeFirst) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { DiscoveryResult(emptyList(), DiscoveryState.UNAVAILABLE) }
            } ?: DiscoveryResult(emptyList(), DiscoveryState.TIMEOUT)
            discoveredCount += result.candidates.size
            rawDiscovered += result.candidates
            retryCount += (result.attempts - 1).coerceAtLeast(0)
            if (result.httpCategory.isNotEmpty()) httpCategory = result.httpCategory
            result.failure?.let { failure ->
                if (providerFailure == null || failure != ResearchFailure.NO_SEARCH_RESULTS) providerFailure = failure
            }
            if (result.state == DiscoveryState.TIMEOUT) { discoveryTimedOut = true; return null }
            if (result.state in setOf(DiscoveryState.BLOCKED, DiscoveryState.RATE_LIMITED, DiscoveryState.UNAVAILABLE, DiscoveryState.NETWORK_UNAVAILABLE, DiscoveryState.MALFORMED)) {
                discoveryFailed = true; blocked = result.state in setOf(DiscoveryState.BLOCKED, DiscoveryState.RATE_LIMITED); return null
            }
            activeQuery.publicTopic?.let { topic -> result.candidates.forEach { candidate ->
                PublicTopics.possibleSpelling(topic, candidate.title)?.let(possibleSpellings::add)
            } }
            return eligible(result.candidates, activeQuery, activeQuestion)
        }

        suspend fun discoveredLinks(): List<ResearchCandidate> {
            progress(ResearchStage.SEARCHING)
            val candidates = mutableListOf<ResearchCandidate>()
            // At most three discovery pages in total, including reformulation.
            // Sequential discovery stops immediately on a challenge/denial.
            var searches = 0
            for (search in plan.searches.take(1)) {
                val result = discover(search, false); searches++
                candidates += result.orEmpty()
                if (result == null || blocked) break
            }
            if (candidates.isEmpty() && query.publicTopic == null && !blocked && !discoveryFailed && searches < 3) {
                if (plan.event == null && plan.searches.isNotEmpty()) candidates += discover(plan.searches.first(), true).orEmpty()
            }
            return candidates
        }
        val seen = mutableSetOf<String>()
        val attempted = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val rejectedLeads = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val domains = mutableMapOf<String, Int>()
        val reads = Semaphore(4)
        val childReads = java.util.concurrent.atomic.AtomicInteger(2)
        val fallbackExcerpts = java.util.Collections.synchronizedList(mutableListOf<EvidenceSource>())
        fun recordSnippetFallback(candidate: ResearchCandidate) {
            if (!allowSnippetFallback || candidate.snippet.length < 80 || !GroundingPolicy.publicHttpsUrl(candidate.url)) return
            val canonical = runCatching { HtmlDiscovery.canonicalUrl(candidate.url) }.getOrNull() ?: return
            fallbackExcerpts += EvidenceSource(
                id = 0,
                title = candidate.title.ifBlank { canonical }.take(200),
                url = canonical,
                excerpt = candidate.snippet,
                retrievedAt = System.currentTimeMillis(),
                updatedAt = candidate.publishedAt,
                kind = "SEARCH_EXCERPT",
                dateKind = if (candidate.publishedAt.isNotBlank()) "PUBLISHED" else "",
                discoveryProvider = candidate.provider
            )
        }
        fun admitChild(url: String, reserveVenueProfile: Boolean = false): Boolean = synchronized(childReads) {
            val reserve = if (reserveVenueProfile && plan.event != null) 1 else 0
            if (childReads.get() <= reserve || !attempted.add(HtmlDiscovery.canonicalUrl(url))) false
            else { childReads.decrementAndGet(); true }
        }
        val sources = mutableListOf<EvidenceSource>()
        val venueProfiles = java.util.concurrent.ConcurrentLinkedQueue<EvidenceSource>()
        val extraReads = java.util.concurrent.atomic.AtomicInteger()
        val extraction = java.util.concurrent.ConcurrentHashMap<String, Int>()
        fun extract(page: WebDocument, provider: String, activeQuestion: String = question): EvidenceSource? {
            val result = WebPageExtractor.extract(page, 0, activeQuestion)
            extraction.merge(result.category, 1, Int::plus)
            extraction.merge("PASSAGES", result.passages, Int::plus)
            if (result.source == null) {
                val reason = when (result.category) {
                    "ACCESS_RESTRICTED", "JAVASCRIPT_REQUIRED" -> ResearchFailure.PUBLISHER_CHALLENGE
                    "UNSUPPORTED_TYPE" -> ResearchFailure.UNSUPPORTED_CONTENT
                    else -> ResearchFailure.EMPTY_EXTRACTION
                }
                publisherFailures += reason; access.merge(reason.name, 1, Int::plus)
            }
            return result.source?.copy(discoveryProvider = provider)
        }
        var readCount = 0
        fun enough(): Boolean {
            val selected = EvidenceRanking.select(sources, plan)
            if (plan.event != null) return EventAnswer.resolve(question, selected, clock.instant())?.support == AnswerSupport.CITED
            if (SoftwareReleaseAnswer.resolve(question, selected, query.today) != null) return true
            if (CurrentWeatherAnswer.handles(question) && selected.none {
                CurrentWeatherAnswer.hasReading(it, question) ||
                    it.kind == "WEB_PAGE" && "Observed temperature:" in it.excerpt &&
                    WeatherPageEvidence.current(it.excerpt, query.today)
            }) return false
            val covered = selected.flatMap { plan.coverage(it.excerpt) }.toSet()
            val financingAmount = selected.any { FinancialAnswerScope.focusScore(it.excerpt, question, it.url) >= 100 }
            return (!FactualResearch.needsAnswerFocus(question) || selected.any { FactualResearch.answerFocusScore(it.excerpt, question, it.url) >= 65 }) &&
                (query.publicTopic?.intent != PublicTopicIntent.REVIEW || selected.any { FactualResearch.reviewKind(it.title, it.url) == "CRITIC" }) &&
                (covered.size == plan.focuses.size || financingAmount) && (selected.size >= 2 || selected.size == 1 &&
                (explicit.isNotEmpty() || EvidenceRanking.primaryRelevance(selected.single().url, question) > 0)) && EvidenceRanking.conflicts(selected).isEmpty()
        }
        suspend fun readCandidates(candidates: List<ResearchCandidate>, activePlan: ResearchPlan = plan,
            activeQuery: ResearchQuery = query, activeQuestion: String = question, limit: Int = 8) {
        val covered = sources.flatMap { activePlan.coverage(it.excerpt) }.toSet()
        val readLimit = if (activeQuestion == question) targetedReadLimit else 8
        val maxReads = minOf(limit, (readLimit - readCount).coerceAtLeast(0))
        val direct = activePlan.explicitUrls.isNotEmpty()
        val ordered = if (direct) candidates.distinctBy { HtmlDiscovery.canonicalUrl(it.url) }
            .filter { HtmlDiscovery.canonicalUrl(it.url) !in attempted }.take(maxReads)
        else CandidateReadOrder.ranked(candidates, activePlan, activeQuery, activeQuestion, attempted, domains, covered, maxReads)
        if (ordered.isNotEmpty()) progress(ResearchStage.READING)
        // Read in waves: stop after enough evidence instead of fetching every result.
        for (wave in ordered.chunked(4)) {
            if (!deadline.permits()) break
            val admitted = wave.filter { attempted.add(HtmlDiscovery.canonicalUrl(it.url)) && (direct || domains.merge(domain(it.url), 1, Int::plus)!! <= 2) }
            readCount += admitted.size
            val fetched = admitted.map { candidate -> async {
                reads.withPermit {
                    var finished = false
                    var retained: EvidenceSource? = null
                    var mayUseExcerpt = false
                    val result = withTimeoutOrNull(minOf(timeouts.publisherMs, remaining())) {
                        try {
                            val page = transport.fetchPage(candidate.url, permitted)
                            extraction.merge("FETCH_2XX", 1, Int::plus)
                            val source = extract(page, candidate.provider, activeQuestion)
                            // If we opened the page and it failed extraction or scoped
                            // relevance, do not suggest it later as an unread lead.
                            rejectedLeads += HtmlDiscovery.canonicalUrl(candidate.url)
                            val event = activePlan.event
                            fun acceptable(value: EvidenceSource): Boolean {
                                if (EvidenceRanking.acceptable(value, activePlan)) return true
                                extraction.merge("REJECTED_RELEVANCE_OR_DATE", 1, Int::plus)
                                publisherFailures += if (event != null) ResearchFailure.EVENT_DATES_UNVERIFIED else ResearchFailure.RELEVANCE_REJECTED
                                return false
                            }
                            if (source != null && acceptable(source)) {
                                retained = source
                                if (event != null && source.events.isNotEmpty() && source.events.none { event.matches(it) }) {
                                    val profile = WebPageExtractor.venueLinks(page).firstOrNull { link ->
                                        VenueContext.publisherHint(source) > 0 || Regex("(?i)getting (?:here|to)|directions|find us|venue (?:information|address)").containsMatchIn(link.title)
                                    }
                                    if (profile != null && admitChild(profile.url)) {
                                        extraReads.incrementAndGet()
                                        try {
                                            withTimeoutOrNull(minOf(3000, remaining().coerceAtLeast(1))) {
                                                extract(transport.fetchPage(profile.url, permitted), candidate.provider, activeQuestion)?.takeIf { VenueContext.profile(it, event) }?.let(venueProfiles::add)
                                            }
                                        } catch (e: CancellationException) { throw e } catch (e: Exception) {
                                            access.merge(ResearchErrors.publisher(e).name, 1, Int::plus)
                                        }
                                    }
                                }
                                source
                            }
                            else {
                                // A landing/hub page may link to the actual article or benchmark sub-page.
                                // A duplicate first link must not hide the next
                                // useful lead, and direct URLs must stay direct.
                                val child = if (direct) null else WebPageExtractor.relevantLinks(page, activeQuestion)
                                    .firstOrNull { admitChild(it.url, reserveVenueProfile = true) }
                                if (child != null) {
                                    extraReads.incrementAndGet()
                                    extract(transport.fetchPage(child.url, permitted), candidate.provider, activeQuestion)?.takeIf(::acceptable)
                                }
                                else null
                            }
                        } catch (e: CancellationException) { throw e } catch (e: Exception) {
                            extraction.merge(if (e is WebRequestException) "FETCH_${e.statusCode / 100}XX" else "FETCH_ERROR", 1, Int::plus)
                            failedReads.incrementAndGet(); val reason = ResearchErrors.publisher(e)
                            // Ordinary access restrictions may retain a provider-supplied excerpt.
                            // No fallback over robots rules, legal restrictions, an unsafe transport,
                            // or a page that was read but did not support the question.
                            mayUseExcerpt = e is WebRequestException && e.statusCode in setOf(403, 429)
                            if (reason in setOf(ResearchFailure.ROBOTS_DISALLOWED, ResearchFailure.ROBOTS_UNAVAILABLE,
                                    ResearchFailure.PUBLISHER_LEGALLY_RESTRICTED, ResearchFailure.PUBLISHER_TLS_FAILED) ||
                                e is PublisherPermissionException || e is WebRequestException && e.statusCode in setOf(401, 404, 410)) {
                                rejectedLeads += HtmlDiscovery.canonicalUrl(candidate.url)
                            }
                            publisherFailures += reason; access.merge(reason.name, 1, Int::plus); null
                        }
                        .also { finished = true }
                    }
                    if (!finished) { readTimeouts.incrementAndGet(); publisherFailures += ResearchFailure.PUBLISHER_TIMEOUT; access.merge("PUBLISHER_TIMEOUT", 1, Int::plus) }
                    val finalSource = result ?: retained ?: candidate.instantAnswer?.takeIf {
                        LegacyTopicEvidence.summaryAllowed(activeQuestion) && EvidenceRanking.acceptable(it, activePlan)
                    }
                    if (finalSource == null && mayUseExcerpt) recordSnippetFallback(candidate)
                    finalSource
                }
            } }.awaitAll().filterNotNull()
            fetched.forEach { if (seen.add(it.url)) sources += it }
            while (true) { val profile = venueProfiles.poll() ?: break; if (seen.add(profile.url)) sources += profile }
            if (enough()) break
        }
        }
        val reference = if (explicit.isEmpty()) SoftwareReleaseAnswer.reference(question) else null
        if (reference != null) readCandidates(listOf(reference))
        val links = when {
            explicit.isNotEmpty() -> explicit.map { ResearchCandidate(it, "") }
            reference != null && enough() -> emptyList()
            else -> discoveredLinks()
        }
        // The first result page must not exhaust the budget for a multi-part
        // question. Keep two publisher reads for each remaining focused query.
        val reserveFocusedReads = explicit.isEmpty() && plan.searches.size > 1 &&
            (plan.focuses.size > 1 || FactualResearch.needsAnswerFocus(question) ||
                plan.event != null || CurrentWeatherAnswer.handles(question))
        val firstLimit = if (reserveFocusedReads) targetedReadLimit - 2 * (plan.searches.size - 1) else targetedReadLimit
        readCandidates(links, limit = firstLimit)
        if (explicit.isEmpty() && links.isNotEmpty() && sources.isEmpty() && deadline.permits(1000) && configured.size > 1) {
            val retry = plan.searches.getOrNull(1) ?: plan.searches.firstOrNull()
            if (retry != null) {
                recoveryAttempts++
                progress(ResearchStage.SEARCHING)
                readCandidates(discover(retry, false, alternativeFirst = true).orEmpty(),
                    limit = if (reserveFocusedReads) 2 else 8)
            }
        }
        // Expand only after actual passages fail to cover the requested facets.
        if (explicit.isEmpty() && !enough() && !blocked && providerFailure != ResearchFailure.NETWORK_UNAVAILABLE) {
            for ((index, search) in plan.searches.drop(1).withIndex()) {
                if (readCount >= targetedReadLimit || !deadline.permits() || rounds >= targetedSearchLimit) break
                progress(ResearchStage.SEARCHING)
                recoveryAttempts++
                val laterQueries = plan.searches.size - index - 2
                val limit = if (reserveFocusedReads) (targetedReadLimit - readCount - 2 * laterQueries).coerceAtLeast(0) else targetedReadLimit
                readCandidates(discover(search, false).orEmpty(), limit = limit)
                if (enough() || blocked) break
            }
        }
        // A failed reformulation does not make the remaining first-pass leads useless.
        if (reserveFocusedReads && !enough() && readCount < targetedReadLimit && deadline.permits()) readCandidates(links)
        if (explicit.isEmpty() && biFallback && discoveryOverride == null && sources.isEmpty() &&
            (biIndex.matchesDirectory(query) || (discoveryFailed || discoveredCount == 0) && biIndex.supports(query)) && readCount < 8 &&
            rounds < maxSearchAttempts &&
            deadline.permits(1000) && discoveryAllowed() && providerFailure != ResearchFailure.NETWORK_UNAVAILABLE) {
            fallbackUsed = true
            recoveryAttempts++
            progress(ResearchStage.READING)
            val own = biIndex.session(transport).discover(query, false)
            discoveredCount += own.candidates.size
            rawDiscovered += own.candidates
            readCandidates(eligible(own.candidates))
        }
        var activeRankingPlan = plan
        val sequelFallback = predecessor?.takeIf { sources.isEmpty() && !blocked && providerFailure != ResearchFailure.NETWORK_UNAVAILABLE }
        if (sequelFallback != null && readCount < 8 && deadline.permits(1200)) {
            val fallbackQuestion = sequelFallback.second
            val fallbackPlan = ResearchPlanner.plan(fallbackQuestion, java.time.LocalDate.now(clock))
            val fallbackQuery = ResearchQuery(fallbackQuestion, java.time.LocalDate.now(clock))
            val fromExisting = eligible(rawDiscovered.toList(), fallbackQuery, fallbackQuestion)
            val fallbackCandidates = fromExisting.ifEmpty {
                if (rounds < maxSearchAttempts && discoveryAllowed()) discover(fallbackQuery.searchText, false, fallbackQuery, fallbackQuestion).orEmpty()
                else emptyList()
            }
            if (fallbackCandidates.isNotEmpty()) {
                recoveryAttempts++
                readCandidates(fallbackCandidates.take(3), fallbackPlan, fallbackQuery, fallbackQuestion)
                if (sources.isNotEmpty()) activeRankingPlan = fallbackPlan
            }
        }
        if (allowSnippetFallback && explicit.isEmpty() && sources.size < 2 && fallbackExcerpts.isNotEmpty()) {
            val extra = fallbackExcerpts.toList()
                .distinctBy { HtmlDiscovery.canonicalUrl(it.url) }
                .filter { HtmlDiscovery.canonicalUrl(it.url) !in seen && EvidenceRanking.acceptable(it, activeRankingPlan) }
                .sortedByDescending { EvidenceRanking.score(it, activeRankingPlan) }
                .take((3 - sources.size).coerceAtLeast(1))
            extra.forEach { if (seen.add(it.url)) sources += it }
        }
        progress(ResearchStage.COMPARING)
        val semantic = localRanking?.invoke(question, sources).orEmpty()
        val orderedSources = if (activeRankingPlan.event == null) sources.sortedByDescending { EvidenceRanking.score(it, activeRankingPlan) + semantic.getOrDefault(it.url, 0.0) } else sources
        val ranked = EvidenceRanking.select(orderedSources, activeRankingPlan, limit = if (confirmAcrossProviders) 5 else 4, localScores = semantic)
        val selected = if (activeRankingPlan.event != null && EventAnswer.candidates(activeRankingPlan.event, ranked, clock.instant()).isEmpty()) emptyList() else ranked
        val failure = when {
            selected.isNotEmpty() -> null
            plan.event != null && sources.isNotEmpty() -> ResearchFailure.EVENT_DATES_UNVERIFIED
            readCount == 0 && providerFailure != null && providerFailure != ResearchFailure.NO_SEARCH_RESULTS -> providerFailure
            readTimeouts.get() > 0 -> ResearchFailure.PUBLISHER_TIMEOUT
            readCount > 0 && publisherFailures.contains(ResearchFailure.EVENT_DATES_UNVERIFIED) -> ResearchFailure.EVENT_DATES_UNVERIFIED
            readCount > 0 && publisherFailures.contains(ResearchFailure.NETWORK_UNAVAILABLE) -> ResearchFailure.NETWORK_UNAVAILABLE
            readCount > 0 && (extraction["FETCH_2XX"] ?: 0) > 0 && publisherFailures.isNotEmpty() ->
                publisherFailures.firstOrNull { it != ResearchFailure.ROBOTS_UNAVAILABLE && it != ResearchFailure.ROBOTS_DISALLOWED } ?: publisherFailures.first()
            readCount > 0 && publisherFailures.isNotEmpty() -> publisherFailures.first()
            discoveredCount == 0 && explicit.isEmpty() -> ResearchFailure.NO_SEARCH_RESULTS
            else -> ResearchFailure.INSUFFICIENT_EVIDENCE
        }
        val usedProviders = discovery.used.toSet() + (reference?.provider?.let(::setOf) ?: emptySet())
        val metrics = ResearchMetrics(provider = if (explicit.isNotEmpty()) "Direct website" else if (fallbackUsed) "Exa + BI source index" else usedProviders.joinToString(" + ").ifBlank { ExaDiscovery.providerName },
            durationMs = System.nanoTime() / 1_000_000 - started, discoveredResults = discoveredCount,
            readPublishers = sources.size, attemptedPublishers = readCount + extraReads.get(), retries = retryCount, httpCategory = httpCategory,
            timeoutStage = if (readTimeouts.get() > 0) "PUBLISHER" else if (discoveryTimedOut) "PROVIDER" else "",
            extraction = extraction.toMap(), failure = failure,
            recoveryAttempts = recoveryAttempts, providers = usedProviders, publisherAccess = access.toMap())
        val fallbackLink = if (!discoveryAllowed()) null else
            ResearchLink.bestRead(question, selected, query) ?: if (explicit.isEmpty()) {
                ResearchLink.bestUnread(question, eligible(rawDiscovered.toList()), rejectedLeads, query)
            } else explicit.firstNotNullOfOrNull { url ->
                ResearchLink.create("", url, false)?.takeUnless { it.url in rejectedLeads }
            }
        ResearchOutcome(selected, failure, EvidenceRanking.conflicts(selected), if (selected.isEmpty() && possibleSpellings.size == 1)
            "Search found a possible spelling: **${possibleSpellings.single()}**${query.publicTopic?.language?.takeIf(String::isNotBlank)?.let { " ($it film)" }.orEmpty()}. Is that the film you mean?"
        else "", metrics, fallbackLink)
        }
    }

    private fun domain(url: String): String = url.toHttpUrl().topPrivateDomain() ?: url.toHttpUrl().host
}
