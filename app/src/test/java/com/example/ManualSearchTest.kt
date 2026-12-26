package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyEquipmentDoc
import com.example.data.model.ReadyManual
import com.example.data.model.ReadyRecordEntity
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ManualTexts
import com.example.ui.screens.ManualsScreen
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.net.InetSocketAddress

/** Searching inside manuals, receipts and warranties saved on the phone, with no Hub and with one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ManualSearchTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val files = File(context.filesDir, "hub_files").apply { mkdirs() }
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private var hub: HttpServer? = null

    @Before
    fun setUp() = runBlocking {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).allowMainThreadQueries().build()
        prefs = ThemePreferences(context)
        repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
        record(ReadyCollections.MANUALS, 1, "Honda EU2200i", 11)
        record(ReadyCollections.MANUALS, 2, "Water filter", 12)
        record(ReadyCollections.EQUIPMENT_DOCS, 5, "Generator invoice", 15)
        record(ReadyCollections.EQUIPMENT_DOCS, 6, "Extended warranty", 16, "Warranty")
        record(ReadyCollections.EQUIPMENT_DOCS, 7, "Photo of a till receipt", 17, more = """,\"details\":\"Hardware store, spark plugs, 12.50\"""".replace("\\", ""))
        File(files, "manual_11.pdf").writeBytes(pdf("manual.pdf"))
        File(files, "doc_15.pdf").writeBytes(pdf("protected.pdf"))
        File(files, "doc_16.eml").writeText("From: a@example.com\nTo: b@example.com\nSubject: Your cover\n\nThe engine is covered for five years.")
        File(files, "doc_17.jpg").writeBytes(byteArrayOf(-1, -40, 0, 0))
    }

    @After
    fun tearDown() { runBlocking { prefs.disconnectServer() }; hub?.stop(0); db.close() }

    private fun pdf(name: String) = javaClass.getResource("/pdf/$name")!!.readBytes()
    private suspend fun record(collection: String, id: Long, name: String, file: Long, kind: String = "Receipt", more: String = "") =
        db.readyRecordDao().upsert(ReadyRecordEntity(collection, id, """{"id":$id,"name":"$name","kind":"$kind","file_id":$file$more}"""))
    private fun search(q: String, manual: Long? = null) = runBlocking { repo.searchManuals(q, manual).toList() }
    private fun List<FieldsteadRepository.ManualSearch>.names() = last().hits.map { "${it.manualName} ${it.page}" }.toSet()

    private suspend fun startHub(answer: String, code: Int = 200) {
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x -> val b = if (x.requestURI.path == "/api/manuals/search") answer.toByteArray() else "{}".toByteArray(); x.sendResponseHeaders(code, b.size.toLong()); x.responseBody.use { it.write(b) } }
            start()
        }
        prefs.saveServerConnection("http://127.0.0.1:${hub!!.address.port}", "", "", "", false)
    }

    @Test
    fun findsWhatIsSavedOnThePhone() = runBlocking {
        repo.manualTexts.update()
        assertEquals(setOf("Honda EU2200i 3", "Generator invoice 3"), search("oil change").names())
        assertEquals("an email", setOf("Extended warranty 1"), search("covered years").names())
        assertEquals("a photo is found by the text in its record", setOf("Photo of a till receipt 0"), search("spark plug").names())
        assertEquals("in one manual only", setOf("Honda EU2200i 3"), search("oil", 1).names())
        assertTrue(search("oil", 2).names().isEmpty())
        assertTrue(search("zzzz").names().isEmpty())
        assertTrue(search("oil change").last().hits.first().snippet.contains("**Oil** **change**"))
        assertEquals("none", repo.manualTexts.states.value["doc_17"]!!.status)

        // A file replaced by another one, and one that is gone.
        File(files, "manual_11.pdf").writeBytes(pdf("scan.pdf"))
        File(files, "doc_15.pdf").delete()
        repo.manualTexts.update()
        assertTrue(search("oil change").names().isEmpty())
        assertEquals("scan", repo.manualTexts.states.value["manual_11"]!!.status)
        // Nothing is read twice, also after a restart.
        val again = ManualTexts(context, CoroutineScope(Dispatchers.IO), files)
        assertEquals(repo.manualTexts.states.value, again.states.value)
    }

    @Test
    fun addsWhatOnlyTheHubHas() = runBlocking {
        repo.manualTexts.update()
        startHub("""[{"manual_id":1,"manual":"Honda EU2200i","page":3,"snippet":"twice"},{"manual_id":2,"manual":"Water filter","page":8,"snippet":"**oil** seal"}]""")
        val all = search("oil")
        assertEquals("the phone answers first", setOf("Honda EU2200i 3", "Generator invoice 3"), all.first().hits.map { "${it.manualName} ${it.page}" }.toSet())
        assertEquals(setOf("Honda EU2200i 3", "Generator invoice 3", "Water filter 8"), all.names())
        assertEquals(3, all.last().hits.size)
        assertTrue("an older Hub only knows manuals", !all.last().hubDocs)
    }

    @Test
    fun addsReceiptsOfTheHub() = runBlocking {
        repo.manualTexts.update()
        record(ReadyCollections.EQUIPMENT_DOCS, 8, "Filter invoice", 18)
        record(ReadyCollections.EQUIPMENT_DOCS, 9, "Oil receipt", 19)
        startHub("""{"hits":[{"doc_id":9,"doc":"Oil receipt","page":0,"snippet":"**Oil** receipt"},{"doc_id":15,"doc":"gone","page":1,"snippet":"x"},
            {"doc_id":5,"doc":"Generator invoice","page":3,"snippet":"twice"},{"doc_id":8,"doc":"Filter invoice","page":2,"snippet":"**oil** seal","kind":"pdf"},
            {"doc_id":9,"doc":"Oil receipt","page":1,"snippet":"5 L **oil**","kind":"pdf"},{"manual_id":2,"manual":"Water filter","page":8,"snippet":"**oil** seal"}]}""")
        val last = search("oil").last()
        assertTrue(last.hubDocs)
        assertEquals(listOf("Filter invoice 2", "Generator invoice 3", "Honda EU2200i 3", "Oil receipt 1", "Water filter 8"), last.hits.map { "${it.manualName} ${it.page}" }.sorted())
        assertEquals(8L, last.hits.first { it.manualName == "Filter invoice" }.docId)
    }

    @Test
    fun keepsItsOwnResultsWhenTheHubFails() = runBlocking {
        repo.manualTexts.update()
        startHub("{}", 500)
        val last = search("oil").last()
        assertEquals(2, last.hits.size)
        assertTrue(last.problem != null)
    }

    @Test
    fun theScreenSearchesOffline() {
        runBlocking { repo.manualTexts.update() }
        val rows = runBlocking { db.readyRecordDao().getAllForCollection(ReadyCollections.MANUALS) to db.readyRecordDao().getAllForCollection(ReadyCollections.EQUIPMENT_DOCS) }
        compose.setContent {
            val texts by repo.manualTexts.states.collectAsState()
            FieldsteadTheme {
                ManualsScreen(
                    manuals = rows.first.map(ReadyManual::fromRecord), docs = rows.second.map(ReadyEquipmentDoc::fromRecord), equipment = emptyList(),
                    isOnline = false, hubConnected = true, currency = "CAD", fileStatus = emptyMap(), openManual = { repo.openManualFile(it) }, openDoc = { repo.openEquipmentDocFile(it) },
                    searchManuals = repo::searchManuals, phoneTexts = texts, reading = 0, savedFiles = repo::savedHubFiles, saving = null, onSaveAll = {}, onCancelSaveAll = {},
                    onUploadManual = { _, _ -> }, onUploadDocFile = { _, _, _, _, _, _, _ -> }, onSaveManual = { _: Long, _: JSONObject -> }, onDeleteManual = {}, onSaveDoc = { _, _ -> }, onDeleteDoc = {},
                    onReindexManual = {}, onRefreshStatus = {}, onToast = {}, onBack = {}
                )
            }
        }
        fun wait(text: String) = compose.waitUntil(10_000) { compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("manuals_query").performTextInput("oil change")
        wait("Honda EU2200i · page 3")
        compose.onNodeWithText("🧾 Generator invoice · page 3").assertIsDisplayed()
        wait("Not searched, because not saved on this phone: 1 manual.")
        saveScreen(compose, "manuals_search")
        compose.onNodeWithTag("manuals_query").performTextReplacement("covered years")
        wait("Extended warranty · page 1")
        compose.onNodeWithText("🧾 Extended warranty · page 1").performClick()
        wait("The engine is covered for five years.")
    }
}
