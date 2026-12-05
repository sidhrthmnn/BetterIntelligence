package com.example.grounding

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull

/** Installation-supplied permitted providers, never arbitrary endpoints derived
 * from page text. No key, browser scraping or public proxy is bundled here. */
data class ConfiguredDiscovery(val name: String, val provider: DiscoveryProvider) {
    init { require(name.matches(Regex("[A-Za-z][A-Za-z0-9 _-]{0,39}"))) }
}

class DiscoveryChain(private val providers: List<ConfiguredDiscovery>, private val timeouts: ResearchTimeouts,
    private val circuits: MutableMap<String, DiscoveryCircuit> = mutableMapOf(),
    private val allowed: suspend () -> Boolean = { true }, private val corroborate: Boolean = false) : DiscoveryProvider {
    val used = linkedSetOf<String>()
    private val cache = mutableMapOf<Pair<String, String>, DiscoveryResult>()
    private var calls = 0
    override suspend fun discover(query: ResearchQuery, broad: Boolean): DiscoveryResult = discover(query, broad, false)

    suspend fun discover(query: ResearchQuery, broad: Boolean, alternativeFirst: Boolean): DiscoveryResult {
        val deadline = currentCoroutineContext()[ResearchDeadline] ?: ResearchDeadline(timeouts.overallMs)
        val found = mutableListOf<ResearchCandidate>()
        var diagnostic = DiscoveryResult(emptyList(), DiscoveryState.EMPTY)
        fun usefulness(state: DiscoveryState) = when (state) {
            DiscoveryState.FOUND, DiscoveryState.EMPTY -> 0
            DiscoveryState.UNAVAILABLE -> 1
            DiscoveryState.MALFORMED, DiscoveryState.TIMEOUT -> 2
            DiscoveryState.NETWORK_UNAVAILABLE -> 3
            DiscoveryState.BLOCKED, DiscoveryState.RATE_LIMITED -> 4
        }
        var attempts = 0
        val defaults = providers.distinctBy { it.name }.take(6)
        val options = if (alternativeFirst) defaults.sortedBy { it.name in used } else defaults
        var contributing = 0
        for ((index, configured) in options.withIndex()) {
            if (!allowed()) return DiscoveryResult(emptyList(), DiscoveryState.BLOCKED)
            if (!deadline.permits(500)) break
            val circuit = synchronized(circuits) { circuits.getOrPut(configured.name) { DiscoveryCircuit() } }
            val key = configured.name to ExaDiscovery.searchText(query, broad).lowercase(java.util.Locale.ROOT)
            if (key !in cache && calls >= 6) break
            val result = cache[key] ?: run {
                circuit.unavailable()?.let { return@run DiscoveryResult(emptyList(), it, attempts = 0) }
                calls++; used += configured.name
                // Leave a share of the same deadline for another configured
                // provider and publisher reads; a hung primary can't consume it.
                val budget = if (index < options.lastIndex) minOf(timeouts.discoveryMs, deadline.remainingMs() / 2)
                    else minOf(timeouts.discoveryMs + timeouts.retryMs + timeouts.backoffMs + 1000, deadline.remainingMs())
                val response = withTimeoutOrNull(budget.coerceAtLeast(1)) {
                    try { configured.provider.discover(query, broad) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { DiscoveryResult(emptyList(), DiscoveryState.UNAVAILABLE) }
                } ?: DiscoveryResult(emptyList(), DiscoveryState.TIMEOUT)
                circuit.record(response)
                response.also { cache[key] = it }
            }
            if (usefulness(result.state) >= usefulness(diagnostic.state)) diagnostic = result
            attempts += result.attempts
            val safe = result.candidates.filter { GroundingPolicy.publicHttpsUrl(it.url) }.map {
                it.copy(provider = it.provider.ifBlank { configured.name })
            }
            found += safe
            fun relevant(lead: ResearchCandidate) =
                query.candidateRelevant("${lead.title} ${lead.url}", lead.routingHint) &&
                    !ExactIdentity.urlConflicts(query.question, lead.url)
            // Retain useful partial results even if a provider reported a trailing failure.
            if (safe.any(::relevant)) contributing++
            val matches = found.filter(::relevant).distinctBy { HtmlDiscovery.canonicalUrl(it.url) }
            val publishers = matches.distinctBy { EvidenceRanking.publisher(it.url) }.size
            if (contributing >= (if (corroborate) 2 else 1) && matches.size >= 3 && publishers >= 2) break
            // One provider's DNS/network failure does not establish that another
            // configured host is unreachable. The shared deadline bounds both.
        }
        val perPublisher = mutableMapOf<String, Int>()
        val ordered = found.sortedWith(compareByDescending<ResearchCandidate> {
            query.candidateRelevant("${it.title} ${it.url}", it.routingHint) &&
                !ExactIdentity.urlConflicts(query.question, it.url)
        }.thenByDescending { query.score("${it.title} ${it.url} ${it.routingHint}") })
            .distinctBy { HtmlDiscovery.canonicalUrl(it.url) }
            .filter { perPublisher.merge(EvidenceRanking.publisher(it.url), 1, Int::plus)!! <= 4 }
            .take(14)
        return diagnostic.copy(candidates = ordered,
            state = if (ordered.isNotEmpty()) DiscoveryState.FOUND else diagnostic.state,
            attempts = attempts.coerceAtLeast(1))
    }
}
