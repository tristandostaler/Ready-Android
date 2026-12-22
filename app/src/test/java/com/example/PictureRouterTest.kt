package com.example

import com.example.data.local.GeoPos
import com.example.data.local.GeoRef
import com.example.data.local.MapRoute
import com.example.data.local.PictureRouter
import com.example.data.local.PictureRouter.rgb
import com.example.data.local.PxPos
import com.example.data.local.RouteLeg
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.ReadyRoute
import com.example.ui.screens.PdfCrop
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.hypot

/** Routes read from the picture of a map. The Hub has the same tests (test/pictureroute.test.mjs). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PictureRouterTest {
    private val land = rgb(242, 239, 233)
    private val road = rgb(255, 255, 255)
    private val ink = rgb(60, 60, 60)
    private val water = rgb(170, 211, 223)

    private class Rect(val x: Int, val y: Int, val w: Int, val h: Int, val color: Int)

    private fun picture(rects: List<Rect>, back: Int = land) = IntArray(300 * 200) { back }.also { px ->
        rects.forEach { r -> for (y in r.y until r.y + r.h) for (x in r.x until r.x + r.w) px[y * 300 + x] = r.color }
    }
    // A road along the top, one down the right side: the way from the top left to the bottom right goes round the corner.
    private fun corner(c: Int = road) = listOf(Rect(10, 20, 280, 8, c), Rect(282, 20, 8, 170, c))
    private fun known(rects: List<Rect>) = PictureRouter.analyse(picture(rects), 300, 200, known = true)
    private fun passes(path: List<PxPos>, x: Int, y: Int, d: Int) = path.any { hypot(it.x - x, it.y - y) <= d }

    @Test
    fun followsTheRoadsInsteadOfCuttingAcross() {
        val r = PictureRouter.routeBetween(known(corner()), false, PxPos(15.0, 24.0), PxPos(286.0, 185.0))
        assertTrue(passes(r.path, 286, 24, 12))
        assertEquals(0, r.off.size)
        assertTrue(r.path.size < 12)
    }

    @Test
    fun letteringDoesNotCutARoadButWaterDoes() {
        val letters = listOf(100, 112, 124, 136).map { Rect(it, 18, 7, 12, ink) }
        val named = PictureRouter.routeBetween(known(corner() + letters), false, PxPos(15.0, 24.0), PxPos(270.0, 24.0))
        assertEquals(0, named.off.size)
        assertTrue(named.path.all { abs(it.y - 24) < 9 })
        val cut = PictureRouter.routeBetween(known(corner() + Rect(120, 0, 40, 200, water)), false, PxPos(15.0, 24.0), PxPos(270.0, 24.0))
        assertEquals(1, cut.off.size)
    }

    @Test
    fun aTapBesideARoadStartsOnIt() {
        val r = PictureRouter.routeBetween(known(corner()), false, PxPos(50.0, 45.0), PxPos(250.0, 24.0))
        assertEquals(PxPos(50.0, 45.0), r.path.first())
        assertTrue(passes(r.path, 50, 27, 3))
    }

    @Test
    fun aMapWithOtherColoursIsFollowedOnceARoadIsShown() {
        val brown = rgb(150, 70, 40)
        val px = picture(corner(brown), rgb(225, 235, 205))
        assertEquals(0, PictureRouter.analyse(px, 300, 200).roads)
        val c = PictureRouter.roadColorAt(px, 300, 200, PxPos(150.0, 24.0))!!
        assertEquals(brown, c)
        val r = PictureRouter.routeBetween(PictureRouter.analyse(px, 300, 200, listOf(c)), false, PxPos(15.0, 24.0), PxPos(286.0, 185.0))
        assertTrue(passes(r.path, 286, 24, 12) && r.off.isEmpty())
    }

    @Test
    fun aWhitePageIsNotOneBigRoad() {
        assertEquals(0, PictureRouter.analyse(picture(listOf(Rect(10, 20, 280, 3, ink)), road), 300, 200).roads)
    }

    @Test
    fun tilesForALeg() {
        val a = GeoPos(45.4, -71.9)
        assertEquals(16, PictureRouter.legTiles(a, GeoPos(45.41, -71.89))[0].z)
        val far = PictureRouter.legTiles(a, GeoPos(45.5, -71.7))
        assertTrue(far.isNotEmpty() && far[0].z < 16 && far.all { it.cols * it.rows <= PictureRouter.LEG_TILES })
        assertTrue(PictureRouter.legTiles(a, GeoPos(46.4, -70.9)).isEmpty())
        assertEquals(12, PictureRouter.legTiles(a, GeoPos(45.41, -71.89), 10, 12)[0].z)
        val p = PictureRouter.tilePosition(far[0], PictureRouter.tilePixel(far[0], a))
        assertTrue(abs(p.lat - a.lat) < 1e-9 && abs(p.lon - a.lon) < 1e-9)
    }

    private fun line(vararg p: Pair<Double, Double>) = p.map { GeoPos(it.first, it.second) }
    private val sample = MapRoute(
        line(45.0 to -72.0, 45.0 to -71.99, 45.01 to -71.99),
        listOf(
            RouteLeg(line(45.0 to -72.0, 45.0 to -71.995, 45.0 to -71.99), off = listOf(line(45.0 to -71.998, 45.0 to -71.997))),
            RouteLeg(line(45.0 to -71.99, 45.01 to -71.99), drawn = true)
        )
    )

    @Test
    fun aSavedRouteReadsBackTheSame() {
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", PictureRouter.encodeLine(line(38.5 to -120.2, 40.7 to -120.95, 43.252 to -126.453)))
        assertEquals(sample, PictureRouter.unpack(JSONObject(PictureRouter.pack(sample).toString())))
        for (bad in listOf("{}", """{"stops":"","legs":[]}""", """{"stops":"_p~iF","legs":[{}]}""", """{"stops":5,"legs":"x"}""")) assertNull(bad, PictureRouter.unpack(JSONObject(bad)))
        assertEquals(1898.0, PictureRouter.length(sample), 5.0)
        assertEquals(79.0, PictureRouter.offRoadLength(sample), 5.0)
    }

    @Test
    fun aHandDrawnLineReplacesThePartBetweenItsEnds() {
        val pen = line(45.0001 to -71.997, 44.998 to -71.99, 45.005 to -71.9899)
        for (l in listOf(pen, pen.reversed())) {
            val r = PictureRouter.drawInto(sample, l)
            assertJoined(r)
            assertEquals(sample.stops.first(), r.stops.first())
            assertEquals(sample.stops.last(), r.stops.last())
            assertTrue(r.legs[1].drawn && r.legs[1].line.any { it.lat == 44.998 })
        }
    }

    private fun assertJoined(r: MapRoute) {
        assertEquals(r.stops.size - 1, r.legs.size)
        r.legs.forEachIndexed { i, l -> assertEquals(r.stops[i], l.line.first()); assertEquals(r.stops[i + 1], l.line.last()) }
    }

    @Test
    fun stopsAreAddedMovedAndRemoved() {
        val p = GeoPos(45.02, -71.98)
        for (r in listOf(
            PictureRouter.withStopAdded(sample, p), PictureRouter.withStopAdded(sample, p, first = true), PictureRouter.withStopIn(sample, 0, p),
            PictureRouter.withStopAt(sample, 0, p), PictureRouter.withStopAt(sample, 1, p), PictureRouter.withStopAt(sample, 2, p),
            PictureRouter.withoutStop(sample, 0), PictureRouter.withoutStop(sample, 1), PictureRouter.withoutStop(sample, 2)
        )) assertJoined(r)
        assertTrue("a part drawn by hand stays when its end moves", PictureRouter.withStopAt(sample, 2, p).legs[1].drawn)
        assertTrue("the rest is worked out again", PictureRouter.withStopAt(sample, 1, p).legs[0].todo)
        assertEquals(listOf(true, false), PictureRouter.again(sample).legs.map { it.todo })
    }

    @Test
    fun gpxHasEveryPointOnceAndASafeName() {
        val g = PictureRouter.toGpx("A <b> & \"c\"", sample)
        assertEquals(4, g.split("<trkpt").size - 1)
        assertTrue("<b>" !in g)
    }

    @Test
    fun readsARouteTheHubSaved() {
        // Written by the Hub's packRoute.
        val shape = """{"v":1,"stops":"_atqG~nmvL?o}@o}@?","legs":[{"line":"_atqG~nmvL?g^?g^","drawn":false,"off":["_atqGnbmvL?gE"]},{"line":"_atqGnpkvLo}@?","drawn":true,"off":[]}]}"""
        val r = ReadyRoute.fromRecord(ReadyRecordEntity("routes", 3, """{"id":3,"name":"Way out","mode":"walk","distance_km":1.9,"notes":null,"shape":$shape}"""))
        assertEquals("Way out", r.name)
        assertTrue(r.walk)
        assertEquals("", r.notes)
        assertEquals(shape, PictureRouter.pack(r.route!!).toString())
    }

    @Test
    fun aPdfIsReadAroundTheLegAndPixelsGoBackToTheirPlace() {
        // A page of 600 × 800 points covering lat 45–46, lon -74 to -73, with an offset MediaBox.
        val geo = GeoRef(doubleArrayOf(600.0, 0.0, 74 * 600.0 + 10), doubleArrayOf(0.0, 800.0, -45 * 800.0 + 20), doubleArrayOf(-74.0, 45.0, -73.0, 46.0), doubleArrayOf(10.0, 20.0, 610.0, 820.0))
        val a = GeoPos(45.5, -73.5)
        val c = PdfCrop(geo, 600.0, 800.0, a, GeoPos(45.6, -73.4))
        assertEquals(3.0, c.scale, 1e-9)
        val p = c.toPx(a)
        assertEquals((300 - c.left) * 3, p.x, 1e-6)
        assertEquals((400 - c.top) * 3, p.y, 1e-6)
        assertTrue(p.x > 0 && p.x < c.w && p.y > 0 && p.y < c.h)
        val back = c.toPos(p)
        assertEquals(a.lat, back.lat, 1e-9)
        assertEquals(a.lon, back.lon, 1e-9)
    }
}
