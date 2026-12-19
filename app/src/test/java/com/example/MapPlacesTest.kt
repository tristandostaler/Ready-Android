package com.example

import com.example.data.local.ReadyCalc
import com.example.data.repository.parseGeoHits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MapPlacesTest {
    @Test
    fun `positions are read in common forms`() {
        assertEquals(45.5017 to -73.5673, ReadyCalc.parsePosition("45.5017, -73.5673"))
        assertEquals(45.5017 to -73.5673, ReadyCalc.parsePosition(" 45.5017 -73.5673 "))
        val dms = ReadyCalc.parsePosition("45°30'06\"N 73°34'02\"W")!!
        assertEquals(45.5017, dms.first, 1e-3)
        assertEquals(-73.5672, dms.second, 1e-3)
        val mgrs = ReadyCalc.parsePosition(ReadyCalc.toMgrs(45.5017, -73.5673))!!
        assertEquals(45.5017, mgrs.first, 1e-4)
        assertEquals(-73.5673, mgrs.second, 1e-4)
    }

    @Test
    fun `addresses are not taken for positions`() {
        assertNull(ReadyCalc.parsePosition("1 Main St, Springfield"))
        assertNull(ReadyCalc.parsePosition("12 rue Sherbrooke E, 45 avenue"))
        assertNull(ReadyCalc.parsePosition("1234 Wellington"))
        assertNull(ReadyCalc.parsePosition("95, 200")) // out of range
        assertNull(ReadyCalc.parsePosition(""))
        assertNotNull(ReadyCalc.parsePosition("45.5; -73.5"))
    }

    @Test
    fun `search answers from the Hub and from Nominatim are both read`() {
        val hub = parseGeoHits("""[{"name":"1 Main St, Springfield","lat":39.781721,"lon":-89.650148}]""", "q")
        assertEquals(1, hub.size)
        assertEquals("1 Main St, Springfield", hub[0].name)
        assertEquals(39.781721, hub[0].lat, 1e-9)
        val osm = parseGeoHits("""[{"display_name":"Montréal","lat":"45.5031824","lon":"-73.5698065"},{"lat":"x","lon":"1"},{"lat":"99","lon":"1"}]""", "q")
        assertEquals(listOf("Montréal"), osm.map { it.name })
        assertEquals(-73.5698065, osm[0].lon, 1e-9)
    }
}
