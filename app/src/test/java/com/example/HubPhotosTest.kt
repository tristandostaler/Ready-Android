package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.MemberExtras
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyRecordEntity
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.PhotoChange
import com.example.ui.components.LocalHubPhotos
import com.example.ui.screens.HouseholdScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.InventoryQuickFilter
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/** Photos of supplies and household members: taken offline, uploaded by a sync, and downloaded for offline use. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1000dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HubPhotosTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private lateinit var server: HttpServer

    // A small Hub: records, photos, and what it was sent.
    private val rows = ConcurrentHashMap<String, JSONObject>()
    private val pictures = ConcurrentHashMap<Long, ByteArray>()
    private val sent = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var photoAnswer = 200
    private var nextId = 40L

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
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val path = x.requestURI.path.trim('/').split('/')
                val body = x.requestBody.readBytes()
                val (code, answer) = synchronized(rows) { answer(x.requestMethod, path, body) }
                x.sendResponseHeaders(code, answer.size.toLong())
                x.responseBody.use { it.write(answer) }
            }
            start()
        }
        // Not synced automatically: each test says when.
        prefs.saveServerConnection("http://127.0.0.1:${server.address.port}", "", "", "", false)
    }

    private fun answer(method: String, path: List<String>, body: ByteArray): Pair<Int, ByteArray> {
        fun ok(j: Any) = 200 to j.toString().toByteArray()
        fun store(col: String, id: Long, changes: JSONObject): JSONObject {
            sent += changes.toString()
            val row = rows.getOrPut("$col/$id") { JSONObject().put("id", id).also { if (photoAnswer != 404) it.put("photo_id", JSONObject.NULL) } }
            changes.keys().forEach { if (it != "photo_id" || photoAnswer != 404) row.put(it, changes.get(it)) }
            return row
        }
        return when {
            path == listOf("api", "bootstrap") -> ok(JSONObject().put("rev", "1").put("settings", JSONObject()).put("data", JSONObject().apply {
                ReadyCollections.ALL_SYNCED.forEach { c -> put(c, JSONArray(rows.filterKeys { it.startsWith("$c/") }.values)) }
            }))
            path == listOf("api", "photos") && method == "POST" ->
                if (photoAnswer != 200) photoAnswer to "{}".toByteArray()
                else ok(JSONObject().put("id", (++nextId).also { pictures[it] = body }))
            path.size == 3 && path[1] == "photos" -> pictures[path[2].toLong()]?.let { 200 to it } ?: (404 to "{}".toByteArray())
            path.size == 3 && path[1] == "c" && method == "POST" -> ok(store(path[2], ++nextId, JSONObject(String(body))))
            path.size == 4 && path[1] == "c" && method == "PATCH" -> ok(store(path[2], path[3].toLong(), JSONObject(String(body))))
            else -> 404 to "{}".toByteArray()
        }
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        server.stop(0)
        db.close()
        repo.photos.deleteAll()
    }

    private fun picture(color: Int = Color.RED) = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
    private suspend fun record(col: String) = db.readyRecordDao().getAllForCollection(col).single()
    private suspend fun photoId(col: String) = JSONObject(record(col).payloadJson).let { if (it.isNull("photo_id")) null else it.getLong("photo_id") }
    private suspend fun until(done: suspend () -> Boolean) = withTimeout(10_000) { while (!done()) delay(20) }

    @Test
    fun `a photo taken offline reaches the hub with its new record`() = runBlocking {
        val temp = repo.photos.add(picture())
        assertTrue(temp < 0)
        repo.createRecordOfflineFirst(ReadyCollections.INVENTORY, JSONObject().put("name", "Rice").put("photo_id", temp))
        repo.syncNow().getOrThrow()

        val id = photoId(ReadyCollections.INVENTORY)!!
        assertTrue("the Hub's id", id > 0 && pictures.containsKey(id))
        assertFalse("never a phone id", sent.any { it.contains("\"photo_id\":-") })
        assertEquals(id, rows.values.single().getLong("photo_id"))
        assertTrue(repo.photos.file(id)!!.isFile)
        assertEquals("an editor still open finds it", repo.photos.file(id), repo.photos.file(temp))
        assertTrue(db.pendingMutationDao().getAllOrdered().isEmpty())
        assertFalse(db.recordHistoryDao().getRecent().any { it.afterJson.contains("\"photo_id\":-") })
    }

    @Test
    fun `a photo the hub refuses waits with its record, and nothing else does`() = runBlocking {
        photoAnswer = 500
        repo.createRecordOfflineFirst(ReadyCollections.INVENTORY, JSONObject().put("name", "Rice").put("photo_id", repo.photos.add(picture())))
        repo.createRecordOfflineFirst(ReadyCollections.TASKS, JSONObject().put("title", "Rotate water"))
        repo.syncNow().getOrThrow()
        assertEquals(listOf("tasks"), rows.keys.map { it.substringBefore('/') })
        assertEquals(1, db.pendingMutationDao().getAllOrdered().size)
        assertTrue(repo.photos.file(photoId(ReadyCollections.INVENTORY)) != null)

        photoAnswer = 200
        repo.syncNow().getOrThrow()
        assertTrue(photoId(ReadyCollections.INVENTORY)!! > 0)
        assertEquals(2, rows.size)
    }

    @Test
    fun `an older hub gets the record, and the photo once it is updated`() = runBlocking {
        photoAnswer = 404
        val temp = repo.photos.add(picture())
        repo.createRecordOfflineFirst(ReadyCollections.INVENTORY, JSONObject().put("name", "Rice").put("photo_id", temp))
        repo.syncNow().getOrThrow()
        assertEquals(1, rows.size)
        assertEquals("kept on the phone", temp, photoId(ReadyCollections.INVENTORY))
        assertTrue(db.pendingMutationDao().getAllOrdered().isEmpty())

        photoAnswer = 200
        rows.values.single().put("photo_id", JSONObject.NULL)
        repo.syncNow().getOrThrow()
        repo.syncNow().getOrThrow()
        assertEquals(photoId(ReadyCollections.INVENTORY), rows.values.single().getLong("photo_id"))
        assertTrue(pictures.isNotEmpty())
    }

    @Test
    fun `photos added elsewhere download, and unused ones go`() = runBlocking {
        val jpeg = repo.photos.add(picture(Color.BLUE)).let { repo.photos.file(it)!!.readBytes() }
        pictures[7L] = jpeg
        rows["members/3"] = JSONObject("""{"id":3,"name":"Sam","kind":"adult","photo_id":7}""")
        repo.syncNow().getOrThrow()
        until { repo.photos.file(7L) != null }
        assertTrue(repo.photos.file(7L)!!.readBytes().contentEquals(jpeg))

        rows["members/3"]!!.put("photo_id", JSONObject.NULL)
        repo.syncNow().getOrThrow()
        until { repo.photos.file(7L) == null }
    }

    @Test
    fun `a photo whose file is lost is dropped from the record`() = runBlocking {
        repo.createRecordOfflineFirst(ReadyCollections.INVENTORY, JSONObject().put("name", "Rice").put("photo_id", -1700000000000L))
        repo.syncNow().getOrThrow()
        assertNull(photoId(ReadyCollections.INVENTORY))
        assertEquals(1, rows.size)
    }

    @Test
    fun `an open photo of a member replaces the one in the vault`() {
        assertEquals("""{"photo_id":-5,"photo_vault_id":null}""", MemberExtras(photo = PhotoChange(-5)).toJson().let { j -> JSONObject().put("photo_id", j.get("photo_id")).put("photo_vault_id", j.get("photo_vault_id")) }.toString())
        assertFalse("untouched, so not sent", MemberExtras().toJson().has("photo_id"))
        assertFalse("removing the open one leaves the vault alone", MemberExtras(photo = PhotoChange(null)).toJson().has("photo_vault_id"))
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `the household shows photos and can remove one`() {
        val id = runBlocking { repo.photos.add(picture(Color.GREEN)) }
        var saved: MemberExtras? = null
        val sam = ReadyMember(1, "Sam", "adult", "", "", "", "", false, photoId = id)
        val alex = ReadyMember(2, "Alex", "adult", "", "", "", "", false, hasVaultPhoto = true)
        compose.setContent {
            FieldsteadTheme {
                CompositionLocalProvider(LocalHubPhotos provides repo.photos) {
                    HouseholdScreen(
                        members = listOf(sam, alex), medications = emptyList(), onBack = {}, onCreateMember = { _, _, _, _, _, _, _ -> },
                        onUpdateMember = { _, _, _, _, _, _, _, extras -> saved = extras }, onDeleteMember = {},
                        onCreateMedication = { _, _, _, _, _, _, _, _ -> }, onUpdateMedication = { _, _, _, _, _, _, _, _, _ -> },
                        onUpdateMedQty = { _, _ -> }, onDeleteMedication = {}
                    )
                }
            }
        }
        @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
        compose.waitUntilAtLeastOneExists(hasContentDescription("Photo of Sam"), 5_000)
        saveScreen(compose, "household")
        compose.onNodeWithTag("member_edit_1").performClick()
        compose.onNodeWithText("Remove photo").performScrollTo()
        saveScreen(compose, "member_editor")
        compose.onNodeWithText("Remove photo").performClick()
        compose.onNodeWithText("Save").performClick()
        assertEquals(PhotoChange(null), saved?.photo)

        compose.onNodeWithTag("member_edit_2").performClick()
        compose.onNodeWithText("Open the vault").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun `a supply shows its photo, and one that is not on this phone yet`() {
        val id = runBlocking { repo.photos.add(picture(Color.GREEN)) }
        val items = listOf("""{"name":"Rice","category":"Food","qty":4,"photo_id":$id}""", """{"name":"Beans","category":"Food","qty":4,"photo_id":99}""")
            .mapIndexed { i, j -> ReadyInventoryItem.fromRecord(ReadyRecordEntity("inventory", i + 1L, j)) }
        compose.setContent {
            FieldsteadTheme {
                CompositionLocalProvider(LocalHubPhotos provides repo.photos) {
                    InventoryScreen(
                        items = items, categories = listOf("Food"), quickFilter = InventoryQuickFilter.ALL, onQuickFilterChange = {},
                        onAdjustQuantity = { _, _ -> }, onSaveItem = { _, _ -> }, onDeleteItem = {}
                    )
                }
            }
        }
        @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
        compose.waitUntilAtLeastOneExists(hasContentDescription("Photo of Rice"), 5_000)
        saveScreen(compose, "supplies")
    }
}
