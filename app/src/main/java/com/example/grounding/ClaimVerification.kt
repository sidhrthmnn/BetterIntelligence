package com.example.grounding

enum class AnswerSupport { CITED, PARTIAL, INSUFFICIENT }
data class ClaimCheck(val text: String, val sourceIds: Set<Int>, val supported: Boolean, val reason: String, val citationAssembled: Boolean = false)
data class CheckedAnswer(val text: String, val support: AnswerSupport, val claims: List<ClaimCheck>, val sourceExtract: Boolean = false, val sourceBrief: Boolean = false, val recoveryAttempted: Boolean = false, val recoveredClaims: Int = 0, val repairAttempted: Boolean = false, val generationFailed: Boolean = false)

/** Conservative, deterministic evidence checks, NOT general semantic entailment
 * or a guarantee that a publisher is correct. Each surviving claim must match
 * one cited passage (or corroborated cited sources); values cannot be pooled across unrelated subjects. */
object ClaimVerification {
    private val marker = Regex("\\[(\\d+(?:,\\s*\\d+)*)]")
    private val url = Regex("(?i)https?://[^\\s)>]+")
    private val negative = Regex("(?i)\\b(?:not|no|never|cannot|can't|doesn't|don't|unavailable|unsupported|without|neither|lacks|lacking|unable|rejects?|rejected|denies|excludes?|disallows?|forbids?|isn't|aren't|won't|didn't|wasn't|weren't)\\b")
    private val explicitCountry = Regex("\\b(US|USA|UK|EU|AU|CA|IN|JP|DE|FR|United States|United Kingdom|Britain)\\b")
    private val comparator = Regex("(?i)\\b(?:faster|slower|better|worse|higher|lower|more|less)\\s+(?:\\w+\\s+){0,2}than\\b")
    private val ignored = ResearchQuery.words(
        "a an the is are was were be been being it its this that these those they their for of on in with and or to from by as at can could does do has have use uses used require requires required support supports supported source sources according also only about both however therefore information available unavailable not no cannot which who what when where how than " +
            "additionally overall generally typically mainly notably key major feature features include includes including included offer offers offered provide provides provided allow allows allowed enable enables enabled make makes made help helps helped bring brings brought means known called such well very much many several various different new based report reports reported state states stated note notes noted highlight highlights highlighted mention mentions mentioned describe describes described focus focuses focused accordingly furthermore moreover specifically particularly essentially"
    )
    private val genericStarterWords = ResearchQuery.words(
        "a an the by in on at to of for as from with into onto per via and or but nor yet so " +
            "it its this that these those they them their he she his her we our you your " +
            "if when while although though however therefore thus hence moreover furthermore additionally " +
            "overall generally typically usually normally often sometimes always never"
    )
    private val uncertainty = Regex("(?i)^(?:I (?:cannot|can't|couldn't)|(?:The )?(?:sources?|evidence) (?:do not|does not|don't|doesn't)|There (?:is|are) (?:not enough|insufficient))")
    private fun terms(text: String): Set<String> = ResearchQuery.words(marker.replace(text, "")) - ignored
    private fun prose(text: String) = text.replace(Regex("(?m)^\\s*(?:[-*]|\\d{1,2}[.)])\\s+"), "").trim()

    private fun lexicalStem(token: String): String = when {
        token.length >= 8 && token.endsWith("ations") -> token.dropLast(6)
        token.length >= 7 && token.endsWith("ation") -> token.dropLast(5)
        token.length >= 7 && token.endsWith("ments") -> token.dropLast(5)
        token.length >= 6 && token.endsWith("ment") -> token.dropLast(4)
        token.length >= 7 && token.endsWith("ness") -> token.dropLast(4)
        token.length >= 6 && token.endsWith("ably") -> token.dropLast(4)
        token.length >= 6 && token.endsWith("able") -> token.dropLast(4)
        token.length >= 6 && token.endsWith("izes") -> token.dropLast(3)
        token.length >= 5 && token.endsWith("ize") -> token.dropLast(2)
        token.length >= 5 && token.endsWith("ise") -> token.dropLast(2)
        token.length >= 6 && token.endsWith("ly") -> token.dropLast(2)
        else -> token
    }

    private fun lexicalTokens(text: String): Set<String> =
        ClaimLanguage.words(terms(text).joinToString(" ")).map(::lexicalStem).toSet()

    private fun localePresent(token: String, scopedWords: Set<String>): Boolean = when (token.lowercase()) {
        "us", "usa", "united states" -> "us" in scopedWords || "usa" in scopedWords || ("united" in scopedWords && "states" in scopedWords)
        "uk", "united kingdom", "britain" -> "uk" in scopedWords || "britain" in scopedWords || ("united" in scopedWords && "kingdom" in scopedWords)
        else -> token.lowercase() in scopedWords
    }

    fun sentences(text: String, limit: Int = 40): List<String> {
        val normalized = text.replace(Regex("(?m)^\\s*\\d{1,2}[.)]\\s+"), "")
            .replace(Regex("([.!?])\\s+(\\[\\d+(?:,\\s*\\d+)*])"), "$2$1")
        val boundaries = Regex("\\n+|(?<=])(?:\\s*;\\s*|,?\\s+(?:and|but|whereas|while)\\s+)|(?<=[.!?])\\s+(?=[\\p{L}\\p{N}*\\[])")
            .findAll(normalized).filterNot { boundary ->
                '\n' !in boundary.value && Regex("\\b(?:Mr|Mrs|Ms|Dr|Prof|Sr|Jr|St|[A-Z])\\.$")
                    .containsMatchIn(normalized.substring(0, boundary.range.first).takeLast(12))
            }
        val result = mutableListOf<String>(); var start = 0
        for (boundary in boundaries) { result += normalized.substring(start, boundary.range.first); start = boundary.range.last + 1 }
        result += normalized.substring(start)
        return result.map(String::trim).filter(String::isNotBlank).take(limit.coerceIn(1, 1024))
    }

    fun check(text: String, sources: List<EvidenceSource>, question: String = ""): CheckedAnswer {
        val byId = sources.associateBy { it.id }
        val entities = ResearchPlanner.entities(question)
        val plan = ResearchPlanner.plan(question)
        val contextOnly = sources.filter { EvidenceRanking.contextOnly(it, plan) }.map { it.id }.toSet()
        val comparison = ResearchIntent.COMPARISON in plan.intents && entities.size >= 2
        var sectionSubject: String? = null
        var establishedSubject = false
        val claims = sentences(CitationSupport.normalize(text).replace("\u0000", "")).map { line ->
            var ids = marker.findAll(line).flatMap { it.groupValues[1].split(',').asSequence().map(String::trim).mapNotNull(String::toIntOrNull) }.toSet()
            val plain = prose(marker.replace(line, ""))
            val isHeading = line.startsWith('#') || plain.endsWith(':') || Regex("^\\*\\*[^*\\n]{1,120}:\\*\\*$").matches(plain)
            if (isHeading) {
                val headingWords = ResearchQuery.words(plain)
                // Inherit only an exact requested subject, never a model's
                // extra qualifier, assertion or ambiguous multi-product label.
                sectionSubject = if (comparison) entities.singleOrNull { ResearchQuery.words(it) == headingWords } else null
            }
            val missingSubject = comparison && entities.none { entity -> ResearchQuery.words(entity).all { it in ResearchQuery.words(plain) } }
            val inherited = !isHeading && sectionSubject != null && (missingSubject || sectionSubject in setOf("CPU", "GPU", "NPU"))
            val body = if (inherited) "$sectionSubject — $plain" else plain
            val questionSubjects = ResearchPlanner.subjects(question)
            val bodyHasQuestionSubjects = questionSubjects.all { ClaimLanguage.words(body).containsAll(ClaimLanguage.words(it)) }
            val missingCitation = ids.isEmpty()
            // Missing syntax is recoverable only after the full claim passes
            // the very same per-source checks as an explicitly cited claim.
            if (missingCitation && !isHeading && !uncertainty.containsMatchIn(body) && EvidenceRanking.conflicts(sources).isEmpty() &&
                (bodyHasQuestionSubjects || (!comparison && establishedSubject && questionSubjects.size == 1))) {
                val recoverClaim = if (bodyHasQuestionSubjects || questionSubjects.isEmpty()) body else "${questionSubjects.first()} — $body"
                sources.firstOrNull { source ->
                    val found = ResearchQuery.words(source.title + " " + source.excerpt) + EvidenceRanking.localeWords(source.url)
                    (comparison || questionSubjects.all { entity -> ResearchQuery.words(entity).all { it in found } }) &&
                        failure(recoverClaim, source, entities, ResearchQuery.isCurrentIncumbentQuery(question), source.id in contextOnly) == null
                }?.let { ids = setOf(it.id) }
            }
            val renderedBase = if (inherited) "$sectionSubject — ${prose(line)}" else line
            var rendered = if (missingCitation && ids.isNotEmpty()) "$renderedBase [${ids.single()}]" else renderedBase
            val failures = mutableListOf<String>()
            val supportingIds = mutableSetOf<Int>()
            val reason = when {
                body.none { it.isLetterOrDigit() } -> "Empty claim"
                isHeading -> "Heading"
                uncertainty.containsMatchIn(body) -> "Explicit uncertainty"
                ids.isEmpty() -> "Missing citation"
                ids.any { it !in byId } -> "Unknown citation"
                ResearchQuery.isCurrentIncumbentQuery(question) && Regex("(?i)\\b(?:former|previous|deceased|died|passed away|was\\s+(?:the\\s+)?(?:\\d+(?:st|nd|rd|th)\\s+)?(?:chief minister|prime minister|president|governor|mayor|ceo))\\b").containsMatchIn(body) -> "Historical role does not answer the current office-holder question"
                comparison && missingSubject && !inherited -> "Comparison subject missing"
                Regex("(?i)\\b(?:the following|as follows|listed below|two parts)\\b").containsMatchIn(body) && !body.substringAfter(':', "").any { it.isLetterOrDigit() } -> "Incomplete referential claim"
                Regex("(?i)\\bI (?:have |just )?(?:accessed|opened|downloaded|sent|installed|contacted|browsed)\\b").containsMatchIn(body) -> "Unperformed tool action"
                url.findAll(line).any { match -> sources.none { it.id in ids && it.url == match.value.trimEnd('.', ',') } } -> "Unprovided URL"
                else -> {
                    val citedSources = ids.mapNotNull(byId::get)
                    citedSources.forEach { source ->
                        val found = ResearchQuery.words(source.title + " " + source.excerpt) + EvidenceRanking.localeWords(source.url)
                        val requestedSubject = comparison || questionSubjects.all { entity -> ResearchQuery.words(entity).all { it in found } }
                        val mismatch = failure(body, source, entities, ResearchQuery.isCurrentIncumbentQuery(question), source.id in contextOnly)
                        if (!requestedSubject) failures += "Entity mismatch" else if (mismatch != null) failures += mismatch
                        if (requestedSubject && mismatch == null) supportingIds += source.id
                    }
                    // Allow legitimate multi-source synthesis sentences when individual sources fail only
                    // because the sentence combines verified details across >= 2 cited sources.
                    if (supportingIds.isEmpty() && citedSources.size >= 2 &&
                        failures.all { it in setOf("Lexical mismatch", "Entity mismatch") }) {
                        val clauses = body.split(Regex(",?\\s+(?:and|but|whereas|while)\\s+|;\\s*"))
                            .map(String::trim)
                            .filter(String::isNotBlank)
                        if (clauses.size >= 2) {
                            val clauseMatches = clauses.map { clause ->
                                citedSources.filter { src ->
                                    failure(clause, src, entities, ResearchQuery.isCurrentIncumbentQuery(question), src.id in contextOnly) == null
                                }.map { it.id }.toSet()
                            }
                            val matchedIds = clauseMatches.flatten().toSet()
                            val combinedWords = ResearchQuery.words(citedSources.joinToString(" ") { "${it.title} ${it.excerpt}" }) +
                                citedSources.flatMap { EvidenceRanking.localeWords(it.url) }
                            val subjectOk = comparison || questionSubjects.all { entity ->
                                ResearchQuery.words(entity).all { it in combinedWords }
                            }
                            if (subjectOk && clauseMatches.all { it.isNotEmpty() } && matchedIds.size >= 2) {
                                supportingIds += matchedIds
                            }
                        }
                    }
                    if (supportingIds.isEmpty()) failures.firstOrNull() ?: "Lexical mismatch" else "Passage checks passed"
                }
            }
            if (reason == "Passage checks passed") {
                if (bodyHasQuestionSubjects) establishedSubject = true
                ids = supportingIds.toSet()
                var inserted = false
                rendered = marker.replace(rendered) {
                    if (inserted) "" else { inserted = true; ids.sorted().joinToString(", ", "[", "]") }
                }
                if (!inserted) rendered += ids.sorted().joinToString(", ", " [", "]")
            }
            ClaimCheck(rendered, ids, reason in setOf("Passage checks passed", "Explicit uncertainty", "Heading"), reason, missingCitation && ids.isNotEmpty())
        }
        val factual = claims.filter { it.reason !in setOf("Heading", "Explicit uncertainty") }
        val accepted = factual.filter { it.supported }
        if (accepted.isEmpty()) return CheckedAnswer(GroundingPolicy.unavailableAnswer, AnswerSupport.INSUFFICIENT, claims)
        val rejectedClaims = claims.filter { !it.supported && it.reason != "Empty claim" }
        val rejected = claims.any { !it.supported }
        // Keep self-contained supported sentences; a pronoun-only survivor could
        // refer to the removed claim and reverse its meaning. Omit it as well.
        val kept = claims.filter { it.supported && it.reason != "Heading" &&
            (!rejected || !Regex("(?i)^(?:it|they|this|that|therefore|thus|however)\\b").containsMatchIn(prose(it.text))) }
        if (kept.none { it.reason == "Passage checks passed" })
            return CheckedAnswer(GroundingPolicy.unavailableAnswer, AnswerSupport.INSUFFICIENT, claims)
        val answer = kept.joinToString("\n\n") { it.text }
        val warnOmission = rejected && (
            rejectedClaims.size * 2 >= factual.size ||
                rejectedClaims.any { it.reason !in setOf("Missing citation", "Lexical mismatch") }
            )
        return CheckedAnswer(if (warnOmission) "$answer\n\nSome details were omitted because the supplied evidence did not support them." else answer,
            if (rejected) AnswerSupport.PARTIAL else AnswerSupport.CITED, claims)
    }

    private fun failure(claim: String, source: EvidenceSource, entities: List<String>, currentOffice: Boolean, contextOnly: Boolean): String? {
        if (!CitationSupport.supportsNumbers("$claim [${source.id}]", listOf(source))) return "Numerical mismatch"
        val claimWords = ResearchQuery.words(claim)
        val candidates = entities.ifEmpty { ClaimLanguage.entities(claim) }
        val subjects = candidates.filter { entity -> ResearchQuery.words(entity).all { it in claimWords } }.sortedBy { claim.indexOf(it, ignoreCase = true) }
        val units = quantities(claim)
        val passages = source.excerpt.split(Regex("\\n\\s*\\n")).flatMap { block ->
            val lines = block.lines()
            val exampleContext = financeExample(block)
            val heading = lines.firstOrNull()?.takeIf { lines.size > 1 && it.length < 150 && !it.endsWith('.') &&
                entities.count { entity -> ResearchQuery.words(entity).all { word -> word in ResearchQuery.words(it) } } <= 1 }
            val sentencePassages = sentences(if (heading != null) lines.drop(1).joinToString(if (entities.count { entity -> ResearchQuery.words(block).containsAll(ResearchQuery.words(entity)) } > 1) "\n" else " ") else block).flatMap { sentence ->
                val subject = Regex("^([\\p{L}][\\p{L}\\p{N} ._-]{0,45}?)\\s+(?i:does|is|has|supports?|requires?)\\b").find(sentence)?.groupValues?.get(1).orEmpty()
                sentence.split(Regex("(?i)\\s+(?:but|whereas|although)\\s+|;\\s*")).mapIndexed { index, clause ->
                    (heading?.plus("\n") ?: "") + (if (exampleContext) "Representative example\n" else "") +
                        (if (index > 0 && subject.isNotEmpty()) "$subject " else "") + clause
                }
            }
            val dottedNormalizedBlock = Regex("\\b([A-Z][\\p{L}\\p{N}]+)\\.([A-Z][\\p{L}\\p{N}]+)\\b")
                .replace(block, "$1 $2")
            val subjectBacked = ResearchPlanner.subjects(dottedNormalizedBlock) +
                sentences(block).mapNotNull { sentence ->
                    Regex("^\\s*(CPU|GPU|NPU)\\b").find(sentence)?.groupValues?.get(1)
                        ?: Regex("(?i)\\bBackend:\\s*(CPU|GPU|NPU)\\b").find(sentence)?.groupValues?.get(1)
                }
            val rawBlockEntities = subjectBacked
                .map { ResearchQuery.words(it) - genericStarterWords }
                .filter { it.isNotEmpty() }
                .distinct()
            val blockAllEntities = rawBlockEntities.filter { words ->
                rawBlockEntities.none { other -> other.size > words.size && other.containsAll(words) }
            }
            val bodyBlock = if (heading != null) lines.drop(1).joinToString(" ") else block
            val blockSentences = sentences(bodyBlock)
            val uniformPolarity = sentencePassages.map { negative.containsMatchIn(it) }.distinct().size == 1
            val hasContrast = Regex("(?i)\\b(?:but|whereas|although|however|except)\\b").containsMatchIn(bodyBlock)
            if (blockAllEntities.size <= 1 && blockSentences.size >= 2 && uniformPolarity && !hasContrast && block.length <= 900 && !exampleContext) {
                sentencePassages + ((heading?.plus("\n") ?: "") + bodyBlock)
            } else {
                sentencePassages
            }
        }.filter { passage ->
            val scoped = ResearchQuery.words(passage + " " + source.title) + EvidenceRanking.localeWords(source.url)
            subjects.all { entity -> ResearchQuery.words(entity).all { it in scoped } }
        }
        val requested = lexicalTokens(claim)
        val failures = passages.map { passage ->
            val evidence = lexicalTokens(passage) + EvidenceRanking.localeWords(source.url)
            val lexical = requested.isEmpty() || requested.count { it in evidence }.toDouble() / requested.size >= .45
            val scopedWords = ResearchQuery.words(passage) + EvidenceRanking.localeWords(source.url)
            val named = ClaimLanguage.entities(claim).all { entity -> ResearchQuery.words(entity).all { it in scopedWords } }
            val namesPresent = subjects.all { entity ->
                // A multi-product page title must not bind a number from another
                // product's row. Require subjects in the actual passage.
                ResearchQuery.words(entity).all { it in scopedWords }
            }
            val localeMatches = explicitCountry.findAll(claim).all { localePresent(it.value, scopedWords) }
            val polarity = negative.containsMatchIn(claim) == negative.containsMatchIn(passage)
            val quantitiesMatch = quantities(passage).containsAll(units)
            val numbersMatch = CitationSupport.supportsNumbers("$claim [${source.id}]", listOf(source.copy(title = "", excerpt = passage)))
            val qualified = Regex("(?i)\\b(?:only (?:when|with|on|for|if)|provided that|except|unless|on the tested device)\\b").containsMatchIn(passage)
            val qualifications = !qualified || ClaimLanguage.conditionsPresent(claim, passage)
            val illustrative = exampleContextInPassage(passage, source.excerpt)
            val amountPattern = Regex("(?i)purchase amount\\s*[:|]?\\s*([£$€₹]\\s*\\d[\\d,.]*)")
            val exampleAmount = amountPattern.find(passage)?.groupValues?.get(1) ?: amountPattern.findAll(source.excerpt)
                .map { it.groupValues[1] }.distinct().toList().singleOrNull()
            val exampleMatches = !illustrative || Regex("(?i)\\b(?:example|illustrative|representative)\\b").containsMatchIn(claim) &&
                exampleAmount != null && CitationSupport.supportsNumbers("$exampleAmount [${source.id}]", listOf(source.copy(title = "", excerpt = claim)))
            val universal = !Regex("(?i)\\b(?:always|every|all devices|any device|guaranteed)\\b").containsMatchIn(claim) ||
                Regex("(?i)\\b(?:always|every|all devices|any device|guaranteed)\\b").containsMatchIn(passage)
            val incumbent = !currentOffice || !Regex("(?i)\\b(?:former|deceased|died|passed away|was the)\\b").containsMatchIn(passage)
            val execution = Regex("(?i)\\b(?:on|using|with)\\s+(CPU|GPU)\\b|\\b(CPU|GPU)\\s+(?:backend|inference|prefill|decode|mode)\\b|\\b(CPU|GPU)\\s*—").find(claim)
                ?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }
            val statedBackend = Regex("(?i)\\bBackend:\\s*(CPU|GPU)\\b").find(passage)?.groupValues?.get(1)
            val backendMatches = execution == null || statedBackend == null || execution.equals(statedBackend, ignoreCase = true)
            val recency = !contextOnly || !Regex("(?i)\\b(?:recent(?:ly)?|latest|newly|current|today|this (?:week|month))\\b").containsMatchIn(claim)
            val datedAction = if (!Regex("\\d{4}|\\b(?:January|February|March|April|May|June|July|August|September|October|November|December)\\b", RegexOption.IGNORE_CASE).containsMatchIn(claim)) true else
                listOf("publish|publication", "updat|modif", "releas|launch", "announc", "sign", "became|appoint|sworn").all { group ->
                    val predicate = Regex("(?i)\\b(?:$group)\\w*")
                    !predicate.containsMatchIn(claim) || predicate.containsMatchIn(passage)
                }
            val comparison = comparator.find(claim)?.let { relation ->
                val normalized = relation.value.lowercase()
                val sameRelation = passage.lowercase().contains(normalized)
                val order = subjects.size < 2 || subjects.map { passage.indexOf(it, ignoreCase = true) }.let { it == it.sorted() }
                (sameRelation && order) || ClaimLanguage.relationshipMatches(claim, passage) && Regex("(?i)\\b(?:faster|slower) than\\b").containsMatchIn(claim)
            } ?: true
            val reason = when {
                !named || !namesPresent || !localeMatches -> "Entity mismatch"
                !polarity -> "Polarity mismatch"
                !quantitiesMatch || !numbersMatch -> "Numerical mismatch"
                !qualifications || !ClaimLanguage.periodsPresent(claim, passage) -> "Qualification mismatch"
                !comparison || !ClaimLanguage.relationshipMatches(claim, passage) || !ClaimLanguage.actorMatches(claim, passage) -> "Relationship mismatch"
                !incumbent || !recency || !datedAction -> "Historical or recency mismatch"
                !backendMatches -> "Backend mismatch"
                !exampleMatches || !universal -> "Unsupported qualification"
                !ClaimLanguage.predicatesMatch(claim, passage) -> "Relationship mismatch"
                !lexical -> "Lexical mismatch"
                else -> null
            }
            (requested.count { it in evidence }) to reason
        }
        if (failures.any { it.second == null }) return null
        return failures.maxByOrNull { it.first }?.second ?: "Entity mismatch"
    }
    internal fun financeExample(text: String) = Regex("(?i)representative example|illustrative examples?|example purchase").containsMatchIn(text) &&
        Regex("(?i)purchase amount|\\b(?:APR|interest|monthly payment|finance|financing|loan|repayment)\\b").containsMatchIn(text)
    private fun exampleContextInPassage(passage: String, source: String) = financeExample(passage) ||
        passage.contains("Representative example\n") && financeExample(source)
    private fun quantities(text: String): Set<String> = Regex("(?i)(-?\\d+(?:\\.\\d+)?)\\s*(GB|GiB|MB|MiB|KB|ms|milliseconds?|seconds?|tk/s|tokens/(?:s|second)|gigabytes?|megabytes?|gibibytes?|mebibytes?|million|billion|trillion|thousand|users?|%|°\\s*[CF])(?!\\p{L})")
        .findAll(text).map { match ->
            val value = runCatching { java.math.BigDecimal(match.groupValues[1]).stripTrailingZeros().toPlainString() }.getOrDefault(match.groupValues[1])
            val unit = match.groupValues[2].lowercase().replace("milliseconds", "ms").replace("millisecond", "ms").replace("tk/s", "tokens/s").replace(" ", "")
                .replace(Regex("gigabytes?"), "gb").replace(Regex("megabytes?"), "mb").replace(Regex("gibibytes?"), "gib").replace(Regex("mebibytes?"), "mib").replace(Regex("seconds?"), "s")
            "$value:$unit"
        }.toSet()
}
