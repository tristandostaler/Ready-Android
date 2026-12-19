package com.example

import com.example.data.local.GeoRef
import com.example.data.local.MbtilesMeta
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalMapsTest {
    // The Hub's GeoPDF fixture: frame (36,36)-(576,756) on a 612×792 page, lat 45–46, lon -74 to -73.
    private val hubJson = """{"page":1,"bbox":[36,36,576,756],"mediabox":[0,0,612,792],
        "affine":{"x":[540,0,39996],"y":[0,720,-32364]},"bounds":[-74,45,-73,46]}"""

    @Test
    fun geoRefMapsBothWays() {
        val g = GeoRef.parse(org.json.JSONObject(hubJson))!!
        val (x, y) = g.toPdf(45.5, -73.5)
        assertEquals(306.0, x, 1e-6)
        assertEquals(396.0, y, 1e-6)
        val (lat, lon) = g.fromPdf(36.0, 756.0)!!
        assertEquals(46.0, lat, 1e-9)
        assertEquals(-74.0, lon, 1e-9)
        assertTrue(g.inside(45.99, -73.01))
        assertFalse(g.inside(47.0, -73.5))
        assertArrayEquals(doubleArrayOf(0.0, 0.0, 612.0, 792.0), g.mediaBox, 0.0)
    }

    @Test
    fun geoRefMissingOrBrokenIsNull() {
        assertNull(GeoRef.parse(null))
        assertNull(GeoRef.parse(org.json.JSONObject("""{"affine":{"x":[1,2]},"bounds":[0,0,1,1]}""")))
    }

    @Test
    fun mbtilesMetadata() {
        assertEquals(0, MbtilesMeta.tmsRow(0, 0))
        assertEquals(7, MbtilesMeta.tmsRow(3, 0))
        assertEquals(0, MbtilesMeta.tmsRow(3, 7))
        assertArrayEquals(doubleArrayOf(-74.0, 45.0, -73.0, 46.0), MbtilesMeta.bounds("-74,45, -73,46"), 0.0)
        assertNull(MbtilesMeta.bounds("1,2,3"))
        assertEquals(Triple(45.5, -73.5, 10), MbtilesMeta.center("-73.5,45.5,10"))
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        assertEquals("png", MbtilesMeta.sniff(png))
        assertEquals("jpg", MbtilesMeta.sniff(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertNull(MbtilesMeta.sniff(byteArrayOf(0x1F, 0x8B.toByte(), 8, 0))) // gzipped vector tile
    }
}
