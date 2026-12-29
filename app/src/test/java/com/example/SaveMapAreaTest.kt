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
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** "Save this area offline" downloads many tiles at once and says how many it got. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SaveMapAreaTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private lateinit var hub: HttpServer
    private val threads: ExecutorService = Executors.newCachedThreadPool()

    @Before
    fun setUp() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        prefs = ThemePreferences(context)
        repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs,
            apiClient = ReadyApiClient { "http://127.0.0.1:${hub.address.port}/" + it.substringAfter("//") }
        )
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = threads }
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        hub.stop(0)
        threads.shutdownNow()
        db.close()
    }

    @Test
    fun twelveAtOnceAndFailuresAreNotCountedAsSaved() = runBlocking {
        val running = AtomicInteger()
        val most = AtomicInteger()
        val twelve = CountDownLatch(12)
        hub.createContext("/") { x ->
            val path = x.requestURI.path
            if (!path.startsWith("/api/maps/1/tiles/")) {
                x.sendResponseHeaders(200, 2)
                x.responseBody.use { it.write("{}".toByteArray()) }
                return@createContext
            }
            val now = running.incrementAndGet()
            most.accumulateAndGet(now) { a, b -> maxOf(a, b) }
            twelve.countDown()
            twelve.await(10, TimeUnit.SECONDS) // the first ones wait until twelve are here
            running.decrementAndGet()
            when (path.substringAfterLast('/')) {
                "3" -> x.sendResponseHeaders(500, -1)
                "4" -> x.sendResponseHeaders(204, -1) // the map has nothing there
                else -> { x.sendResponseHeaders(200, 3); x.responseBody.write(byteArrayOf(1, 2, 3)) }
            }
            x.close()
        }
        hub.start()
        prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "", "", "", true)

        val tiles = (0 until 40).map { Triple(10, 5, it) }
        val steps = mutableListOf<Int>()
        val saved = repo.saveMapTiles("hub1", tiles) { steps += it }.also { assertFalse(it.refused) }.saved

        assertEquals(12, most.get())
        assertEquals(39, saved)
        assertEquals((1..40).toList(), steps)
        assertFalse(repo.isMapTileCached("hub1", 10, 5, 3))
        assertTrue(repo.isMapTileCached("hub1", 10, 5, 4))
    }

    /** The street map's service: [answer] gets how many tiles were asked for, this one included. */
    private fun streetMap(answer: (Int, com.sun.net.httpserver.HttpExchange) -> Unit): AtomicInteger {
        val asked = AtomicInteger()
        hub.createContext("/") { x -> answer(asked.incrementAndGet(), x); x.close() }
        hub.start()
        context.filesDir.resolve("map_tiles").deleteRecursively()
        return asked
    }
    private fun com.sun.net.httpserver.HttpExchange.tile() { sendResponseHeaders(200, 3); responseBody.write(byteArrayOf(1, 2, 3)) }
    private val street = (0 until 200).map { Triple(10, 6, it) }

    @Test
    fun stopsWhenTheMapServiceKeepsRefusing() = runBlocking {
        val asked = streetMap { n, x ->
            when {
                n <= 50 -> x.tile()
                n % 2 == 0 -> x.sendResponseHeaders(429, -1)
                else -> { x.responseHeaders.add("x-blocked", "yes"); x.tile() } // "Access blocked", as a picture
            }
        }
        val r = repo.saveMapTiles("osm", street) {}
        assertTrue(r.refused)
        assertEquals(50, r.saved)
        assertTrue("asked ${asked.get()}", asked.get() in 70..110) // not all 200: a good tile that arrives late restarts the count, and those under way end
    }

    @Test
    fun goesOnWhenOnlySomeTilesAreRefused() = runBlocking {
        val asked = streetMap { n, x -> if (n % 2 == 0) x.sendResponseHeaders(503, -1) else x.tile() }
        val r = repo.saveMapTiles("osm", street) {}
        assertFalse(r.refused)
        assertEquals(100, r.saved)
        assertEquals(200, asked.get())
    }
}
