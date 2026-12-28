package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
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
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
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
        val saved = repo.saveMapTiles("hub1", tiles) { steps += it }

        assertEquals(12, most.get())
        assertEquals(39, saved)
        assertEquals((1..40).toList(), steps)
        assertFalse(repo.isMapTileCached("hub1", 10, 5, 3))
        assertTrue(repo.isMapTileCached("hub1", 10, 5, 4))
    }
}
