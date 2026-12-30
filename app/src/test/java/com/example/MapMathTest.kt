package com.example

import com.example.ui.screens.MapMath
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

class MapMathTest {
    private fun tileOf(lat: Double, lon: Double, z: Int): Pair<Int, Int> {
        val n = 1 shl z
        return floor(MapMath.lonToMx(lon) * n).toInt() to floor(MapMath.latToMy(lat) * n).toInt()
    }

    @Test
    fun `tile numbers match OpenStreetMap`() {
        assertEquals(2421 to 2930, tileOf(45.5017, -73.5673, 13))
        assertEquals(942 to 614, tileOf(-33.8688, 151.2093, 10))
        assertEquals(15 to 10, tileOf(51.5, -0.12, 5))
    }

    @Test
    fun `mercator round-trips`() {
        assertEquals(45.5017, MapMath.myToLat(MapMath.latToMy(45.5017)), 1e-9)
        assertEquals(-73.5673, MapMath.mxToLon(MapMath.lonToMx(-73.5673)), 1e-9)
    }

    @Test
    fun `visible tiles cover the view and wrap at the antimeridian`() {
        val mx = MapMath.lonToMx(-73.5673)
        val my = MapMath.latToMy(45.5017)
        val tiles = MapMath.visibleTiles(mx, my, 13, 1f, 1080, 1800)
        assertTrue(Triple(13, 2421, 2930) in tiles)
        assertTrue(tiles.size in 20..60)
        // A view centred on 180° needs tiles from both edges of the world, all in range.
        val edge = MapMath.visibleTiles(1.0, 0.5, 3, 1f, 1080, 800)
        assertTrue(edge.all { it.second in 0..7 && it.third in 0..7 })
        assertTrue(edge.any { it.second == 0 } && edge.any { it.second == 7 })
        assertTrue(MapMath.visibleTiles(mx, my, 13, 1f, 0, 0).isEmpty())
    }

    @Test
    fun clampKeepsWorldCoveringTheView() {
        // zoom 2: world is 1024 px, a 1900 px view is taller, so it is centred.
        assertEquals(0.5, MapMath.clampMy(0.1, 2f, 1900), 1e-9)
        // zoom 3: world 2048 px, half the view is 950/2048 of the world.
        assertEquals(950.0 / 2048, MapMath.clampMy(0.0, 3f, 1900), 1e-9)
        assertEquals(1 - 950.0 / 2048, MapMath.clampMy(1.0, 3f, 1900), 1e-9)
        assertEquals(0.5, MapMath.clampMy(0.5, 3f, 1900), 1e-9)
    }

    @Test
    fun tileCountMatchesTheTilesListed() {
        // A 1080×1900 view over Montréal at zoom 9.4, counted at zooms 7 to 14.
        val mx = MapMath.lonToMx(-73.57)
        val my = MapMath.latToMy(45.5)
        for (z in 7..14) {
            val listed = MapMath.visibleTiles(mx, my, z, Math.pow(2.0, 9.4 - z).toFloat(), 1080, 1900).size.toLong()
            assertEquals("zoom $z", listed, MapMath.tileCount(mx, my, 9.4f, 1080, 1900, z))
        }
        // The whole world at zoom 1 is 4 tiles, however wide the view.
        assertEquals(4L, MapMath.tileCount(0.5, 0.5, 0.5f, 3000, 3000, 1))
    }

    @Test
    fun coarserTileStandsInForAMissingOne() {
        // Montréal at zoom 13 is inside the tile that covers it at zoom 5, 8 levels up.
        assertEquals(tileOf(45.5017, -73.5673, 5), MapMath.ancestor(2421, 2930, 8))
        // One level up: the odd column, even row is the top-right quarter.
        assertEquals(listOf(128, 0, 128, 128), MapMath.ancestorPart(2421, 2930, 1, 256, 256).toList())
        // 512 px tiles use their own size.
        assertEquals(listOf(256, 0, 256, 256), MapMath.ancestorPart(2421, 2930, 1, 512, 512).toList())
        // However far up, the part is at least a pixel and stays inside the picture.
        for (d in 1..19) {
            val last = (1 shl 19) - 1
            val (x, y, w, h) = MapMath.ancestorPart(last, last, d, 256, 256)
            assertTrue("$d levels", w >= 1 && h >= 1 && x + w <= 256 && y + h <= 256)
        }
    }

    @Test
    fun cropsEnlargedPicturesToTheView() {
        // All in view: the whole picture.
        assertEquals(listOf(0, 256, 100, 256), MapMath.cropAxis(0, 256, 100.0, 256.0, 1080)!!.toList())
        // Each pixel is 1,000 wide and pixel 50 starts at the view's edge: it, the next one, and one more on each side.
        assertEquals(listOf(49, 4, -1000, 4000), MapMath.cropAxis(0, 256, -50_000.0, 256_000.0, 1080)!!.toList())
        // Part of a coarser tile.
        assertEquals(listOf(177, 4, -1000, 4000), MapMath.cropAxis(128, 128, -50_000.0, 128_000.0, 1080)!!.toList())
        // A single pixel over everything.
        assertEquals(listOf(7, 1, -5000, 20_000), MapMath.cropAxis(7, 1, -5000.0, 20_000.0, 1080)!!.toList())
        assertEquals(null, MapMath.cropAxis(0, 256, 1080.0, 256.0, 1080))
        assertEquals(null, MapMath.cropAxis(0, 256, -256.0, 256.0, 1080))
    }

    /** Every point on the screen of a turned map is on a listed tile, and no listed tile is out of sight. */
    @Test
    fun turnedViewIsCoveredByItsTiles() {
        val (w, h) = 1080 to 2200
        val z = 13
        val n = 1 shl z
        val mx = MapMath.lonToMx(-73.5673); val my = MapMath.latToMy(45.5017)
        for (degrees in listOf(0f, 15f, 45f, 90f, -120f, 180f)) for (scale in listOf(1f, 1.7f)) {
            val seen = HashSet<Triple<Int, Int, Int>>()
            for (x in 0..w step 20) for (y in 0..h step 20) {
                val p = MapMath.turned(Offset(x - w / 2f, y - h / 2f), -degrees)
                seen += Triple(z, kotlin.math.floor(mx * n + p.x / 256 / scale).toInt(), kotlin.math.floor(my * n + p.y / 256 / scale).toInt())
            }
            val listed = MapMath.visibleTiles(mx, my, z, scale, w, h, degrees)
            assertTrue("$degrees: missing ${seen - listed.toSet()}", listed.containsAll(seen))
            // Those that only a corner of is in view can be missed by the points looked at.
            assertTrue("$degrees: ${listed.size} for ${seen.size}", listed.size <= seen.size + 12)
        }
    }

    @Test
    fun turnsClockwise() {
        val p = MapMath.turned(Offset(0f, -10f), 90f) // north, above the middle, goes to the right
        assertEquals(10f, p.x, 0.001f); assertEquals(0f, p.y, 0.001f)
        assertEquals(androidx.compose.ui.unit.IntSize(200, 100), MapMath.turnedSize(100, 200, 90f).let { androidx.compose.ui.unit.IntSize(it.width / 10 * 10, it.height / 10 * 10) })
    }
}
