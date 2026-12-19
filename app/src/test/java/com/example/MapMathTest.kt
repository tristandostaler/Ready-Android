package com.example

import com.example.ui.screens.MapMath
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
}
