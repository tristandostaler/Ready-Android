package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyManual
import com.example.data.model.ReadyRecordEntity
import com.example.data.repository.FieldsteadRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Opening Hub files after Home Assistant has forgotten the saved ingress session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HubSessionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private lateinit var ha: HttpServer
    private val pool = Executors.newCachedThreadPool()
    private val sessionsMade = AtomicInteger()
    @Volatile private var signInWorks = true

    @Before
    fun setUp() = runBlocking {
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
        ha = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = pool
            createContext("/") { x ->
                val path = x.requestURI.path
                val cookie = x.requestHeaders.getFirst("Cookie").orEmpty()
                val (code, body) = when {
                    path == "/api/hassio/ingress/session" && signInWorks ->
                        200 to """{"data":{"session":"fresh${sessionsMade.incrementAndGet()}"}}"""
                    path == "/api/hassio/ingress/session" -> { sessionsMade.incrementAndGet(); 401 to "{}" }
                    path.startsWith("$INGRESS/") && !cookie.contains("ingress_session=fresh") -> 401 to "401: Unauthorized"
                    path.endsWith("/file") -> 200 to "%PDF-1.4 $path"
                    else -> 404 to "{}"
                }
                val bytes = body.toByteArray()
                x.sendResponseHeaders(code, bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        connect()
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        ha.stop(0)
        pool.shutdownNow()
        db.close()
    }

    private suspend fun connect() {
        prefs.saveHomeAssistantConnection(
            "http://127.0.0.1:${ha.address.port}", accessToken = "token", refreshToken = "", tokenExpiresAtMillis = 0L,
            addonSlug = "", addonName = "Ready", ingressPath = INGRESS, ingressSession = "expired", passcode = "",
            autoSyncOnReconnect = false
        )
    }

    private fun manual(id: Long) = ReadyManual.fromRecord(
        ReadyRecordEntity(ReadyCollections.MANUALS, id, """{"id":$id,"name":"Generator","file_id":${id + 9000}}""")
    )

    @Test
    fun manualsOpenAfterTheSessionExpired() = runBlocking {
        val files = (1L..4L).map { id -> async { repo.openManualFile(manual(id)).getOrThrow() } }.awaitAll()
        assertTrue(files.all { it.readText().startsWith("%PDF") })
        assertEquals("one new session for all of them", 1, sessionsMade.get())
        assertEquals("fresh1", prefs.getServerConfigSnapshot().haIngressSession)
    }

    @Test
    fun aRefusedSignInIsReportedAndNotRepeated() = runBlocking {
        signInWorks = false
        repeat(3) { assertTrue(repo.openManualFile(manual(20L + it)).isFailure) }
        assertEquals(1, sessionsMade.get())
    }

    private companion object {
        const val INGRESS = "/api/hassio_ingress/abc123"
    }
}
