package com.example

import com.example.data.local.ReadyCalc
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Reading a typed position. The Hub reads the same ones: keep its test/positions.test.mjs the same. */
class PositionParsingTest {
    private val read = listOf(
        // Decimal degrees
        Triple("45.5017, -73.5673", 45.5017, -73.5673),
        Triple(" 45.5017 -73.5673 ", 45.5017, -73.5673),
        Triple("45.5017;-73.5673", 45.5017, -73.5673),
        Triple("(45.5017, −73.5673)", 45.5017, -73.5673),
        Triple("45,5017 -73,5673", 45.5017, -73.5673),
        Triple("45,5017, -73,5673", 45.5017, -73.5673),
        Triple("75.123, 42.456", 75.123, 42.456),
        Triple("45, 73", 45.0, 73.0),
        Triple("lat: 45.5017 lon: -73.5673", 45.5017, -73.5673),
        Triple("Longitude -73.5673, Latitude 45.5017", 45.5017, -73.5673),
        // Letters instead of signs
        Triple("42N 71W", 42.0, -71.0),
        Triple("42.36N, 71.06W", 42.36, -71.06),
        Triple("42.36° N 71.06° W", 42.36, -71.06),
        Triple("N42.36 W71.06", 42.36, -71.06),
        Triple("71.06W 42.36N", 42.36, -71.06),
        Triple("33.8688 South 151.2093 East", -33.8688, 151.2093),
        Triple("45.5 nord, 73.5 ouest", 45.5, -73.5),
        Triple("42.36N, -71.06", 42.36, -71.06),
        // Degrees and minutes, with or without seconds
        Triple("45°30'N 73°34'W", 45.5, -73.566667),
        Triple("45°30′06″N 73°34′02″W", 45.501667, -73.567222),
        Triple("45º 30’ 06” N, 73º 34’ 02” W", 45.501667, -73.567222),
        Triple("45°30'06''N 73°34'02''W", 45.501667, -73.567222),
        Triple("45°30.1'N 73°34.0'W", 45.501667, -73.566667),
        Triple("45°30,1'N 73°34,2'W", 45.501667, -73.57),
        Triple("N45 30.1 W73 34.0", 45.501667, -73.566667),
        Triple("45 30 06 N 73 34 02 W", 45.501667, -73.567222),
        Triple("45 30 06 -73 34 02", 45.501667, -73.567222),
        Triple("45:30:06N 73:34:02W", 45.501667, -73.567222),
        Triple("45-30-06N 73-34-02W", 45.501667, -73.567222),
        Triple("45°30' -73°34'02\"", 45.5, -73.567222),
        Triple("45 deg 30 min N 73 deg 34 min W", 45.5, -73.566667),
        // Grid references
        Triple("18T XR 11928 39683", 45.5017, -73.5673),
        Triple("18TXR1192839683", 45.5017, -73.5673),
        Triple("MGRS 18 T XR 11928 39683", 45.5017, -73.5673),
        Triple("18T 611929 5039684", 45.5017, -73.5673),
        Triple("18T 611929 E 5039684 N", 45.5017, -73.5673),
        Triple("UTM 18 N 611929mE 5039684mN", 45.5017, -73.5673),
        Triple("56H 334369 6250948", -33.8688, 151.2093),
        Triple("56S 334369 6250948", -33.8688, 151.2093), // S as the southern hemisphere
    )
    private val refused = listOf(
        "", "45.5", "1 Main St, Springfield", "12 rue Sherbrooke E, 45 avenue", "1234 Wellington", "10 Elm 55", "300 S 500 E",
        "H2X 1Y4", "95, 200", "45.5 71 W", "42N 71", "42N 43N", "-42N 71W", "45 75 N 73 10 W",
        "45.5 30 N 73 W", "1, 2, 3", "4512 7334", "45.5 - 73.5", "99T XR 11928 39683", "18T XR 119 3968", "18T 611929 1000"
    )

    private fun check(text: String, lat: Double, lon: Double, off: Double) {
        val p = ReadyCalc.parsePosition(text)
        assertNotNull(text, p)
        assertEquals(text, lat, p!!.first, off)
        assertEquals(text, lon, p.second, off)
    }

    @Test
    fun `typed positions are read in the common forms`() {
        read.forEach { (text, lat, lon) -> check(text, lat, lon, 2e-5) }
        // Band S is in the north: what Ready itself shows as UTM and MGRS reads back.
        listOf(36.1 to -115.17, -33.8688 to 151.2093, 4.6 to -74.08, -1.29 to 36.82, 69.65 to 18.96).forEach { (lat, lon) ->
            check(ReadyCalc.toMgrs(lat, lon), lat, lon, 5e-5)
            check(ReadyCalc.toUtm(lat, lon).toString(), lat, lon, 5e-5)
        }
    }

    @Test
    fun `positions are read the same in a Turkish locale`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale("tr", "TR"))
            check("45 deg 30 min n 73 deg 34 min w", 45.5, -73.566667, 2e-5)
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `addresses and unclear text are not positions`() {
        refused.forEach { assertNull(it, ReadyCalc.parsePosition(it)) }
    }

    @Test
    fun `a mistyped position is told from an address, so it is not looked up`() {
        listOf("95, 200", "42.5N 43.5N", "45.5 71 W", "45°75'N 73°W").forEach { assertEquals(it, true, ReadyCalc.looksLikePosition(it)) }
        listOf("", "1 Main St, Springfield", "12 rue Sherbrooke E, 45 avenue", "300 S 500 E", "Boston", "02139").forEach { assertEquals(it, false, ReadyCalc.looksLikePosition(it)) }
    }
}
