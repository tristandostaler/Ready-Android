package com.example

import com.example.data.repository.PeoplePositions
import com.example.data.repository.PositionFix
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

/** The same cases as in the Hub's test/peoplepositions.test.mjs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PeoplePositionsTest {
    private fun at(lat: Double, lon: Double, acc: Double?, ms: Long) = PositionFix(lat, lon, acc, ms)

    @Test
    fun distances() {
        assertEquals(111, PeoplePositions.metres(45.5, -73.5, 45.501, -73.5).roundToInt())
        assertEquals(78, PeoplePositions.metres(45.5, -73.5, 45.5, -73.501).roundToInt())
        assertEquals(0.0, PeoplePositions.metres(45.5, -73.5, 45.5, -73.5), 0.0)
    }

    @Test
    fun aRoughFixDoesNotReplaceARecentPreciseOne() {
        val gps = at(45.5, -73.5, 5.0, 100_000)
        assertEquals(true, PeoplePositions.replaces(null, gps))
        assertEquals(false, PeoplePositions.replaces(gps, at(45.51, -73.5, 800.0, 105_000)))
        assertEquals(false, PeoplePositions.replaces(gps, at(45.51, -73.5, null, 105_000)))
        assertEquals("GPS was lost", true, PeoplePositions.replaces(gps, at(45.51, -73.5, 800.0, 115_000)))
        assertEquals("about as good", true, PeoplePositions.replaces(gps, at(45.5, -73.5, 9.0, 101_000)))
        assertEquals("older", false, PeoplePositions.replaces(gps, at(45.5, -73.5, 3.0, 99_000)))
        assertEquals(true, PeoplePositions.replaces(at(45.5, -73.5, 800.0, 100_000), gps))
    }

    @Test
    fun whatIsWorthSending() {
        val sent = at(45.5, -73.5, 20.0, 0)
        assertEquals(true, PeoplePositions.worthSending(null, 0, sent, 0))
        assertEquals("too soon", false, PeoplePositions.worthSending(sent, 0, at(45.6, -73.5, 5.0, 0), 2000))
        assertEquals("moved 3 m", true, PeoplePositions.worthSending(sent, 0, at(45.50003, -73.5, 20.0, 0), 3000))
        assertEquals("did not move", false, PeoplePositions.worthSending(sent, 0, at(45.500005, -73.5, 20.0, 0), 3000))
        assertEquals("more precise", true, PeoplePositions.worthSending(sent, 0, at(45.5, -73.5, 5.0, 0), 3000))
        assertEquals("still there", true, PeoplePositions.worthSending(sent, 0, sent, 30_000))
    }

    @Test
    fun readsTheHubsAnswer() {
        val json = """{"people":[{"id":"phone-aaaa","name":"Sam Roy","lat":45.5017123,"lon":-73.5673124,"acc":3.2,"alt":null,"age":90},{"id":"x","name":"No position","lat":null,"lon":1}]}"""
        val (p) = PeoplePositions.parse(json, receivedAt = 1_000_000, now = 1_000_000)
        assertEquals(listOf("Sam Roy", "SR", 45.5017123, 3.2, null, 910_000L), listOf(p.name, p.initials, p.lat, p.acc, p.alt, p.at))
        assertEquals(1, PeoplePositions.parse(json, 1_000_000, 1_000_000).size)
        assertEquals(false, p.isStale(1_000_000)); assertEquals(true, p.isStale(1_031_000))
        assertEquals("after a day", 0, PeoplePositions.parse(json, 0, PeoplePositions.FORGET_S * 1000).size)
        assertEquals(0, PeoplePositions.parse("<html>", 0, 0).size)
    }
}
