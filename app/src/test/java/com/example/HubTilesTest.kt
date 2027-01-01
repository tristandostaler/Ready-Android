package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.remote.ReadyApiClient
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.HubTiles
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/** The tiles of online maps that browsers saved, taken from the Hub instead of the internet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HubTilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = context.filesDir.resolve("map_tiles/osm-v2")
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private lateinit var hub: HttpServer
    private val threads = Executors.newCachedThreadPool()

    /** The Hub's street map: place to when it was saved and the picture. */
    private val there = sortedMapOf<String, Pair<Long, ByteArray>>()
    private val asked = ConcurrentLinkedQueue<String>()
    @Volatile private var down = false
    /** Pictures in one answer, as when it is full. */
    private var atOnce = 1000
    private val now = System.currentTimeMillis() / 1000 * 1000

    @Before
    fun setUp() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        context.filesDir.resolve("map_tiles").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        prefs = ThemePreferences(context)
        repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs,
            apiClient = ReadyApiClient { "http://127.0.0.1:${hub.address.port}/internet/" + it.substringAfter("//") }
        )
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = threads; createContext("/", ::answer); start() }
        runBlocking { prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "", "", "", true) }
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        hub.stop(0)
        threads.shutdownNow()
        db.close()
    }

    private fun answer(x: HttpExchange) {
        val path = x.requestURI.path
        if (path.startsWith("/internet/") || path.startsWith("/api/tiles")) asked += path
        fun send(code: Int, b: ByteArray) { x.sendResponseHeaders(code, if (b.isEmpty()) -1 else b.size.toLong()); x.responseBody.write(b); x.close() }
        when {
            path.startsWith("/internet/") -> send(200, byteArrayOf(9))
            down -> send(503, ByteArray(0))
            path == "/api/tiles" -> send(200, JSONArray(listOf(JSONObject().put("id", "online").put("count", there.size).put("bytes", there.values.sumOf { it.second.size }).put("rev", 5))).toString().toByteArray())
            path == "/api/tiles/online/index" -> send(200, packed(there.keys, false))
            path == "/api/tiles/online/get" -> {
                val a = JSONObject(x.requestBody.readBytes().decodeToString()).getJSONArray("tiles")
                send(200, packed((0 until a.length()).map { a.getJSONArray(it).join("/") }.filter { it in there }.take(atOnce), true))
            }
            path.startsWith("/api/tiles/online/") -> there[path.removePrefix("/api/tiles/online/")]?.let { send(if (it.second.isEmpty()) 204 else 200, it.second) } ?: send(404, ByteArray(0))
            else -> send(200, "{}".toByteArray())
        }
    }

    private fun packed(places: Collection<String>, pictures: Boolean) = ByteArrayOutputStream().also { o ->
        DataOutputStream(o).run {
            for (p in places) {
                val (at, b) = there[p]!!
                p.split("/").forEach { writeInt(it.toInt()) }
                writeLong(at)
                if (pictures) { writeInt(b.size); write(b) }
            }
        }
    }.toByteArray()

    @Test
    fun thePackedFormIsTheHubs() {
        // The same case as in the Hub's test/tilecache.test.mjs.
        val b = "0000000d0000097500000b720000018bcfe5680000000003010203".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        HubTiles.unpack(b.inputStream(), dir) { z, x, y, new -> assertEquals(listOf(13, 2421, 2930, true), listOf(z, x, y, new)) }
        assertArrayEquals(byteArrayOf(1, 2, 3), dir.resolve("13/2421/2930.tile").readBytes())
        assertEquals(1_700_000_000_000L, dir.resolve("13/2421/2930.tile").lastModified())
        val list = HubTiles(1, 3, b.copyOf(20))
        assertEquals(1_700_000_000_000L, list.savedAt(13, 2421, 2930))
        assertNull(list.savedAt(13, 2421, 2931))
        assertEquals(emptyList<Any>(), list.missingIn(dir))
    }

    @Test
    fun aTileComesFromTheHubBeforeTheInternet() = runBlocking {
        there["10/1/1"] = now - 5000 to byteArrayOf(1)
        there["10/1/2"] = now to ByteArray(0)
        repo.refreshHubTiles()
        assertArrayEquals(byteArrayOf(1), repo.mapTile("osm", 10, 1, 1))
        assertEquals(now - 5000, dir.resolve("10/1/1.tile").lastModified())
        assertNull("the map has no picture there", repo.mapTile("osm", 10, 1, 2))
        assertTrue(repo.isMapTileCached("osm", 10, 1, 2))
        assertTrue(asked.none { it.startsWith("/internet/") })
        assertArrayEquals("the Hub does not have it", byteArrayOf(9), repo.mapTile("osm", 10, 1, 3))
        assertTrue("so it was not asked", "/api/tiles/online/10/1/3" !in asked)
    }

    @Test
    fun aHubOutOfReachDoesNotHoldUpTheMap() = runBlocking {
        for (y in 0 until 5) there["10/1/$y"] = now to byteArrayOf(1)
        repo.refreshHubTiles()
        down = true
        for (y in 0 until 5) assertArrayEquals(byteArrayOf(9), repo.mapTile("osm", 10, 1, y))
        assertEquals(1, asked.count { it.startsWith("/api/tiles/online/10/") })
    }

    @Test
    fun theWholeMapIsCopied() = runBlocking {
        for (y in 0 until 700) there["10/${y % 3}/$y"] = now to byteArrayOf(1, 2)
        dir.resolve("10/0").mkdirs()
        dir.resolve("10/0/0.tile").writeBytes(byteArrayOf(7))
        atOnce = 120
        repo.refreshHubTiles()
        assertEquals(HubTiles.Status(700, 1400, 699), repo.hubTiles.value["osm"])
        val steps = mutableListOf<Pair<Int, Int>>()
        assertEquals(FieldsteadRepository.CopiedTiles(699, 0), repo.copySavedTiles("osm") { d, t -> steps += d to t })
        assertEquals(699 to 699, steps.last())
        assertEquals(0, repo.hubTiles.value["osm"]!!.missing)
        assertArrayEquals("what was here stays", byteArrayOf(7), dir.resolve("10/0/0.tile").readBytes())
        assertTrue(asked.none { it.startsWith("/internet/") })
        assertEquals(0, repo.copySavedTiles("osm") { _, _ -> }.saved)
        repo.clearMapTileCache()
        assertEquals(700, repo.hubTiles.value["osm"]!!.missing)
    }

    @Test
    fun savingAnAreaTakesFromTheHubWhatItHas() = runBlocking {
        for (y in 0 until 30) there["10/6/$y"] = now to byteArrayOf(1)
        repo.refreshHubTiles()
        val steps = mutableListOf<Int>()
        val r = repo.saveMapTiles("osm", (0 until 40).map { Triple(10, 6, it) }) { synchronized(steps) { steps += it } }
        assertEquals(40, r.saved)
        assertEquals(10, asked.count { it.startsWith("/internet/") })
        assertEquals(40, steps.max())
    }
}
