package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyRecordEntity
import com.example.data.repository.FieldsteadRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** The Hub's document vault on the phone, and saving every manual for offline use. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HubVaultTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val storeDir = File(context.noBackupFilesDir, "vault")
    private val openedDir = File(context.cacheDir, "vault_open")
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var hub: HttpServer
    private var hubPassword = "first password"
    private var token = "token-1"
    private val unlockTries = AtomicInteger()
    private val passcodeLogins = AtomicInteger()
    private val sessionsMade = AtomicInteger()
    private val content = ConcurrentHashMap(mapOf(1L to "passport".repeat(100_000), 2L to "will"))
    private val updated = ConcurrentHashMap(mapOf(1L to "2026-01-01", 2L to "2026-01-01"))
    private val fetched = ConcurrentHashMap<String, Int>()
    private var cutShort = false

    @Before
    fun setUp() = runBlocking {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        prefs = ThemePreferences(context)
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val path = x.requestURI.path.removePrefix(INGRESS)
                val body = x.requestBody.readBytes().decodeToString()
                val open = x.requestHeaders.getFirst("x-vault-token") == token
                fetched.merge(path, 1, Int::plus)
                val locked = 401 to """{"error":"Unlock the vault with its password first","code":"VAULT_LOCKED"}"""
                val (code, answer) = when {
                    path == "/api/session" -> { passcodeLogins.incrementAndGet(); x.responseHeaders.add("Set-Cookie", "ready_session=s"); 200 to "{}" }
                    path == "/api/hassio/ingress/session" -> 200 to """{"data":{"session":"n${sessionsMade.incrementAndGet()}"}}"""
                    path == "/api/vault/unlock" -> {
                        unlockTries.incrementAndGet()
                        if (JSONObject(body).getString("password") == hubPassword) 200 to """{"token":"$token"}"""
                        else 401 to """{"error":"Wrong vault password","code":"VAULT_PASSWORD"}"""
                    }
                    path == "/api/vault/files" -> if (!open) locked else 200 to JSONArray(content.keys.sorted().map { id ->
                        JSONObject().put("id", id).put("name", if (id == 1L) "Passport.txt" else "Will.txt").put("mime", "text/plain")
                            .put("path", JSONObject.NULL).put("size", content[id]!!.length).put("document_ids", JSONArray(listOf(5)))
                            .put("created_at", "2025-0$id-01").put("updated_at", updated[id])
                    }).toString()
                    path.startsWith("/api/vault/files/") -> if (!open) locked else 200 to content[path.substringAfterLast('/').toLong()]!!
                    path == "/api/manuals/3/file" -> 404 to """{"error":"File missing"}"""
                    path.endsWith("/file") -> 200 to "%PDF-1.4 $path"
                    else -> 200 to "{}"
                }
                val bytes = answer.toByteArray()
                x.sendResponseHeaders(code, bytes.size.toLong())
                if (cutShort && path.startsWith("/api/vault/files/")) { x.responseBody.write(bytes, 0, bytes.size / 2); x.close() }
                else x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        prefs.saveServerConnection(url(), "passcode", "", "", false)
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        hub.stop(0)
        db.close()
    }

    private fun url() = "http://127.0.0.1:${hub.address.port}"

    /** As after a restart of the app: nothing is left in memory. */
    private fun repo() = FieldsteadRepository(
        context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
        db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
    )

    private fun vault() = repo().vault
    private fun stored() = storeDir.listFiles().orEmpty().toList()

    @Test
    fun keptFilesOpenWithoutTheHubAndAreEncrypted() = runBlocking {
        vault().apply {
            unlock(hubPassword).getOrThrow()
            assertEquals(listOf("Passport.txt", "Will.txt"), state.value.files.map { it.name })
            keep(state.value.files).getOrThrow()
            assertTrue(state.value.files.all { it.saved })
        }
        assertEquals("key, list and two files", 4, stored().size)
        stored().forEach { f ->
            val raw = f.readBytes().decodeToString()
            listOf("passport", "Passport", "will", "Will", hubPassword).forEach { assertFalse("${f.name} shows $it", raw.contains(it)) }
        }
        hub.stop(0)

        val v = vault()
        v.start()
        assertEquals(2, v.state.value.savedCount)
        assertTrue("wrong password", v.unlock("not the password").isFailure)
        assertFalse(v.state.value.unlocked)
        v.unlock(hubPassword).getOrThrow()
        assertFalse(v.state.value.withHub)
        val file = v.open(v.state.value.files.first()).getOrThrow()
        assertEquals(content[1L], file.readText())

        v.lock()
        assertFalse("no readable copy is left", file.exists() || openedDir.exists())
        assertTrue(v.state.value.files.isEmpty())
        assertTrue(v.open(com.example.data.local.VaultFile(1, "Passport.txt", "", "", 1, emptyList(), "", "")).isFailure)
    }

    @Test
    fun aWrongPasswordIsSentOnce() = runBlocking {
        assertEquals("Wrong vault password", vault().unlock("wrong").exceptionOrNull()?.message)
        assertEquals(1, unlockTries.get())
        assertEquals("the passcode was not the problem", 0, passcodeLogins.get())

        prefs.saveHomeAssistantConnection(url(), "t", "", 0L, "", "Ready", INGRESS, "session", "passcode", false)
        assertTrue(vault().unlock("wrong").isFailure)
        assertEquals(2, unlockTries.get())
        assertEquals("nor was the Home Assistant session", 0, sessionsMade.get())
    }

    @Test
    fun anInterruptedDownloadKeepsTheEarlierCopy() = runBlocking {
        val v = vault()
        v.unlock(hubPassword).getOrThrow()
        fun passport() = v.state.value.files.first { it.id == 1L }
        v.keep(listOf(passport())).getOrThrow()
        content[1L] = "renewed".repeat(100_000)
        updated[1L] = "2026-06-01"
        v.reload().getOrThrow()
        assertTrue(passport().outdated)

        cutShort = true
        assertTrue(v.keep(listOf(passport())).isFailure)
        assertTrue(v.open(passport()).isFailure)
        assertTrue("still the earlier one", passport().saved && passport().outdated)
        assertTrue(stored().none { it.name.endsWith(".part") } && openedDir.listFiles().orEmpty().isEmpty())

        cutShort = false
        v.keep(listOf(passport())).getOrThrow()
        assertFalse(passport().outdated)
        hub.stop(0)
        val offline = vault().apply { unlock(hubPassword).getOrThrow() }
        assertEquals(content[1L], offline.open(offline.state.value.files.single()).getOrThrow().readText())
    }

    @Test
    fun copiesFollowAChangedPassword() = runBlocking {
        vault().apply { unlock(hubPassword).getOrThrow(); keep(state.value.files).getOrThrow() }
        hubPassword = "second password"

        val v = vault()
        v.unlock("second password").getOrThrow()
        assertTrue(v.state.value.earlierPassword)
        assertFalse(v.state.value.canSave)
        assertEquals("nothing is thrown away", 2, v.state.value.savedCount)
        assertTrue(v.carryOver("a guess").isFailure)
        v.carryOver("first password").getOrThrow()
        assertTrue(v.state.value.files.all { it.saved } && v.state.value.canSave && !v.state.value.earlierPassword)

        hub.stop(0)
        assertTrue(vault().unlock("first password").isFailure)
        assertEquals(2, vault().apply { unlock("second password").getOrThrow() }.state.value.files.size)
    }

    @Test
    fun aFileGoneFromTheHubStaysUntilRemoved() = runBlocking {
        val v = vault()
        v.unlock(hubPassword).getOrThrow()
        v.keep(v.state.value.files).getOrThrow()
        content.remove(2L)
        v.reload().getOrThrow()
        val will = v.state.value.files.first { it.id == 2L }
        assertTrue(will.saved && !will.onHub)
        assertEquals("will", v.open(will).getOrThrow().readText())
        v.forget(will).getOrThrow()
        assertEquals(listOf(1L), v.state.value.files.map { it.id })
        assertEquals(1, v.state.value.savedCount)
    }

    @Test
    fun theHubLockingItsVaultLocksThePhoneToo() = runBlocking {
        val v = vault()
        v.unlock(hubPassword).getOrThrow()
        token = "token-2"
        assertTrue(v.reload().isFailure)
        assertFalse(v.state.value.unlocked)
    }

    @Test
    fun everyManualAndReceiptIsSavedOnce() = runBlocking {
        fun row(collection: String, id: Long, file: Long?) =
            ReadyRecordEntity(collection, id, JSONObject().put("id", id).put("name", "File $id").put("file_id", file ?: JSONObject.NULL).toString())
        File(context.filesDir, "hub_files").deleteRecursively()
        db.readyRecordDao().upsertAll(
            listOf(
                row(ReadyCollections.MANUALS, 1, 101), row(ReadyCollections.MANUALS, 2, 102), row(ReadyCollections.MANUALS, 3, 103),
                row(ReadyCollections.MANUALS, 4, null), row(ReadyCollections.EQUIPMENT_DOCS, 7, 107)
            )
        )
        val r = repo()
        val seen = mutableListOf<Int>()
        val first = r.saveAllHubFiles(emptyMap()) { seen += it.done; assertEquals(4, it.total) }.getOrThrow()
        assertEquals("the one the Hub lost is skipped", FieldsteadRepository.HubFilesResult(saved = 3, failed = 1), first)
        assertEquals(listOf(0, 1, 2, 3), seen)
        assertEquals(setOf("manual_101", "manual_102", "doc_107"), r.savedHubFiles())

        r.saveAllHubFiles(emptyMap()) {}.getOrThrow()
        assertEquals("not downloaded again", 1, fetched["/api/manuals/1/file"])

        hub.stop(0)
        assertTrue("a lost connection is reported", r.saveAllHubFiles(emptyMap()) {}.isFailure)
        assertTrue(r.openManualFile(com.example.data.model.ReadyManual.fromRecord(row(ReadyCollections.MANUALS, 2, 102))).isSuccess)
    }

    private companion object {
        const val INGRESS = "/api/hassio_ingress/abc123"
    }
}
