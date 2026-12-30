package com.example

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.AiChatEntity
import com.example.data.model.AiMessageEntity
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.NearbyShare
import com.example.data.repository.ReceiveChoice
import com.example.data.repository.ReceiveState
import com.example.data.repository.ShareGroup
import com.example.nearby.ShareClient
import com.example.nearby.ShareLink
import com.example.nearby.ShareServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import kotlin.concurrent.thread
import kotlin.random.Random

/** Giving Ready, and what is in it, to a phone nearby: over real connections, from one app's data to another's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = ThemePreferences(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closing = mutableListOf<() -> Unit>()

    private inner class Phone {
        private val dir = folder.newFolder()
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getFilesDir() = File(dir, "files").apply { mkdirs() }
            override fun getCacheDir() = File(dir, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(dir, "nobackup").apply { mkdirs() }
        }
        val db = Room.inMemoryDatabaseBuilder(app, FieldsteadDatabase::class.java).build().also { d -> closing += { d.close() } }
        val repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
        val share = NearbyShare(context, scope, repo.shareContents, prefs, MutableStateFlow(false), background = {}, waits = listOf(50, 100, 200))

        suspend fun rows(c: String) = db.readyRecordDao().getAllForCollection(c).filter { !it.isDeleted }.associate { it.recordId to JSONObject(it.payloadJson) }
        suspend fun get(c: String) = rows(c).values.single()
        suspend fun add(c: String, vararg f: Pair<String, Any>) = repo.createRecordOfflineFirst(c, JSONObject(f.toMap()))

        /** Shares all of this phone that [which] allows. */
        suspend fun give(which: (String) -> Boolean = { true }): Pair<ShareServer, ShareLink> {
            val (list, files) = repo.shareContents.offer(repo.shareContents.list().filter { which(it.key) }, "Alex", "1.0", File(context.cacheDir, "out").apply { mkdirs() })
            val code = ShareLink.newCode()
            val s = ShareServer(null, "Ready.apk", "", ShareLink.keyOf(code), list, files).also { closing += it::close }
            return s to ShareLink(listOf("127.0.0.1"), s.port, code)
        }
        suspend fun offer(link: ShareLink): ReceiveState.Offer { share.connect(link); return state { it is ReceiveState.Offer } as ReceiveState.Offer }
        suspend fun take(o: ReceiveState.Offer, items: Set<Int> = o.items.map { it.index }.toSet(), examples: Boolean = false): ReceiveState.Done {
            share.accept(ReceiveChoice(items, myOwn = false, removeExamples = examples))
            return state { it is ReceiveState.Done } as ReceiveState.Done
        }
        suspend fun state(test: (ReceiveState) -> Boolean) = withTimeout(20_000) { share.receiving.first { test(it) || it is ReceiveState.Failed } }
            .also { if (!test(it)) throw AssertionError("$it") }
    }

    @After fun end() { scope.cancel(); closing.reversed().forEach { it() } }

    @Test fun aLinkSaysHowToReachAPhone() {
        val link = ShareLink(listOf("192.168.49.1", "10.0.0.5"), 47392, ShareLink.newCode(), "DIRECT-a;b & \"c\"", "p#ss:w\\rd")
        assertEquals(link, ShareLink.parse(link.url))
        // As the page hands it to the app.
        assertEquals(link, ShareLink.of(Uri.parse(link.url.replace("http://", "ready-share://"))))
        assertEquals("WIFI:T:WPA;S:DIRECT-a\\;b & \\\"c\\\";P:p#ss\\:w\\\\rd;;", link.wifi)
        assertNull(link.copy(ssid = "").wifi)
        assertEquals("nothing of the code reaches a server", "http://192.168.49.1:47392/", link.url.substringBefore('#'))
        val square = ShareLink.qr(link.url)
        val read = com.google.zxing.qrcode.decoder.Decoder().decode(square).text
        assertEquals(link.url, read)

        for (bad in listOf("", "http://192.168.1.2:47392/", "http://8.8.8.8:47392/#c=${link.code}", "https://example.com/#c=${link.code}", "http://192.168.1.2:99999/#c=${link.code}", "http://192.168.1.2:80/#c=short")) assertNull(bad, ShareLink.parse(bad))
        // An address on the internet among the others is left out.
        assertEquals(listOf("192.168.1.2"), ShareLink.parse("http://192.168.1.2:80/#c=${link.code}&h=1.1.1.1,example.com")!!.hosts)
        assertEquals(ShareLink(listOf("192.168.1.2"), ShareLink.PORT, link.code), ShareLink.typed(" 192.168.1.2 ", ShareLink.shown(link.code).lowercase()))
        assertEquals(8080, ShareLink.typed("http://192.168.1.2:8080/", link.code)!!.port)
        assertNull(ShareLink.typed("ready.example.com", link.code)); assertNull(ShareLink.typed("192.168.1.2", "1234"))
    }

    @Test fun aBrowserGetsThePageAndTheAppAndNothingElse() {
        val apk = File(folder.root, "a.apk").apply { writeBytes(Random(1).nextBytes(300_000)) }
        val page = NearbyShare.page("Al<b>ex", apk.length(), 2)
        val secret = com.example.nearby.ShareFile.of("0/file", "secret".toByteArray())
        val s = ShareServer(apk, "Ready-1.apk", page, ShareLink.keyOf(ShareLink.newCode()), JSONObject().put("from", "Alex"), listOf(secret)).also { closing += it::close }
        fun open(path: String, vararg h: Pair<String, String>) = (URL("http://127.0.0.1:${s.port}$path").openConnection() as HttpURLConnection).apply { h.forEach { (k, v) -> setRequestProperty(k, v) } }
        open("/").run { assertEquals(200, responseCode); inputStream.reader().readText().let { assertTrue("Al&lt;b&gt;ex" in it); assertFalse("Al<b>ex" in it); assertFalse("https://" in it) } }
        open("/Ready-1.apk").run { assertEquals("application/vnd.android.package-archive", contentType); assertArrayEquals(apk.readBytes(), inputStream.readBytes()) }
        // Android's download manager goes on where it stopped.
        open("/Ready-1.apk", "Range" to "bytes=299000-").run { assertEquals(206, responseCode); assertEquals("bytes 299000-299999/300000", getHeaderField("Content-Range")); assertArrayEquals(apk.readBytes().copyOfRange(299_000, 300_000), inputStream.readBytes()) }
        assertEquals(416, open("/Ready-1.apk", "Range" to "bytes=300000-").responseCode)
        for (p in listOf("/0/file", "/../a.apk", "/file", "/Ready-2.apk")) assertEquals(p, 404, open(p).responseCode)
        assertEquals(405, open("/").apply { requestMethod = "POST" }.responseCode)
        val end = System.currentTimeMillis() + 5_000
        while (s.apkDownloads.get() < 2 && System.currentTimeMillis() < end) Thread.sleep(10)
        assertEquals(2, s.apkDownloads.get())
    }

    @Test fun onlyWithTheCodeAndOnlyWhatWasChosen() = runBlocking {
        val a = Phone()
        a.add("inventory", "name" to "Rice", "qty" to 5); a.add("inventory", "name" to "SECRET", "qty" to 5)
        val rice = a.rows("inventory").entries.first { it.value.getString("name") == "Rice" }.key
        val (s, link) = a.give { it == "inventory:$rice" }
        try { ShareClient(Socket("127.0.0.1", s.port), ShareLink.keyOf(ShareLink.newCode()), "Eve", "e"); throw AssertionError("let in") } catch (_: Exception) { }
        assertTrue(s.guests().isEmpty())
        val c = ShareClient(Socket("127.0.0.1", s.port), link.key, "Bea", "b").also { closing += it::close }
        assertFalse("SECRET" in c.manifest.toString()); assertTrue("Rice" in c.manifest.toString())
        for (name in listOf("0/file", "../databases/x", "")) try { c.get(name, 5, File(folder.root, "x")) {}; throw AssertionError(name) } catch (_: ShareClient.NotGiven) { }
        assertEquals("Bea", s.guests().single().name)
    }

    @Test fun everythingArrivesTogetherWithWhatBelongsToIt() = runBlocking {
        val a = Phone(); val b = Phone()
        val photo = a.repo.photos.add(Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) })
        a.add("inventory", "name" to "Stove", "qty" to 1, "photo_id" to photo)
        val point = a.add("waypoints", "name" to "Bridge", "lat" to 45.5, "lon" to -73.5)
        a.add("meeting_points", "name" to "At the bridge", "waypoint_id" to point)
        val list = a.add("lists", "name" to "Go bag")
        a.add("list_items", "list_id" to list, "name" to "Torch"); a.add("list_items", "list_id" to list, "name" to "Knife")
        val paper = Random(3).nextBytes(20_000)
        val doc = a.add("documents", "name" to "Passport")
        a.repo.addDocumentAttachment(doc, "Passport.jpg", "image/jpeg", paper).getOrThrow()
        val chat = a.db.readyAiDao().insertChat(AiChatEntity(title = "Water", updatedAtMillis = 5))
        a.db.readyAiDao().insertMessage(AiMessageEntity(chatId = chat, role = "user", content = "How much?"))
        val tile = Random(2).nextBytes(5_000)
        File(a.context.filesDir, "map_tiles/osm-v2/12/1/2.tile").apply { parentFile!!.mkdirs(); writeBytes(tile) }
        a.repo.messenger.store["channel"] = "the family's key"
        // Something of its own that is there already under the same local numbers.
        b.add("inventory", "name" to "Mine", "qty" to 1); b.add("lists", "name" to "Also mine")

        val (_, link) = a.give()
        val o = b.offer(link)
        assertEquals("Alex", o.from)
        assertFalse("the family's key" in o.items.joinToString { it.data.toString() })
        val done = b.take(o)
        assertEquals(done.result.toString(), emptyList<String>(), done.result.problems)
        assertEquals(1, done.result.added[ShareGroup.LISTS])

        val stove = b.rows("inventory").values.first { it.getString("name") == "Stove" }
        assertArrayEquals(a.repo.photos.file(photo)!!.readBytes(), b.repo.photos.file(stove.getLong("photo_id"))!!.readBytes())
        assertEquals(b.rows("waypoints").keys.single(), b.get("meeting_points").getLong("waypoint_id"))
        val bag = b.rows("lists").entries.first { it.value.getString("name") == "Go bag" }.key
        assertEquals(listOf(bag, bag), b.rows("list_items").values.map { it.getLong("list_id") })
        val at = b.db.documentAttachmentDao().getAll().single()
        assertEquals(b.rows("documents").keys.single(), at.documentId); assertArrayEquals(paper, b.repo.getDocumentAttachmentFile(at).readBytes())
        assertArrayEquals(tile, File(b.context.filesDir, "map_tiles/osm-v2/12/1/2.tile").readBytes())
        assertEquals(listOf("Water"), b.db.readyAiDao().getAllChats().map { it.title })
        assertEquals(setOf("Mine", "Stove"), b.rows("inventory").values.map { it.getString("name") }.toSet())
        // Each can be undone.
        assertTrue(b.db.recordHistoryDao().getRecent().any { it.source == "nearby phone" })
        assertTrue("nothing is left behind", File(b.context.noBackupFilesDir, "share_in").walkTopDown().none { it.isFile })

        // The same once more adds nothing.
        val before = listOf("inventory", "waypoints", "meeting_points", "lists", "list_items", "documents").associateWith { b.rows(it).size }
        val again = b.take(b.offer(link))
        assertTrue(again.result.toString(), again.result.added.isEmpty())
        assertEquals(before, before.mapValues { b.rows(it.key).size })
        assertEquals(1, b.db.documentAttachmentDao().getAll().size); assertEquals(1, b.db.readyAiDao().getAllChats().size)
    }

    @Test fun theExamplesOfANewInstallMakeRoom() = runBlocking {
        val a = Phone(); val b = Phone()
        a.add("inventory", "name" to "Rice", "qty" to 5)
        b.repo.ensureSeeded()
        val seeded = b.rows("inventory")
        assertTrue(seeded.size > 1)
        // One that the user made their own stays.
        b.repo.patchRecordOfflineFirst("inventory", seeded.keys.first(), JSONObject().put("qty", 99))
        val (_, link) = a.give { it.startsWith("inventory") }
        val o = b.offer(link)
        assertTrue(o.examples > 0)
        b.take(o, examples = true)
        assertEquals(setOf("Rice", seeded.values.first().getString("name")), b.rows("inventory").values.map { it.getString("name") }.toSet())
    }

    @Test fun aLargeFileGoesOnWhereTheConnectionWasLost() = runBlocking {
        val a = Phone(); val b = Phone()
        val book = File(javaClass.getResource("/library")!!.toURI()).listFiles()!!.first { it.extension == "epub" }
        a.repo.library.take(File(folder.newFolder(), book.name).also { book.copyTo(it) }, com.example.data.model.LibraryItem.fromJson(JSONObject().put("title", "A book").put("name", book.name).put("id", 0)))
        // Padding, so that there is something to interrupt.
        val big = Random(5).nextBytes(3_000_000)
        File(a.context.filesDir, "map_tiles/osm-v2/12/1/2.tile").apply { parentFile!!.mkdirs(); writeBytes(big) }
        val (s, link) = a.give { it.startsWith("tiles") || it.startsWith("library") }
        // Between them, something that breaks the first two connections off.
        val gate = ServerSocket(0).also { closing += it::close }
        var n = 0; val through = java.util.concurrent.atomic.AtomicLong()
        thread(isDaemon = true) {
            while (true) {
                val from = try { gate.accept() } catch (_: IOException) { break }
                val to = Socket("127.0.0.1", s.port); val most = if (n++ < 2) 1_000_000L else Long.MAX_VALUE
                fun pipe(x: Socket, y: Socket, limit: Long, count: Boolean) = thread(isDaemon = true) {
                    try { val buf = ByteArray(16_384); var sent = 0L; while (sent < limit) { val r = x.getInputStream().read(buf); if (r < 0) break; y.getOutputStream().write(buf, 0, r); sent += r; if (count) through.addAndGet(r.toLong()) } } catch (_: IOException) { }
                    runCatching { x.close() }; runCatching { y.close() }
                }
                pipe(from, to, Long.MAX_VALUE, false); pipe(to, from, most, true)
            }
        }
        val done = b.take(b.offer(link.copy(port = gate.localPort)))
        assertEquals(emptyList<String>(), done.result.problems)
        assertEquals(3, n)
        assertTrue("sent again: ${through.get()}", through.get() < 4_000_000)
        assertArrayEquals(big, File(b.context.filesDir, "map_tiles/osm-v2/12/1/2.tile").readBytes())
        assertEquals(listOf("A book"), b.repo.library.items.value.map { it.title })
        assertEquals("one phone, however often it came", 1, s.guests().size)
    }

    @Test fun aWrongCodeSaysSo() = runBlocking {
        val a = Phone(); val b = Phone()
        val (_, link) = a.give { it == "plan" }
        b.share.connect(link.copy(code = ShareLink.newCode()))
        val s = withTimeout(20_000) { b.share.receiving.first { it is ReceiveState.Failed } } as ReceiveState.Failed
        assertTrue(s.message, "code does not fit" in s.message)
        b.share.stopReceiving()
        assertEquals(ReceiveState.Idle, b.share.receiving.value)
        assertEquals(1, b.offer(link).items.size)
    }
}
