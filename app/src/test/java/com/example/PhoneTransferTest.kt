package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.LocalMap
import com.example.data.local.LocalMapStore
import com.example.data.local.PhoneDataFile
import com.example.data.local.ReminderSettings
import com.example.data.local.ThemePreferences
import com.example.data.model.AiChatEntity
import com.example.data.model.AiMessageEntity
import com.example.data.model.ReadyCollections
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.PhoneTransfer
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import kotlin.random.Random

/** Moving what only the phone has to another install of the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhoneTransferTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = ThemePreferences(context)
    private val saved = File(context.cacheDir, "move.ready-phone")
    private lateinit var db: FieldsteadDatabase
    private lateinit var repo: FieldsteadRepository
    private var hub: HttpServer? = null
    private val none: (String, Float) -> Unit = { _, _ -> }

    @Before
    fun setUp() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        open()
    }

    private fun open() {
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
    }

    /** As after uninstalling and installing the app. */
    private fun reinstall() {
        db.close()
        context.filesDir.listFiles().orEmpty().filter { it.name != "datastore" }.forEach { it.deleteRecursively() }
        context.getSharedPreferences("road_colors", 0).edit().clear().commit()
        runBlocking {
            prefs.disconnectServer()
            prefs.saveReminderSettings(ReminderSettings())
            prefs.setDefaultMap("")
        }
        open()
    }

    @After
    fun tearDown() {
        reinstall()
        db.close()
        hub?.stop(0)
        saved.delete()
    }

    private fun file(name: String, bytes: ByteArray, modified: Long = 1_700_000_000_000) =
        File(context.filesDir, name).apply { parentFile!!.mkdirs(); writeBytes(bytes); setLastModified(modified) }

    private fun bytes(name: String) = File(context.filesDir, name).readBytes()

    @Test
    fun everythingOnlyThePhoneHasMoves() = runBlocking {
        repo.ensureSeeded()
        val map = Random(1).nextBytes(900_000) // spans several encrypted chunks
        file("local_maps/123.mbtiles", map)
        LocalMapStore(context).adopt(listOf(LocalMap(123, "Trails", "123.mbtiles", "png", 1, 14, null, null, null, null, null)))
        val tile = Random(2).nextBytes(5_000)
        file("map_tiles/osm-v2/12/1/2.tile", tile)
        file("map_tiles/hub3/9/4/5.tile", ByteArray(0)) // "no tile here"
        file("map_tiles/osm/1/1/1.tile", tile) // thrown away by the app
        file("map_tiles/osm-v2/12/1/3.tile.part", tile)
        file("hub_files/map_4.pdf", tile)
        file("hub_files/manual_9.pdf", tile) // downloads again from the Hub
        file("hub_files/photo_9.jpg", tile) // so does this
        file("hub_files/photo_-1700000000000.jpg", tile) // not on a Hub yet
        repo.addDocumentAttachment(7, "Passport", "image/jpeg", tile).getOrThrow()
        val chat = db.readyAiDao().insertChat(AiChatEntity(title = "Water", updatedAtMillis = 5))
        db.readyAiDao().insertMessage(AiMessageEntity(chatId = chat, role = "user", content = "How much?"))
        val guide = repo.allGuides.first().first().id
        repo.toggleGuideBookmark(guide, false)
        repo.createRecordOfflineFirst(ReadyCollections.WAYPOINTS, JSONObject().put("name", "SECRET-GATE"), recordHistory = false)
        repo.createRecordOfflineFirst(ReadyCollections.WAYPOINTS, JSONObject().put("name", "Undoable"))
        context.getSharedPreferences("road_colors", 0).edit().putString("local123", "1,2").commit()
        prefs.setDefaultMap("local123")
        prefs.saveReminderSettings(ReminderSettings(enabled = false, intervalHours = 48))
        prefs.saveServerConnection("http://hub.invalid", "HUB-PASSCODE", "X-Key", "HEADER-SECRET", false)

        val out = repo.phoneTransfer.export(Uri.fromFile(saved), "correct horse", none)
        assertEquals(listOf(2, 2, 1, 1), listOf(out.maps, out.tiles, out.attachments, out.chats))
        assertEquals(emptyList<String>(), out.skipped)
        val names = mutableListOf<String>()
        var json = ""
        PhoneDataFile.read(saved.inputStream(), "correct horse") { e -> names += e.name; if (e.name == "data.json") json = String(e.bytes()) }
        assertEquals(listOf("hub_files/photo_-1700000000000.jpg"), names.filter { "photo" in it })
        assertTrue(names.none { it.contains("manual") || it.contains("osm/") || it.endsWith(".part") })
        listOf("SECRET-GATE", "HUB-PASSCODE", "HEADER-SECRET", "hub.invalid").forEach { assertFalse(it, json.contains(it)) }

        reinstall()
        repeat(2) { // a second import adds nothing twice
            val got = repo.importPhoneData(Uri.fromFile(saved), "correct horse", none)
            assertEquals(out, got)
        }
        assertArrayEquals(map, bytes("local_maps/123.mbtiles"))
        assertEquals(listOf("local123" to "Trails"), repo.localMaps.value.map { it.sourceKey to it.name })
        assertArrayEquals(tile, bytes("map_tiles/osm-v2/12/1/2.tile"))
        assertEquals(1_700_000_000_000, File(context.filesDir, "map_tiles/osm-v2/12/1/2.tile").lastModified())
        assertEquals(0, bytes("map_tiles/hub3/9/4/5.tile").size)
        assertArrayEquals(tile, bytes("hub_files/map_4.pdf"))
        assertArrayEquals(tile, bytes("hub_files/photo_-1700000000000.jpg"))
        val attachment = repo.documentAttachments.first().single()
        assertEquals(7L to "Passport", attachment.documentId to attachment.displayName)
        assertArrayEquals(tile, repo.getDocumentAttachmentFile(attachment).readBytes())
        assertEquals("How much?", repo.observeAiMessages(repo.aiChats.first().single().id).first().single().content)
        assertTrue(repo.allGuides.first().first { it.id == guide }.isBookmarked)
        assertEquals(listOf("Undoable"), repo.recordHistory.first().map { it.recordTitle })
        assertEquals("1,2", context.getSharedPreferences("road_colors", 0).getString("local123", null))
        assertEquals("local123", prefs.defaultMap.first())
        assertEquals(48, prefs.getReminderSettingsSnapshot().intervalHours)
        assertFalse(repo.waypoints.first().any { it.name == "SECRET-GATE" })
    }

    @Test
    fun theLibraryMovesToo() = runBlocking {
        val lib = repo.library
        val wiki = lib.import(Uri.fromFile(File(javaClass.getResource("/library/sample.zim")!!.toURI())), false)
        val note = lib.import(Uri.fromFile(File(context.cacheDir, "well.txt").apply { writeText("The pump needs priming") }), false)
        lib.update(wiki.id, "Our wiki", "Survival")
        val out = repo.phoneTransfer.export(Uri.fromFile(saved), "correct horse", none)
        assertEquals(2, out.library)
        listOf(wiki, note).forEach { lib.delete(it.id) }
        repeat(2) { repo.importPhoneData(Uri.fromFile(saved), "correct horse", none) }
        val got = lib.items.value.associateBy { it.kind }
        assertEquals("nothing twice", 2, lib.items.value.size)
        assertEquals("Our wiki" to "Survival", got["zim"]!!.let { it.title to it.category })
        assertTrue(lib.fileOf(got["zim"]!!).isFile)
        assertEquals(listOf(got["text"]!!.key), lib.search("priming").map { it.key })
    }

    @Test
    fun aNewerTileIsKept() = runBlocking {
        file("map_tiles/osm-v2/1/1/1.tile", byteArrayOf(1), modified = 1_000_000)
        repo.phoneTransfer.export(Uri.fromFile(saved), "correct horse", none)
        file("map_tiles/osm-v2/1/1/1.tile", byteArrayOf(2), modified = 2_000_000)
        repo.importPhoneData(Uri.fromFile(saved), "correct horse", none)
        assertArrayEquals(byteArrayOf(2), bytes("map_tiles/osm-v2/1/1/1.tile"))
    }

    @Test
    fun aBadFileIsRefused() {
        val chunk = 256 * 1024
        val good = ByteArrayOutputStream().also { o ->
            PhoneDataFile.Writer(o, "correct horse", rounds = 10_000).apply { entry("a", Random(3).nextBytes(3 * chunk)); finish() }
        }.toByteArray()
        fun open(b: ByteArray, password: String = "correct horse") = PhoneDataFile.read(ByteArrayInputStream(b), password) {}
        assertEquals(1, open(good))
        fun refused(what: String, b: ByteArray, password: String = "correct horse") {
            try { open(b, password) } catch (e: PhoneDataFile.BadFile) { return }
            fail("$what was accepted")
        }
        val header = 36
        val sealed = chunk + 16
        refused("wrong password", good, "wrong horse")
        refused("changed byte", good.clone().also { it[good.size / 2] = (it[good.size / 2] + 1).toByte() })
        refused("changed header", good.clone().also { it[20] = (it[20] + 1).toByte() })
        refused("cut short", good.copyOf(good.size - 1))
        refused("cut between chunks", good.copyOf(header + sealed))
        refused("chunks swapped", good.copyOfRange(0, header) + good.copyOfRange(header + sealed, header + 2 * sealed) +
            good.copyOfRange(header, header + sealed) + good.copyOfRange(header + 2 * sealed, good.size))
        refused("something added", good + byteArrayOf(1))
        refused("another file", "{\"app\":\"Ready\"}".toByteArray())
        refused("an empty file", ByteArray(0))
    }

    @Test
    fun everyLengthRoundTrips() {
        val chunk = 256 * 1024
        for (size in listOf(0, 1, chunk - 30, chunk - 25, chunk - 24, chunk - 20, chunk, 2 * chunk)) {
            val data = Random(size).nextBytes(size)
            val o = ByteArrayOutputStream()
            PhoneDataFile.Writer(o, "correct horse", rounds = 10_000).apply { entry("a", data); finish() }
            PhoneDataFile.read(ByteArrayInputStream(o.toByteArray()), "correct horse") { assertArrayEquals(data, it.bytes()) }
        }
    }

    @Test
    fun filesOnlyGoWhereTheyBelong() {
        assertTrue(PhoneTransfer.allowed("map_tiles/osm-v2/12/1/2.tile"))
        assertTrue(PhoneTransfer.allowed("doc_vault/doc_-3_1a2b3c4d.jpg"))
        listOf("map_tiles/../x/1/1/1.tile", "../databases/fieldstead_offline.db", "doc_vault/../a.jpg", "/etc/hosts", "datastore/fieldstead_prefs.preferences_pb")
            .forEach { assertFalse(it, PhoneTransfer.allowed(it)) }
    }

    /** The Hub answers with [rows] and gives new records the id 70. */
    private fun startHub(rows: () -> JSONObject) {
        hub?.stop(0)
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val sent = x.requestBody.readBytes()
                val body = when {
                    x.requestURI.path == "/api/bootstrap" -> JSONObject().put("rev", "1").put("settings", JSONObject()).put("data", rows())
                    x.requestMethod == "POST" && sent.isNotEmpty() -> JSONObject(String(sent)).put("id", 70)
                    else -> JSONObject()
                }.toString().toByteArray()
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        runBlocking { prefs.saveServerConnection("http://127.0.0.1:${hub!!.address.port}", "", "", "", false) }
    }

    private suspend fun supply() = JSONObject(db.readyRecordDao().getByKey(ReadyCollections.INVENTORY, 1)!!.payloadJson)

    @Test
    fun fieldsTheHubDoesNotKeepComeBackWithTheirRecords() = runBlocking {
        val rows = { JSONObject().put("inventory", JSONArray().put(JSONObject().put("id", 1).put("name", "Rice"))) }
        startHub(rows)
        repo.syncNow().getOrThrow()
        val rec = db.readyRecordDao().getByKey(ReadyCollections.INVENTORY, 1)!!
        db.readyRecordDao().upsert(rec.copy(payloadJson = JSONObject(rec.payloadJson).put("barcode", "0123").toString()))
        repo.syncNow().getOrThrow()
        repo.phoneTransfer.export(Uri.fromFile(saved), "correct horse", none)

        reinstall()
        repo.importPhoneData(Uri.fromFile(saved), "correct horse", none) // over the starter data
        startHub(rows)
        repo.syncNow(isInitialConnect = true).getOrThrow()
        assertEquals("Rice", supply().getString("name"))
        assertEquals("0123", supply().getString("barcode"))
        repo.syncNow().getOrThrow()
        assertEquals("0123", supply().getString("barcode"))
    }

    @Test
    fun anAttachmentFollowsItsDocumentToTheHub() = runBlocking {
        startHub { JSONObject().put("documents", JSONArray().put(JSONObject().put("id", 70).put("name", "Passport"))) }
        val id = repo.createRecordOfflineFirst(ReadyCollections.DOCUMENTS, JSONObject().put("name", "Passport"))
        assertTrue(id < 0)
        repo.addDocumentAttachment(id, "Scan", "image/jpeg", byteArrayOf(1)).getOrThrow()
        assertEquals(1, repo.phoneTransfer.summary().unsynced)
        repo.syncNow().getOrThrow()
        assertEquals(70L, repo.documentAttachments.first().single().documentId)
        assertEquals(0, repo.phoneTransfer.summary().unsynced)
        assertNull(db.readyRecordDao().getByKey(ReadyCollections.DOCUMENTS, id))
    }
}
