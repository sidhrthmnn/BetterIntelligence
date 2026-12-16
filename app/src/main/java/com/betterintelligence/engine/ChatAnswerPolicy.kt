package com.betterintelligence.engine

/** Chat-only instructions for local on-device and cloud frontier inference. */
object ChatAnswerPolicy {
    private fun requestedLanguage(question: String, language: String) = Regex(
        "(?i)^$language\\s*:|^$language\\s+please\\s*[.!?]*$|\\b(?:reply|answer|respond|use)(?: to me)? (?:in )?$language\\b|\\b(?:write|explain|translate)\\b.{0,160}\\b(?:in|into) $language(?: please)?\\s*[.!?]*$"
    ).containsMatchIn(question)

    fun finishLocal(question: String, text: String): String = finish(question, text)

    fun finish(question: String, text: String): String {
        if (!Regex("(?i)\\bJSON[- ]only|\\bJSON only\\b").containsMatchIn(question)) return text
        val candidate = Regex("(?is)^\\s*```(?:json)?\\s*([\\s\\S]*?)\\s*```\\s*$")
            .matchEntire(text)?.groupValues?.get(1) ?: text
        return runCatching {
            val parser = org.json.JSONTokener(candidate)
            val value = parser.nextValue()
            require((value is org.json.JSONObject || value is org.json.JSONArray) && parser.nextClean() == '\u0000')
            candidate.trim()
        }.getOrDefault(text)
    }

    fun system(
        question: String,
        cloud: Boolean = false,
        webSearch: Boolean = false,
        contextSize: Int = 4096,
        custom: String? = null
    ): String {
        val base = custom?.takeIf { it.isNotBlank() } ?: if (cloud) {
            "You are Better Intelligence, a helpful AI assistant."
        } else {
            "You are Better Intelligence, a helpful on-device assistant."
        }
        val rules = if (cloud && webSearch) {
            " Answer directly and accurately. Use native web search for current facts, live data, or recent events, and cite sources when grounded. Distinguish known facts from uncertainty."
        } else if (cloud) {
            " Answer directly in conversation context. Distinguish known facts from uncertainty and do not invent tool actions or unseen URLs. Work calculations carefully."
        } else {
            " Answer the request directly in its conversation context using on-device knowledge. Follow-ups keep the active task. Distinguish known facts from uncertainty; do not guess current events, live prices, or unseen URLs. Work calculations carefully."
        }
        val format = when {
            Regex("(?i)\\bjson(?:[- ]only)?\\b").containsMatchIn(question) ->
                " Return valid JSON only, without fences or commentary; preserve requested keys, values and types."
            Regex("(?i)\\b(?:markdown )?table\\b").containsMatchIn(question) ->
                " Use the requested Markdown table with a header and separator row."
            else ->
                " Lead with the answer. Use short paragraphs, bullets for several points and a small table for comparisons. Avoid repetition."
        }
        val language = when {
            requestedLanguage(question, "Manglish") ->
                " Use Malayalam in Latin letters (Manglish), preserving names and identifiers."
            Regex("[\\u0D00-\\u0D7F]").containsMatchIn(question) || requestedLanguage(question, "Malayalam") ->
                " Reply in Malayalam unless a different language was requested."
            else -> " Match the requested language, length and format."
        }
        val calculation = LocalCalculation.evaluate(question)?.let {
            " A bounded local decimal calculation of the explicit expression gives $it; use that value accurately."
        }.orEmpty()
        val populations = if (Regex("(?i)\\b(ancestry|genetics?|evolution|fittest|human variation)\\b").containsMatchIn(question)) {
            " Distinguish nationality from ancestry and variation within populations. Avoid unsupported biological generalisations about whole nationalities."
        } else ""
        return base + rules + format + (if (contextSize >= 1024) language else "") + calculation + populations
    }

    fun history(turns: List<ChatTurn>): List<ChatTurn> = turns.takeLast(8)
}
