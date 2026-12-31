package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.MutationOp
import com.example.data.model.ReadyCollections
import com.example.data.repository.FieldsteadRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.TreeMap

/** Changes made while a sync runs, numbers that a sync changes, and undo of what was synced. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncEditsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private lateinit var server: HttpServer

    // A small Hub.
    private val rows = TreeMap<String, JSONObject>()
    private val settings = JSONObject().put("household_name", "Home").put("target_days", 14).put("currency", "USD")
    private var nextId = 100L
    /** Done by the user while the Hub works on a change of this kind. */
    private var during: Pair<String, suspend () -> Unit>? = null

    private val lists = ReadyCollections.LISTS
    private val items = ReadyCollections.LIST_ITEMS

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
                val body = x.requestBody.readBytes()
                during?.takeIf { it.first == x.requestMethod }?.let { d -> during = null; runBlocking { d.second() } }
                val (code, answer) = answer(x.requestMethod, x.requestURI.path.trim('/').split('/').drop(1), String(body))
                val out = answer.toString().toByteArray()
                x.sendResponseHeaders(code, out.size.toLong())
                x.responseBody.use { it.write(out) }
            }
            start()
        }
        // Not synced automatically: each test says when.
        prefs.saveServerConnection("http://127.0.0.1:${server.address.port}", "", "", "", false)
    }

    private fun answer(method: String, path: List<String>, body: String): Pair<Int, Any> = when {
        path == listOf("bootstrap") -> 200 to JSONObject().put("rev", "1").put("settings", JSONObject(settings.toString())).put("data", JSONObject().apply {
            ReadyCollections.ALL_SYNCED.forEach { c -> put(c, JSONArray(rows.filterKeys { it.startsWith("$c/") }.values.toList())) }
        })
        path == listOf("settings") && method == "PATCH" -> 200 to settings.apply { JSONObject(body).let { b -> b.keys().forEach { put(it, b.get(it)) } } }
        path.size == 2 && path[0] == "c" && method == "POST" -> JSONObject(body).put("id", ++nextId).let { rows["${path[1]}/$nextId"] = it; 200 to it }
        path.size == 3 && path[0] == "c" -> {
            val key = "${path[1]}/${path[2]}"
            val row = rows[key]
            when {
                row == null -> 404 to JSONObject()
                method == "DELETE" -> {
                    rows.remove(key)
                    if (path[1] == lists) rows.entries.removeIf { it.key.startsWith("$items/") && it.value.optString("list_id") == path[2] }
                    200 to JSONObject()
                }
                else -> 200 to row.apply { JSONObject(body).let { b -> b.keys().forEach { put(it, b.get(it)) } } }
            }
        }
        else -> 404 to JSONObject()
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        server.stop(0)
        db.close()
    }

    private suspend fun add(col: String, vararg fields: Pair<String, Any>) = repo.createRecordOfflineFirst(col, JSONObject(fields.toMap()))
    private suspend fun patch(col: String, id: Long, vararg fields: Pair<String, Any>) = repo.patchRecordOfflineFirst(col, id, JSONObject(fields.toMap()))
    private suspend fun sync() = repo.syncNow().getOrThrow()
    private suspend fun here(col: String) = db.readyRecordDao().getAllForCollection(col).filter { !it.isDeleted }.map { JSONObject(it.payloadJson).put("id", it.recordId) }
    private fun hub(col: String) = rows.filterKeys { it.startsWith("$col/") }.values.toList()
    private suspend fun allSent() {
        assertEquals("nothing waits", emptyList<Any>(), db.pendingMutationDao().getAllOrdered())
        assertEquals("no conflicts", emptyList<Any>(), db.syncConflictDao().getAll())
    }

    /** Android says for a moment that there is no network, as it does to an app in the background, and never that the same one is back. */
    @Test
    fun syncsAgainAfterAMomentWithoutNetwork() = runBlocking {
        val cm = shadowOf(context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager)
        val network = (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).activeNetwork!!
        assertTrue(repo.syncNow().isSuccess)
        cm.setDefaultNetworkActive(false)
        cm.networkCallbacks.forEach { it.onLost(network) }
        assertFalse(repo.isNetworkOnline.value)
        assertTrue(repo.syncNow().isFailure)
        // Robolectric would tell the callbacks.
        cm.networkCallbacks.toList().forEach { (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) }
        cm.setDefaultNetworkActive(true)
        assertTrue(repo.syncNow().isSuccess)
        assertTrue(repo.isNetworkOnline.value)
    }

    @Test
    fun `a change made while the hub takes a new record is kept and sent`() = runBlocking {
        val id = add("tasks", "title" to "Fill the tank", "notes" to "")
        during = "POST" to { patch("tasks", id, "notes" to "20 litres") }
        sync()
        assertEquals("20 litres", here("tasks").single().getString("notes"))
        assertEquals("", hub("tasks").single().getString("notes"))
        sync()
        assertEquals("20 litres", hub("tasks").single().getString("notes"))
        assertEquals("Fill the tank", here("tasks").single().getString("title"))
        allSent()
    }

    @Test
    fun `a change made while the hub takes another one is kept and sent`() = runBlocking {
        add("tasks", "title" to "Fill the tank", "notes" to "")
        sync()
        val id = here("tasks").single().getLong("id")
        patch("tasks", id, "title" to "Fill both tanks")
        during = "PATCH" to { patch("tasks", id, "notes" to "20 litres") }
        sync()
        assertEquals("20 litres", here("tasks").single().getString("notes"))
        sync()
        assertEquals("Fill both tanks / 20 litres", hub("tasks").single().let { it.getString("title") + " / " + it.getString("notes") })
        allSent()
    }

    @Test
    fun `a record deleted while the hub takes it goes there too`() = runBlocking {
        val id = add("tasks", "title" to "Mistake")
        during = "POST" to { repo.deleteRecordOfflineFirst("tasks", id) }
        sync()
        assertEquals(0, here("tasks").size)
        sync()
        assertEquals(0, hub("tasks").size)
        allSent()
        // Also one that the Hub had already.
        add("tasks", "title" to "Old")
        sync()
        val old = here("tasks").single().getLong("id")
        patch("tasks", old, "title" to "Older")
        during = "PATCH" to { repo.deleteRecordOfflineFirst("tasks", old) }
        sync()
        assertEquals(0, here("tasks").size)
        sync()
        assertEquals(0, hub("tasks").size)
        allSent()
    }

    @Test
    fun `a deletion undone while the hub deletes brings the list back`() = runBlocking {
        val list = add(lists, "name" to "Bag")
        add(items, "list_id" to list, "name" to "Torch")
        sync()
        repo.deleteRecordOfflineFirst(lists, list)
        val undo = db.recordHistoryDao().getRecent().first { it.op == MutationOp.DELETE }.id
        during = "DELETE" to { repo.revertHistoryEntry(undo).getOrThrow() }
        sync()
        assertEquals("Bag", here(lists).single().getString("name"))
        sync()
        assertEquals("Torch", hub(items).single().getString("name"))
        assertEquals(hub(lists).single().getLong("id"), hub(items).single().getLong("list_id"))
        allSent()
    }

    @Test
    fun `an open page goes on working after the hub numbered its record`() = runBlocking {
        val list = add(lists, "name" to "Bag")
        sync()
        assertTrue(list < 0 && here(lists).single().getLong("id") > 0)
        assertEquals("Bag", repo.observeListWithItems(list).first()!!.list.name)
        patch(lists, list, "name" to "Big bag")
        add(items, "list_id" to list, "name" to "Torch")
        assertEquals("Torch", repo.observeListWithItems(list).first()!!.items.single().name)
        sync()
        assertEquals("Big bag", hub(lists).single().getString("name"))
        assertEquals(hub(lists).single().getLong("id"), hub(items).single().getLong("list_id"))
        // The number is not given again, or the page would show another list.
        assertTrue(add(lists, "name" to "Other") < list)
        repo.deleteRecordOfflineFirst(lists, list)
        assertEquals("Other", here(lists).single().getString("name"))
        sync()
        allSent()
    }

    @Test
    fun `undo works on what was made here and synced since`() = runBlocking {
        val id = add("tasks", "title" to "One")
        patch("tasks", id, "title" to "Two")
        sync()
        val (update, create) = db.recordHistoryDao().getRecent()
        patch("tasks", id, "notes" to "Later")
        repo.revertHistoryEntry(update.id).getOrThrow()
        assertEquals("One", here("tasks").single().getString("title"))
        assertEquals("a later edit of something else stays", "Later", here("tasks").single().getString("notes"))
        repo.revertHistoryEntry(create.id).getOrThrow()
        assertEquals(0, here("tasks").size)
        sync()
        assertEquals(0, hub("tasks").size)
        // What is not there any more is said.
        add("tasks", "title" to "Three")
        sync()
        rows.clear()
        sync()
        assertTrue(repo.revertHistoryEntry(db.recordHistoryDao().getRecent().first().id).isFailure)
        allSent()
    }

    @Test
    fun `undoing the deletion of a list brings its items back`() = runBlocking {
        val list = add(lists, "name" to "Bag")
        add(items, "list_id" to list, "name" to "Torch", "checked" to true)
        suspend fun undo() = repo.revertHistoryEntry(db.recordHistoryDao().getRecent().first { it.op == MutationOp.DELETE && !it.reverted }.id).getOrThrow()
        suspend fun check() {
            val l = here(lists).single()
            val i = here(items).single()
            assertEquals("Bag / Torch / true", "${l.getString("name")} / ${i.getString("name")} / ${i.get("checked")}")
            assertEquals(l.getLong("id"), i.getLong("list_id"))
        }
        // Before the Hub had it, before the Hub heard of the deletion, and after.
        repo.deleteRecordOfflineFirst(lists, list); assertEquals(0, here(items).size); undo(); check()
        sync(); check(); assertEquals(1, hub(items).size)
        repo.deleteRecordOfflineFirst(lists, here(lists).single().getLong("id")); undo(); check()
        sync(); check(); assertEquals(1, hub(items).size)
        repo.deleteRecordOfflineFirst(lists, here(lists).single().getLong("id")); sync(); assertEquals(0, rows.size)
        assertEquals("nothing is left behind", 0, db.readyRecordDao().getAllForCollection(items).size)
        undo(); check(); sync(); check()
        assertEquals(hub(lists).single().getLong("id"), hub(items).single().getLong("list_id"))
        allSent()
    }

    @Test
    fun `keep mine keeps what was changed since the conflict was found`() = runBlocking {
        add("tasks", "title" to "One", "notes" to "")
        sync()
        val id = here("tasks").single().getLong("id")
        patch("tasks", id, "title" to "Mine")
        hub("tasks").single().put("title", "Theirs")
        sync()
        patch("tasks", id, "notes" to "Later")
        repo.resolveConflictUseLocal(db.syncConflictDao().getAll().single().id).getOrThrow()
        sync()
        assertEquals("Mine / Later", hub("tasks").single().let { it.getString("title") + " / " + it.getString("notes") })
        allSent()
    }

    @Test
    fun `a small move on the map is a change`() = runBlocking {
        add("waypoints", "name" to "Well", "lat" to 45.50001, "lon" to -73.5)
        sync()
        patch("waypoints", here("waypoints").single().getLong("id"), "lat" to 45.50003)
        sync()
        assertEquals(45.50003, hub("waypoints").single().getDouble("lat"), 0.0)
    }

    @Test
    fun `household settings that could not be sent at once go with the next sync`() = runBlocking {
        sync()
        val before = prefs.getHouseholdSettingsSnapshot()
        server.stop(0)
        repo.saveHouseholdSettingsOfflineFirst(before.copy(targetDays = 30))
        assertEquals("only what changed", """{"target_days":30}""", repo.pendingPlanSettings().toString())
        settings.put("household_name", "Cabin")
        val port = server.address.port
        server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0).apply {
            createContext("/") { x ->
                val (code, a) = answer(x.requestMethod, x.requestURI.path.trim('/').split('/').drop(1), String(x.requestBody.readBytes()))
                val out = a.toString().toByteArray()
                x.sendResponseHeaders(code, out.size.toLong()); x.responseBody.use { it.write(out) }
            }
            start()
        }
        sync()
        assertEquals(30, settings.getInt("target_days"))
        assertEquals("Cabin", settings.getString("household_name"))
        assertEquals(30, prefs.getHouseholdSettingsSnapshot().targetDays)
        assertEquals(0, repo.pendingPlanSettings().length())
        assertNotNull(before); assertFalse(before.targetDays == 30)
    }

    /** A list changed here and deleted on the Hub, with something new in it. */
    private suspend fun listInConflict(): Long {
        add(lists, "name" to "Bag")
        sync()
        val list = here(lists).single().getLong("id")
        add(items, "list_id" to list, "name" to "Torch")
        sync()
        patch(lists, list, "name" to "Big bag")
        rows.clear()
        sync()
        return db.syncConflictDao().getAll().single { it.collection == lists }.id
    }

    @Test
    fun `keeping a list that the hub deleted keeps what is in it`() = runBlocking {
        repo.resolveConflictUseLocal(listInConflict()).getOrThrow()
        sync()
        assertEquals("Big bag", hub(lists).single().getString("name"))
        assertEquals("Torch", hub(items).single().getString("name"))
        assertEquals(hub(lists).single().getLong("id"), hub(items).single().getLong("list_id"))
        sync()
        allSent()
        assertEquals(1, here(items).size)
    }

    @Test
    fun `accepting that the hub deleted a list leaves nothing of it`() = runBlocking {
        repo.resolveConflictUseHub(listInConflict()).getOrThrow()
        assertEquals(0, db.readyRecordDao().getAllForCollection(lists).size + db.readyRecordDao().getAllForCollection(items).size)
        sync()
        assertEquals(0, rows.size)
        allSent()
    }

    @Test
    fun `quick taps on the stock add up`() = runBlocking {
        val id = add("inventory", "name" to "Water", "qty" to 0.1)
        repo.addToStock(id, 0.2)
        sync()
        repo.addToStock(id, 1.0)
        repo.addToStock(id, 1.0)
        assertEquals(2.3, here("inventory").single().getDouble("qty"), 0.0)
        repo.addToStock(id, -5.0)
        assertEquals(0.0, here("inventory").single().getDouble("qty"), 0.0)
    }

    @Test
    fun `the scans of a deleted document stay as long as it can be brought back`() = runBlocking {
        val id = add("documents", "title" to "Passport")
        db.documentAttachmentDao().insert(DocumentAttachmentEntity(documentId = id, displayName = "scan.jpg", mimeType = "image/jpeg", localFileName = "none.jpg"))
        repo.deleteRecordOfflineFirst("documents", id)
        repo.dropDeletedScans()
        repo.revertHistoryEntry(db.recordHistoryDao().getRecent().first { it.op == MutationOp.DELETE }.id).getOrThrow()
        assertEquals("scan.jpg", db.documentAttachmentDao().getForDocument(here("documents").single().getLong("id")).single().displayName)
        repo.deleteRecordOfflineFirst("documents", here("documents").single().getLong("id"))
        repo.clearHistory()
        assertEquals(0, db.documentAttachmentDao().getAll().size)
    }
}
