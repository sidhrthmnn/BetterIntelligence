package com.example.grounding

import java.util.Locale
import kotlin.math.abs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Reads a bounded current-weather card from the visible text of a fetched publisher page. */
internal object CurrentWeatherAnswer {
    private val currentHeading = Regex("(?i)\\b(?:current weather|current conditions?|current temperature|weather right now)\\b")
    private val observation = Regex("""(?i)^(?:\d{1,2}:\d{2}\s*(?:am|pm)?\s+)?(?:(?:the )?(?:current |observed )?temperature(?: is)?[: ]+)?(-?\d{1,3}(?:[.,]\d{1,2})?)\s*(?:°\s*([CF])\b|degrees?\s+(Celsius|Fahrenheit)\b)(.*)$""")
    private val otherPeriod = Regex("""(?i)\b(?:hourly|forecast|tomorrow|history|historical|photos?|average|yesterday|weather watchers)\b""")
    private val nonCurrentSection = Regex("""(?i)\b(?:hourly|tomorrow|history|historical|photos?|average|yesterday|weather watchers)\b""")
    private val otherRequest = Regex("""(?i)\b(?:tomorrow|yesterday|tonight|week(?:end)?|month|forecast|history|compare|why|how|humidity|wind|precipitation|rain|air quality|pressure|UV|sunrise|sunset|feels like|Celsius|Fahrenheit)\b""")
    private val staleReading = Regex("""(?i)\b(?:updated|observed|reported)\s+(?:yesterday|\d+\s+(?:days?|weeks?|months?)\s+ago)\b""")
    private val conditions = Regex("""(?i)^\s*(light rain|heavy rain|partly cloudy|mostly cloudy|scattered clouds|freezing rain|thunderstorms?|showers?|overcast|clear|sunny|cloudy|snow|drizzle|mist|fog)\b""")
    private val feels = Regex("""(?i)\bfeels(?:\s+like)?\s*:?\s*(-?\d{1,3}(?:[.,]\d{1,2})?)(?:\s*°\s*([CF])?\b|\s*°)?(?=\s|$|;)""")
    private val range = Regex("""(?i)\b(?:H|high)\s*:?\s*(-?\d{1,3}(?:[.,]\d{1,2})?)\s*°\s*([CF])?\s+(?:L|low)\s*:?\s*(-?\d{1,3}(?:[.,]\d{1,2})?)\s*°\s*([CF])?(?=\s|$|[.;])""")
    private const val maxAgeMs = 20 * 60_000L
    private val blocks = Regex("\\n\\s*\\n")
    private val temperatureQuestion = Regex("(?i)\\btemperature\\b")
    private val countryWords = setOf("united", "kingdom", "states")
    private val unitedKingdom = Regex("""(?i)\b(?:U\.?K\.?|Great Britain)\b""")
    private val unitedStates = Regex("""(?i)\bU\.?S\.?A?\.?\b""")
    private val placeWord = Regex("""[\p{L}\p{M}]+""")
    private val weatherWords = setOf("weather", "current", "conditions", "temperature", "right", "now")

    private data class Reading(val value: String, val unit: String, val condition: String?,
        val feelsLike: String?, val high: String?, val low: String?) {
        fun celsius(): Double = value.replace(',', '.').toDouble().let { if (unit == "F") (it - 32) * 5 / 9 else it }
    }

    fun handles(question: String): Boolean = ConversationalResearch.isWeather(question) &&
        !otherRequest.containsMatchIn(question.substringBefore('\n')) && ConversationalResearch.weatherCity(question) != null

    private fun placeWords(text: String): Set<String> = placeWord.findAll(
        unitedStates.replace(unitedKingdom.replace(text, "United Kingdom"), "United States").lowercase(Locale.ROOT))
        .map { it.value }.filterNot { it in weatherWords }.toSet()

    private fun parts(block: String): Pair<String, String>? {
        val lines = block.trim().lines()
        val heading = lines.firstOrNull() ?: return null
        val section = heading.substringAfterLast('›')
        if (lines.size < 2 || heading.length > 180 || !currentHeading.containsMatchIn(section) ||
            otherPeriod.containsMatchIn(section) || nonCurrentSection.containsMatchIn(heading)) return null
        return heading to lines[1].trim()
    }

    private fun reading(body: String): Reading? {
        val match = observation.matchEntire(body) ?: return null
        val value = match.groupValues[1]
        val unit = match.groupValues[2].ifBlank { match.groupValues[3].take(1) }.uppercase(Locale.ROOT)
        val rest = match.groupValues[4]
        val number = value.replace(',', '.').toDoubleOrNull() ?: return null
        if (number !in (if (unit == "C") -90.0..65.0 else -130.0..150.0) || (otherPeriod.containsMatchIn(rest) || staleReading.containsMatchIn(rest))) return null
        val feeling = feels.find(rest)?.takeIf { it.groupValues[2].ifBlank { unit }.equals(unit, true) }
        val extremes = range.find(rest)?.takeIf {
            it.groupValues[2].ifBlank { unit }.equals(unit, true) && it.groupValues[4].ifBlank { unit }.equals(unit, true) &&
                it.groupValues[1].replace(',', '.').toDouble() >= it.groupValues[3].replace(',', '.').toDouble()
        }
        return Reading(value, unit, conditions.find(rest)?.groupValues?.get(1)?.lowercase(Locale.ROOT),
            feeling?.groupValues?.get(1), extremes?.groupValues?.get(1), extremes?.groupValues?.get(3))
    }

    private fun matchBlock(block: String, title: String, requested: Set<String>, country: Set<String> = emptySet()): Reading? {
        val (heading, body) = parts(block) ?: return null
        val city = requested - countryWords - country
        // The card identifies the city. The publisher's title may qualify its country.
        if (city.isEmpty() || !placeWords(heading).containsAll(city) ||
            !placeWords("$heading $title").containsAll(requested)) return null
        return reading(body)
    }

    private fun matchSource(source: EvidenceSource, question: String, requested: Set<String>, now: Long): Reading? {
        if (source.kind != "WEB_PAGE" || now - source.retrievedAt !in 0..maxAgeMs ||
            !WeatherPageEvidence.requestedDay(source.title, question) || staleReading.containsMatchIn(source.excerpt)) return null
        val path = source.url.toHttpUrlOrNull()?.takeIf { it.host in setOf("www.theweathernetwork.com", "theweathernetwork.com") }
            ?.pathSegments
        val countryCode = path?.getOrNull(2)?.takeIf { path.getOrNull(1) == "city" && it.length == 2 }
        val country = countryCode?.uppercase(Locale.ROOT)?.takeIf { it in Locale.getISOCountries() }
            ?.let { Locale.Builder().setRegion(it).build().getDisplayCountry(Locale.ENGLISH) }.orEmpty()
        val qualifiedTitle = "${source.title} $country"
        val countryTokens = placeWords(country)
        // The publisher's country path does not identify a city.
        return source.excerpt.split(blocks).firstNotNullOfOrNull { matchBlock(it, qualifiedTitle, requested, countryTokens) }
    }

    fun passageScore(block: String, question: String): Int {
        if (!handles(question)) return 0
        val place = ConversationalResearch.weatherCity(question) ?: return 0
        return if (matchBlock(block, "", placeWords(place)) != null) 135 else 0
    }

    fun hasReading(source: EvidenceSource, question: String, now: Long = System.currentTimeMillis()): Boolean {
        if (!handles(question)) return false
        val place = ConversationalResearch.weatherCity(question) ?: return false
        return matchSource(source, question, placeWords(place), now) != null
    }

    fun resolve(question: String, sources: List<EvidenceSource>, now: Long = System.currentTimeMillis()): CheckedAnswer? {
        if (!handles(question)) return null
        val place = ConversationalResearch.weatherCity(question) ?: return null
        val requested = placeWords(place)
        val matched = sources.mapNotNull { source -> matchSource(source, question, requested, now)?.let { source to it } }
        val (source, value) = matched.firstOrNull() ?: return null
        val disagreement = matched.drop(1).firstOrNull { abs(it.second.celsius() - value.celsius()) > 4 }
        val placeLabel = place.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.titlecase(Locale.ROOT) } }
        val temperature = "${value.value} °${value.unit}"
        if (disagreement != null) {
            val (otherSource, other) = disagreement
            return CheckedAnswer("Sources report different temperatures for $placeLabel. One lists $temperature [${source.id}]. Another lists ${other.value} °${other.unit} [${otherSource.id}].",
                AnswerSupport.PARTIAL, emptyList(), sourceExtract = true, recoveryAttempted = true)
        }
        val headline = "$placeLabel is reported at $temperature${value.condition?.let { " ($it)" }.orEmpty()}. [${source.id}]"
        val details = if (temperatureQuestion.containsMatchIn(question)) emptyList() else listOfNotNull(
            value.feelsLike?.let { "Feels like $it °${value.unit}" },
            value.high?.let { "Listed high $it °${value.unit}, low ${value.low} °${value.unit}" }
        )
        val text = if (details.isEmpty()) headline else "$headline\n\n${details.joinToString(". ")}. [${source.id}]"
        return CheckedAnswer(text, AnswerSupport.CITED, emptyList(), sourceExtract = true,
            recoveryAttempted = true, recoveredClaims = 1 + details.size)
    }
}
