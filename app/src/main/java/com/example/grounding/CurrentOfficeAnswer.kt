package com.example.grounding

import java.time.LocalDate
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Requires a present-tense office-holder label scoped to the requested office and jurisdiction. */
internal object CurrentOfficeAnswer {
    private val questionPattern = Regex("""(?i)^\s*who(?: is|['’]s) (?:the )?current ([\p{L}][\p{L} .'-]{2,85})[?!. ]*$""")
    private val office = Regex("""(?i)\b(?:prime minister|chief minister|president|mayor|governor)\b""")
    private val differentRole = Regex("""(?i)\b(?:former|previous|acting|interim|deputy|vice|assistant|shadow|elect)\b""")
    private val name = Regex("""[\p{Lu}][\p{L}.'’-]*(?:\s+[\p{Lu}][\p{L}.'’-]*){1,5}""")
    private val separator = Regex("""(?i)\s+(?:since|who|became|took|serves?|was)\b|[,|;]|\s+[–—]\s+""")
    private val sinceDate = Regex("""(?i)\bsince\s+(\d{1,2} [\p{L}]{3,9} \d{4})\b""")
    private val blocks = Regex("\\n\\s*\\n")
    private data class Holder(val name: String, val source: EvidenceSource)

    fun resolve(question: String, sources: List<EvidenceSource>, today: LocalDate = LocalDate.now()): CheckedAnswer? {
        val asked = questionPattern.matchEntire(question)?.groupValues?.get(1)?.trim() ?: return null
        val role = office.find(asked)?.value ?: return null
        if (office.findAll(asked).count() != 1 || differentRole.containsMatchIn(asked)) return null
        val place = ResearchQuery.words(asked) - ResearchQuery.words(role)
        if (place.isEmpty()) return null
        val rolePattern = Regex("(?i)\\b${Regex.escape(role)}\\b")
        val marker = Regex("""(?i)\b(?:current role holder|incumbent|the current ${Regex.escape(role)} is)\b[: ]*""")
        val holders = sources.filter { it.kind == "WEB_PAGE" }.flatMap { source ->
            source.excerpt.split(blocks).mapNotNull { block ->
                val heading = block.substringBefore('\n')
                if (differentRole.containsMatchIn(heading) || !rolePattern.containsMatchIn(heading) ||
                    !ResearchQuery.words("$heading ${source.title} ${source.url.toHttpUrl().host}").containsAll(place)) return@mapNotNull null
                block.substringAfter('\n', "").split(Regex("[|\\n]")).firstNotNullOfOrNull { line ->
                    val match = marker.find(line) ?: return@firstNotNullOfOrNull null
                    val after = line.substring(match.range.last + 1)
                    val started = sinceDate.find(after)?.groupValues?.get(1)?.let(ResearchQuery::date)
                    if (started != null && started > today) return@firstNotNullOfOrNull null
                    val person = after.split(separator, limit = 2).first().trim()
                        .replace(Regex("(?i)^(?:the )?(?:rt\\.? hon\\.?|right honourable|honourable)\\s+"), "")
                        .replace(Regex("(?i)\\s+(?:MP|MLA)$"), "").trimEnd('.')
                    person.takeIf(name::matches)?.let { Holder(it, source) }
                }
            }
        }.sortedByDescending {
            val host = it.source.url.toHttpUrl().host
            host.endsWith(".gov") || host.endsWith(".gov.uk") || host == "gov.uk"
        }.distinctBy { it.name.lowercase() }
        val incumbent = holders.firstOrNull() ?: return null
        val alternative = holders.getOrNull(1)
        if (alternative != null) return CheckedAnswer(
            "Sources name different holders for this office. One lists ${incumbent.name} [${incumbent.source.id}]. Another lists ${alternative.name} [${alternative.source.id}].",
            AnswerSupport.PARTIAL, emptyList(), sourceExtract = true, recoveryAttempted = true)
        return CheckedAnswer("**${incumbent.name}** is the current $asked. [${incumbent.source.id}]", AnswerSupport.CITED,
            emptyList(), sourceExtract = true, recoveryAttempted = true, recoveredClaims = 1)
    }
}
