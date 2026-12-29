package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.FileBytes
import com.example.data.local.LibraryPages
import com.example.data.local.ServerConfig
import com.example.data.local.ThemePreferences
import com.example.data.local.VectorTile
import com.example.data.local.VectorTilePainter
import com.example.data.local.ZimFile
import com.example.data.local.ZimMap
import com.example.data.model.CachedSnapshotEntity
import com.example.data.model.LibraryHit
import com.example.data.model.LibraryItem
import com.example.data.model.ReadyPlanSettings
import com.example.data.remote.ReadyApiClient
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.FieldsteadRepository.HubMap
import com.example.data.repository.HubVault
import com.example.data.repository.PhoneLibrary
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.MapFocus
import com.example.ui.screens.OfflineMapScreen
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream

/** A map downloaded in the Library is one of the offline maps, and opens there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryMapTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.noBackupFilesDir, "library")
    private val noHub = object : HubVault.Hub {
        override suspend fun reachable() = false
        override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = throw IllegalStateException("No Hub")
        override suspend fun saveCookie(cookie: String) {}
    }

    private fun file(name: String) = File(javaClass.getResource("/library/$name")!!.toURI())
    private fun zim(name: String) = ZimFile(FileBytes.of(file(name)))
    private fun library() = PhoneLibrary(context, scope, ReadyApiClient(), noHub, dir)
    private fun PhoneLibrary.add(name: String) = runBlocking { import(Uri.fromFile(file(name)), false) }
    private fun picture(b: ByteArray?): Bitmap = BitmapFactory.decodeByteArray(b!!, 0, b.size)
    private fun hex(c: Int) = "%08x".format(c)

    @After fun tearDown() = scope.cancel()

    @Test
    fun aKiwixMapIsRead() {
        val z = zim("map.zim")
        val m = ZimMap.read(z)!!
        assertEquals(listOf("pbf", 0, 1), listOf(m.format, m.minZoom, m.maxZoom))
        assertEquals(listOf(-176.8, -11.0, -167.4, -6.6), m.bounds)
        assertNotNull(ZimMap.tile(z, m, 0, 0, 0))
        assertNull(ZimMap.tile(z, m, 1, 1, 1))
        assertEquals(-8.558 to -172.497, ZimMap.place(z, "C/search/Atafu"))
        assertNull(ZimMap.place(z, "C/index.html"))
        assertTrue("before it is downloaded, its page says where it will open", "Offline maps" in LibraryPages.mapPage(z))
        for (other in listOf("sample.zim", "script-app.zim", "files.zim")) assertNull(other, ZimMap.read(zim(other)))
    }

    @Test
    fun vectorTilesAreDrawn() {
        val z = zim("map.zim")
        val data = ZimMap.tile(z, ZimMap.read(z)!!, 0, 0, 0)!!
        val packed = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(data) } }.toByteArray()
        for (d in listOf(data, packed)) {
            val t = VectorTile.parse(d)
            assertEquals(listOf("water", "transportation", "place"), t.layers.map { it.name })
            assertEquals("Atafu", t.layers[2].features.single()["name"])
            assertEquals(3.0, t.layers[2].features.single().number("rank"))
        }
        val painter = VectorTilePainter("en")
        val all = picture(painter.paint("a", data, 0))
        assertEquals(512, all.width)
        assertEquals("ffa9cbe3", hex(all.getPixel(100, 100)))
        assertEquals("fff5f2ea", hex(all.getPixel(500, 500)))
        val roads = picture(painter.paint("a", data, 0, roads = true))
        assertEquals("OpenStreetMap's colour of a main road", "fffcd6a4", hex(roads.getPixel(100, 128)))
        assertEquals("ffebebe6", hex(roads.getPixel(100, 60)))
        // Two zooms closer, drawn from the same tile: the water ends between the second column and the third.
        assertEquals("ffa9cbe3", hex(picture(painter.paint("a", data, 2, 2, 1, 0)).getPixel(500, 100)))
        assertEquals("fff5f2ea", hex(picture(painter.paint("a", data, 2, 2, 2, 0)).getPixel(12, 500)))
        assertNull(painter.paint("bad", byteArrayOf(0x1a, 100, 1), 0))
    }

    @Test
    fun theLibraryKnowsItsMapsAndTheirPlaces() {
        val lib = library()
        val m = lib.add("map.zim")
        val wiki = lib.add("sample.zim")
        assertEquals("lib${m.id}", m.mapKey)
        assertEquals("the pages of a map are only places: their text is not indexed", "", lib.item(m.id)!!.fulltext)
        assertNull(wiki.mapKey)
        assertNotNull(lib.tile(m.id, 0, 0, 0))
        assertNull(lib.tile(wiki.id, 0, 0, 0))
        val hit = runBlocking { lib.search("atafu") }.single { it.at != null }
        assertEquals("map" to (-8.558 to -172.497), hit.kind to hit.at)
        assertEquals(m.map, LibraryItem.fromJson(m.toJson()).map)
    }

    @Test
    fun mapsDownloadedBeforeAreFound() {
        val before = library()
        val m = before.add("map.zim")
        val wiki = before.add("sample.zim")
        val end = System.currentTimeMillis() + 15_000
        val index = File(dir, "index.json")
        // In the file, which is written just after the list in memory changes.
        while ("\"fulltext\":\"ready\"" !in index.readText() && System.currentTimeMillis() < end) Thread.sleep(10)
        val old = index.readText()
        // As the version before wrote it: without a word about maps.
        fun strip(v: Any?): Any? = when (v) {
            is JSONObject -> { v.remove("map"); v.keys().asSequence().toList().forEach { k -> strip(v.opt(k)) }; v }
            is org.json.JSONArray -> { for (i in 0 until v.length()) strip(v.opt(i)); v }
            else -> v
        }
        index.writeText(strip(org.json.JSONTokener(old).nextValue()).toString())
        val lib = library()
        val until = System.currentTimeMillis() + 15_000
        while ((lib.item(m.id)?.map == null || !lib.item(wiki.id)!!.mapChecked) && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals("lib${m.id}", lib.item(m.id)!!.mapKey)
        assertNull(lib.item(wiki.id)!!.mapKey)
        assertEquals("ready", lib.item(wiki.id)!!.fulltext)
    }

    @Test
    fun theMapScreensListAndTiles() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        try {
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), ThemePreferences(context)
            )
            val m = repo.library.add("map.zim")
            val map = repo.localMaps.first { it.isNotEmpty() }.single()
            assertEquals(listOf("lib${m.id}", true, 1, 5), listOf(map.sourceKey, map.isVector, map.tileZoom, map.maxZoom))
            assertEquals(512, picture(repo.mapTile("lib${m.id}", 0, 0, 0)).width)
            assertEquals("drawn from the closest tile there is", "ffa9cbe3", hex(picture(repo.mapTile("lib${m.id}", 3, 1, 5)).getPixel(200, 200)))
            assertEquals("fffcd6a4", hex(picture(repo.mapTile("roads:lib${m.id}", 0, 0, 0)).getPixel(100, 128)))
            assertNull(repo.mapTile("lib${m.id}", 1, 1, 0))
            assertTrue(repo.isMapTileCached("lib${m.id}", 3, 1, 5))

            // On the Hub's list too, a map that was copied from its library is listed once.
            val hub = """[{"id":1000000007,"name":"Tokelau","kind":"zim","format":"pbf","minzoom":0,"maxzoom":14,"library_id":7},{"id":2,"name":"Topo","kind":"raster","format":"png","minzoom":0,"maxzoom":16}]"""
            db.cachedSnapshotDao().upsert(CachedSnapshotEntity("hub_maps", hub))
            assertEquals(listOf("hub1000000007", "hub2"), repo.hubMaps.first { it.isNotEmpty() }.map { it.sourceKey })
            assertEquals(18, repo.hubMaps.first().first().maxZoom)
        } finally { db.close() }
    }

    @Test
    fun aMapOfTheLibraryOpensOnTheOfflineMap() {
        val lib = library()
        val m = lib.add("map.zim")
        val opened = ArrayList<Pair<LibraryItem, LibraryHit?>>()
        compose.setContent {
            FieldsteadTheme { LibraryScreen(lib, false, true, { true }, { b -> runBlocking { b() } }, {}, {}, onOpenMap = { i, p -> opened.add(i to p); true }) }
        }
        saveScreen(compose, "library_map")
        compose.onNodeWithText("Maps of Tokelau").performClick()
        compose.waitForIdle()
        assertEquals(m.id, opened.single().first.id)
        compose.onNodeWithTag("library_query").performTextInput("atafu")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("🗺️ Atafu")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("🗺️ Atafu").performClick()
        assertEquals(-8.558 to -172.497, opened.last().second?.at)
        compose.onNodeWithTag("library_menu_${m.key}").let { }
        assertFalse(compose.onAllNodes(hasText("Some archives are searched by title only", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theOfflineMapShowsTheMapAsked() {
        val map = HubMap(3, "Tokelau", "zim", "pbf", 0, 18, doubleArrayOf(-176.8, -11.0, -167.4, -6.6), -8.8, -172.1, null, null, true, tileZoom = 14, library = true, libraryId = 7)
        var maps by mutableStateOf(emptyList<HubMap>())
        var focus by mutableStateOf<MapFocus?>(MapFocus(label = "Atafu", lat = -8.558, lon = -172.497, source = "hub1000000007"))
        val asked = java.util.Collections.synchronizedList(ArrayList<Triple<String, Int, Int>>())
        compose.setContent {
            FieldsteadTheme {
                OfflineMapScreen(
                    planSettings = ReadyPlanSettings(homeLat = 45.5, homeLon = -73.5), focus = focus, onFocusShown = { focus = null },
                    meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = maps,
                    onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {}, isTileCached = { _, _, _, _ -> false },
                    loadSavedTile = { _, _, _, _ -> null }, loadTile = { s, z, x, _ -> asked.add(Triple(s, z, x)); null },
                    tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = false, onBack = {}, onRefreshHubMaps = {},
                    onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                    onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                    onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> }, onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                    geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {}
                )
            }
        }
        compose.waitForIdle()
        assertNotNull("it waits for the list of maps", focus)
        maps = listOf(map)
        compose.waitUntil(10_000) { focus == null }
        // The Hub's map is on this phone as well: that one is shown, at the place.
        compose.waitUntil(10_000) { asked.any { (s, z, x) -> s == "lib3" && z >= 12 && x == ((-172.497 + 180) / 360 * (1 shl z)).toInt() } }
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.onNodeWithTag("map_choice_lib3").assertIsSelected()
        compose.onNodeWithText("From the Library · on this phone · works offline").assertExists()
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Remove Tokelau")).fetchSemanticsNodes().isEmpty())
    }
}
