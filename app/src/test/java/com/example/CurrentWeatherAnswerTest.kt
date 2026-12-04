package com.example

import com.example.grounding.AnswerSupport
import com.example.grounding.CurrentWeatherAnswer
import com.example.grounding.EvidenceAnswer
import com.example.grounding.EvidenceSource
import com.example.grounding.ResearchPlanner
import org.junit.Assert.*
import org.junit.Test

class CurrentWeatherAnswerTest {
    private val question = "What's the weather in london united kingdom?"
    private val now = System.currentTimeMillis()
    private val network = EvidenceSource(
        2, "London, UKI, UK Current Weather – The Weather Network",
        "https://www.theweathernetwork.com/en/city/united-kingdom/greater-london/london/current",
        "London, UKI, UK Current Weather\n10 °C Fog Feels 9 H: 12° L: 7°\n\n" +
            "London, UKI, UK Current Weather › Hourly\n9am 10° Feels 9 20%",
        now, kind = "WEB_PAGE"
    )
    private val meteo = EvidenceSource(
        1, "Weather in London – Meteo.es", "https://meteo.es/en/location/london-gb",
        "Weather in London\nFeels like 10° Humidity 96% Wind 6 km/h Gusts 13 km/h Pressure 1036 hPa UV 0\n\n" +
            "Weather in London › Air Quality\nPM2.5: 15.7 PM10: 20.2 O₃: 1",
        now, kind = "WEB_PAGE"
    )

    @Test fun recoveredTemperatureBeatsDraftCitingOnlySecondaryMetrics() {
        val answer = EvidenceAnswer.resolve("The pressure is 1036 hPa [1].", listOf(meteo, network), question)
        assertEquals(AnswerSupport.CITED, answer.support)
        assertTrue(answer.text.contains("10 °C (fog)"))
        assertTrue(answer.text.contains("Feels like 9 °C"))
        assertTrue(answer.text.contains("high 12 °C, low 7 °C"))
        assertTrue(answer.text.contains("[2]"))
        assertFalse(answer.text.contains("[1]"))
    }

    @Test fun ranksTheReadingAboveAnHourlyCardAndSupportsUndatedPublisherObservations() {
        assertTrue(CurrentWeatherAnswer.passageScore(network.excerpt.substringBefore("\n\n"), question) > 0)
        assertEquals(0, CurrentWeatherAnswer.passageScore(network.excerpt.substringAfter("\n\n"), question))
        assertTrue(CurrentWeatherAnswer.hasReading(network, question, now))
    }

    @Test fun acceptsCountryQualifiedCityCardsAndTimedCurrentSections() {
        val question = "What is the current temperature in Tokyo, Japan?"
        val countryPath = network.copy(title = "Tokyo, 13, JP Current Weather",
            url = "https://www.theweathernetwork.com/en/city/jp/tokyo/tokyo/current",
            excerpt = "Tokyo, 13, JP Current Weather\n14 °C Clear Feels 13")
        assertTrue(CurrentWeatherAnswer.hasReading(countryPath, question, now))
        assertFalse(CurrentWeatherAnswer.hasReading(countryPath, "What is the temperature in Osaka, Japan?", now))
        val observation = network.copy(title = "Weather today - Tokyo, Japan",
            excerpt = "Weather forecast for today Tokyo, Japan › Current condition 18:26 JST\n15 °C Clear")
        assertTrue(CurrentWeatherAnswer.hasReading(observation, question, now))
        assertFalse(CurrentWeatherAnswer.hasReading(observation.copy(
            excerpt = "Tokyo, Japan › Hourly › Current conditions\n15 °C Clear"), question, now))
        val searches = ResearchPlanner.plan(question).searches
        assertEquals(3, searches.size)
        assertTrue(searches.all { it.startsWith("Tokyo, Japan ") })
        assertTrue(searches.first().contains("current weather conditions"))
    }

    @Test fun rejectUnrelatedUnverifiedAndOldReadings() {
        val badSources = listOf(
            meteo,
            network.copy(excerpt = "London, UK Current Weather\nFeels like 10 °C Fog"),
            network.copy(excerpt = "London, UK Current Weather › Hourly\n10 °C Fog"),
            network.copy(excerpt = "London, Ontario, Canada Current Weather\n10 °C Fog", title = "Weather in London, Canada"),
            network.copy(excerpt = network.excerpt.replace("10 °C Fog", "10 °C Fog updated yesterday")),
            network.copy(excerpt = network.excerpt.replace("10 °C Fog", "10 °C Photo")),
            network.copy(kind = "DISCOVERY_SNIPPET"),
            network.copy(retrievedAt = now - 45 * 60_000L)
        )
        assertNull(CurrentWeatherAnswer.resolve(question, badSources, now))
        assertNull(CurrentWeatherAnswer.resolve("Weather in London, UK tomorrow?", listOf(network), now))
        assertNull(CurrentWeatherAnswer.resolve("How much rain in London, UK?", listOf(network), now))
        assertNull(CurrentWeatherAnswer.resolve("What's the feels like temperature in London, UK?", listOf(network), now))
    }

    @Test fun conflictingReadingsStayAttributedAndMixedUnitDetailsAreOmitted() {
        val conflicting = network.copy(id = 3, url = "https://weather.example/london",
            excerpt = "London, UK Current Weather\n66 °F Clear")
        val conflict = requireNotNull(CurrentWeatherAnswer.resolve(question, listOf(network, conflicting), now))
        assertEquals(AnswerSupport.PARTIAL, conflict.support)
        assertTrue(conflict.text.contains("10 °C [2]"))
        assertTrue(conflict.text.contains("66 °F [3]"))
        val mixed = network.copy(excerpt = "London, UK Current Weather\n10 °C Fog Feels 48 °F H: 54°F L: 45°F")
        val answer = requireNotNull(CurrentWeatherAnswer.resolve(question, listOf(mixed), now))
        assertFalse(answer.text.contains("Feels"))
        assertFalse(answer.text.contains("high"))
    }
}
