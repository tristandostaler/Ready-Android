package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LibraryException
import com.example.data.local.LibraryPages
import com.example.data.local.ServerConfig
import com.example.data.model.LibraryItem
import com.example.data.remote.ReadyApiClient
import com.example.data.repository.HubVault
import com.example.data.repository.LibrarySource
import com.example.data.repository.LibraryTarget
import com.example.data.repository.PhoneLibrary
import com.example.data.repository.source
import com.example.ui.screens.LIBRARY_ORIGIN
import com.example.ui.screens.libraryResponse
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** The library on the phone: adding, downloading, searching and reading, with and without a Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhoneLibraryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir = File(context.noBackupFilesDir, "library")
    private var server: HttpServer? = null
    private val answers = HashMap<String, (HttpExchange) -> Unit>()

    private fun file(name: String) = File(javaClass.getResource("/library/$name")!!.toURI())
    private fun uri(f: File) = Uri.fromFile(f)
    private val base get() = "http://127.0.0.1:${server!!.address.port}"

    private inner class FakeHub(val url: String?) : HubVault.Hub {
        override suspend fun reachable() = url != null
        override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = if (url == null) throw IllegalStateException("No Hub") else request(ServerConfig(serverUrl = url))
        override suspend fun saveCookie(cookie: String) {}
    }
    private fun library(hub: String? = null, catalog: String = "http://127.0.0.1:1") = PhoneLibrary(context, scope, ReadyApiClient(), FakeHub(hub), dir, catalog, retryMs = listOf(10, 10))

    private fun serve(path: String, answer: (HttpExchange) -> Unit) {
        answers[path] = answer
        if (server == null) server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { x -> x.use { (answers[x.requestURI.path] ?: { it.sendResponseHeaders(404, -1) })(x) } }
            start()
        }
    }
    private fun HttpExchange.send(data: ByteArray, type: String = "application/octet-stream", code: Int = 200) { responseHeaders.add("Content-Type", type); sendResponseHeaders(code, data.size.toLong()); responseBody.write(data) }

    private fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) { if (System.currentTimeMillis() > end) throw AssertionError("Timed out: $what ${dir.resolve("index.json").takeIf { it.exists() }?.readText()}"); Thread.sleep(10) }
    }

    @After fun tearDown() { scope.cancel(); server?.stop(0) }

    @Test
    fun addsSearchesAndReadsFilesOfThePhone() = runBlocking {
        val lib = library()
        val zim = lib.import(uri(file("sample.zim")), inPlace = false)
        val book = lib.import(uri(file("book.epub")), inPlace = false)
        val note = lib.import(uri(File(context.cacheDir, "well.txt").apply { writeText("The hand pump needs priming in winter <b>") }), inPlace = false)
        assertEquals("zim" to "Survival wiki", zim.kind to zim.title)
        assertEquals("epub", book.kind)
        assertFalse(book.title.isBlank())
        until("indexing") { lib.item(zim.id)!!.fulltext == "ready" }

        val germs = lib.search("germs").first { it.kind == "zim" }
        assertEquals("C/Water", germs.path)
        assertTrue(germs.snippet, germs.snippet.contains("**germs**"))
        assertEquals("note", note.key, lib.search("priming").single().key)
        assertTrue(lib.search("zzzz").isEmpty())
        assertEquals("only in one item", listOf(zim.key), lib.search("water", zim.key).map { it.key }.distinct())

        val s = lib.source(zim)
        assertEquals("C/Water", s.home())
        assertEquals("a redirect leads to the page's own address", LibraryTarget.Page("C/Water"), s.find("C/H2O"))
        val r = libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/Water"), null, dark = false)
        assertEquals(200, r.statusCode)
        assertEquals("text/html", r.mimeType)
        assertEquals(LibraryPages.POLICY, r.responseHeaders["Content-Security-Policy"])
        assertTrue(r.data.readBytes().decodeToString().contains("Boiling kills germs"))
        val part = libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/v.mp4"), "bytes=3-5", dark = false)
        assertEquals(206 to "345", part.statusCode to part.data.readBytes().decodeToString())
        assertEquals(404, libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/Nope"), null, false).statusCode)
        assertEquals("nothing outside the library is asked for", 403, libraryResponse(s, Uri.parse("https://example.com/a.png"), null, false).statusCode)
        assertEquals("an address that only starts alike", 403, libraryResponse(s, Uri.parse("https://library.ready.invalid.example.com/"), null, false).statusCode)

        val e = lib.source(book)
        assertTrue(e.spine.isNotEmpty() && e.home() == e.spine.first())
        assertEquals(200, libraryResponse(e, Uri.parse(LIBRARY_ORIGIN + LibraryPages.encodePath(e.home())), null, true).statusCode)
        val t = libraryResponse(lib.source(note), Uri.parse(LIBRARY_ORIGIN + "page"), null, false).data.readBytes().decodeToString()
        assertTrue(t, t.contains("winter &#60;b&#62;"))

        // The list survives a restart; deleting removes the file and its text.
        lib.rememberPlace(zim.key, "C/Salt")
        val again = library()
        assertEquals("C/Salt", again.item(zim.id)!!.place)
        again.delete(note.id)
        assertNull(again.item(note.id))
        until("file deleted") { !again.fileOf(note).exists() }
        assertTrue(again.search("priming").isEmpty())
    }

    /** Serves a file in the parts asked for, and counts what was sent. */
    private fun serveParts(path: String, data: ByteArray, sent: java.util.concurrent.atomic.AtomicLong = java.util.concurrent.atomic.AtomicLong(), fail: () -> Boolean = { false }) = serve(path) { x ->
        val (a, b) = Regex("bytes=(\\d+)-(\\d+)").find(x.requestHeaders.getFirst("Range"))!!.destructured
        val end = minOf(b.toLong(), data.size - 1L)
        if (fail()) x.sendResponseHeaders(503, -1) else {
            x.responseHeaders.add("Content-Range", "bytes $a-$end/${data.size}")
            val part = data.copyOfRange(a.toInt(), end.toInt() + 1)
            sent.addAndGet(part.size.toLong())
            x.send(part, code = 206)
        }
    }

    @Test
    fun looksInsideBeforeDownloading() = runBlocking {
        val lib = library()
        serveParts("/wiki.zim", file("sample.zim").readBytes())
        val zim = lib.preview("$base/wiki.zim")
        assertEquals("zim" to "Survival wiki", zim.kind to zim.title)
        val s = zim.source!!
        assertEquals("C/Water", s.home())
        val r = libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/Water"), null, dark = false)
        assertEquals(LibraryPages.POLICY, r.responseHeaders["Content-Security-Policy"])
        assertTrue(r.data.readBytes().decodeToString().contains("Boiling kills germs"))
        assertEquals("C/Water", s.search("water").first().path)
        zim.close()

        // A book with 4 MB of something else in it: only its own pieces are fetched, and a site that fails once is asked again.
        val big = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(big).use { out ->
            val pad = ByteArray(4_000_000).also { java.util.Random(1).nextBytes(it) }
            java.util.zip.ZipInputStream(file("book.epub").inputStream()).use { z ->
                var first = true
                while (true) {
                    val e = z.nextEntry ?: break
                    out.putNextEntry(java.util.zip.ZipEntry(e.name)); out.write(z.readBytes()); out.closeEntry()
                    if (first) { out.putNextEntry(java.util.zip.ZipEntry("pad.bin")); out.write(pad); out.closeEntry() }
                    first = false
                }
            }
        }
        val sent = java.util.concurrent.atomic.AtomicLong()
        var asked = 0
        serveParts("/book.epub", big.toByteArray(), sent) { ++asked == 2 }
        val book = lib.preview("$base/book.epub")
        assertEquals("epub", book.kind)
        assertEquals(200, libraryResponse(book.source!!, Uri.parse(LIBRARY_ORIGIN + LibraryPages.encodePath(book.source.home())), null, false).statusCode)
        assertTrue("$asked requests", asked > 2)
        assertTrue("${sent.get()} bytes", sent.get() < 600_000)
        book.close()

        // Small files are copied to the cache until the preview is closed; this site sends them whole.
        serve("/manual.pdf") { it.send(pdf("manual.pdf").readBytes(), "application/pdf") }
        val manual = lib.preview("$base/manual.pdf", "Pump")
        assertEquals("Pump" to "pdf", manual.title to manual.file!!.extension)
        assertArrayEquals(pdf("manual.pdf").readBytes(), manual.file.readBytes())
        manual.close()
        serve("/well.txt") { it.send("Prime the pump".toByteArray(), "text/plain") }
        lib.preview("$base/well.txt").use { p -> assertTrue(libraryResponse(p.source!!, Uri.parse(LIBRARY_ORIGIN + "page"), null, false).data.readBytes().decodeToString().contains("Prime the pump")) }

        serveParts("/old.zim", file("xz.zim").readBytes())
        serve("/page.pdf") { it.send("<html><body>Sign in</body></html>".toByteArray(), "text/html") }
        for (bad in listOf("old.zim", "page.pdf", "gone.zim")) assertTrue(bad, runCatching { lib.preview("$base/$bad") }.exceptionOrNull() is LibraryException)
        assertTrue("nothing was added", lib.items.value.isEmpty())
        assertEquals("nothing is left in the cache", emptyList<File>(), lib.opened.listFiles().orEmpty().toList())
    }

    @Test
    fun showsArchivesWhoseFrontPageIsOnlyAScript() = runBlocking {
        val lib = library()
        suspend fun source(name: String) = lib.source(lib.import(uri(file(name)), false).let { i -> until("read") { lib.item(i.id)?.isReady == true }; lib.item(i.id)!! })
        fun page(s: LibrarySource, path: String) = libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + path), null, false).data.readBytes().decodeToString()

        val videos = source("script-videos.zim")
        assertTrue(page(videos, videos.home()).contains("How to store water"))
        assertEquals(LibraryTarget.Page("C/videos/ab-12345678/video.webm"), videos.find("C/videos/ab-12345678/video.webm"))
        assertEquals("C/videos/ab-12345678/video.webm", videos.search("store water").first().path)

        val books = source("script-books.zim")
        assertEquals(LibraryTarget.Page("C/plain/books.html"), books.find(books.home()))
        assertEquals(LibraryTarget.Page("C/plain/book_the-art-of-fire.html"), books.find("C/index/book_7"))

        val app = source("script-app.zim")
        assertTrue(page(app, app.home()).contains("Ready cannot show this item"))
        assertTrue(page(app, "C/sim.html").contains("Ready cannot show this item"))
        assertTrue(page(app, "C/about.html").contains("About these simulations"))
    }

    @Test
    fun readsTextbooks() = runBlocking {
        val lib = library()
        val i = lib.import(uri(file("script-textbook.zim")), false)
        until("indexed") { lib.item(i.id)?.fulltext == "ready" }
        val s = lib.source(lib.item(i.id)!!)
        fun page(path: String) = libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + path), null, false).data.readBytes().decodeToString()
        assertTrue(page(s.home()).contains("<p>Welcome</p><a href=\"index/page_2\""))
        assertTrue(page("C/index/page_2").contains("<ul><li><a href=\"../index/page_3\">First Aid &#38; Care</a></li></ul>"))
        val burns = page("C/index/page_4")
        for (part in listOf("src=\"../content/pics/a%2520b.png\"", "src=\"data:image", "<a href=\"../index/page_5#skin\">Area", "href=\"https://med.example.org/Bookshelves/Gone\"", "href=\"#note\"")) assertTrue(part, burns.contains(part))
        assertTrue(!burns.contains("<script"))
        assertTrue(page("C/index/page_5").contains("<span class=\"tex\">9/100</span> of the skin"))
        assertEquals("C/index/page_4", lib.search("cool burn").first().path)
    }

    @Test
    fun showsFormulasAsText() {
        val cases = org.json.JSONArray(file("formulas.json").readText())
        for (n in 0 until cases.length()) cases.getJSONArray(n).let { assertEquals(it.getString(0), it.getString(1), com.example.data.local.Textbook.tex(it.getString(0))) }
    }

    private fun pdf(name: String) = File(javaClass.getResource("/pdf/$name")!!.toURI())
    private fun PhoneLibrary.read(id: Long) = item(id)!!.fulltext !in PhoneLibrary.UNREAD

    @Test
    fun searchesInsidePdfsWithoutAHub() = runBlocking {
        val lib = library()
        val manual = lib.import(uri(pdf("manual.pdf")), false)
        val scan = lib.import(uri(pdf("scan.pdf")), false)
        val locked = lib.import(uri(pdf("password.pdf")), false)
        until("text") { listOf(manual, scan, locked).all { lib.read(it.id) } }
        assertEquals(listOf("ready", "scan", "locked"), listOf(manual, scan, locked).map { lib.item(it.id)!!.fulltext })
        assertEquals(3, lib.item(manual.id)!!.pages)
        val hit = lib.search("engine oil").single()
        assertEquals(Triple(manual.key, "Page 3", 3), Triple(hit.key, hit.title, hit.page))
        assertTrue(hit.snippet, "**engine** **oil**" in hit.snippet)
        assertTrue(lib.readForAssistant(manual.id, "", 3, 1).getString("text").contains("SAE 10W-30"))

        // A library of a version that could not read PDFs: their text is made searchable the first time the app runs.
        lib.index.remove(manual.id)
        val list = File(dir, "index.json")
        list.writeText(JSONArray(list.readText()).also { a -> for (i in 0 until a.length()) a.getJSONObject(i).put("fulltext", "") }.toString())
        val later = library()
        later.start()
        until("older PDFs") { later.items.value.all { later.read(it.id) } }
        assertEquals(manual.key, later.search("SAE").single().key)

        // A PDF that stopped the app twice while it was read is left alone, and does not hold up the others.
        list.writeText(JSONArray(list.readText()).also { a -> for (i in 0 until a.length()) a.getJSONObject(i).put("fulltext", if (i == 0) "again" else "working") }.toString())
        val third = library()
        third.start()
        until("after stopping") { third.items.value.all { third.read(it.id) } }
        assertEquals(listOf("failed", "scan", "locked"), third.items.value.map { it.fulltext })
    }

    @Test
    fun takesTheHubsTextOfAPdfItCannotRead() = runBlocking {
        val data = pdf("password.pdf").readBytes()
        serve("/api/library") { it.send(JSONObject().put("items", JSONArray().put(JSONObject().put("id", 7).put("title", "Pump").put("kind", "pdf").put("size", data.size).put("status", "ready"))).toString().toByteArray(), "application/json") }
        serve("/api/library/7/file") { it.send(data) }
        serve("/api/library/7/text") { it.send("""{"total":2,"pages":[{"page":2,"text":"Replace the impeller"}]}""".toByteArray(), "application/json") }
        val lib = library(base)
        lib.refreshHub()
        val copy = lib.saveFromHub(lib.hubItems.value.single())
        until("copy") { lib.item(copy.id)!!.isReady && lib.read(copy.id) }
        assertEquals("ready", lib.item(copy.id)!!.fulltext)
        assertEquals(2, lib.search("impeller").single().page)
    }

    @Test
    fun refusesWhatItCannotRead() = runBlocking {
        val lib = library()
        fun refused(name: String, data: ByteArray) = runCatching { runBlocking { lib.import(uri(File(context.cacheDir, name).apply { writeBytes(data) }), false) } }.exceptionOrNull()?.message.orEmpty()
        assertTrue(refused("a.zip", byteArrayOf(0x50, 0x4b, 3, 4, 0, 0, 0, 0)).contains("can't show"))
        assertTrue(refused("a.epub", "hello".toByteArray()).contains("EPUB"))
        assertTrue(refused("cut.zim", file("sample.zim").readBytes().copyOf(700)).isNotEmpty())
        assertTrue(lib.items.value.isEmpty())
        assertTrue("nothing left behind", dir.listFiles().orEmpty().none { it.name.endsWith(".zim") || it.name.endsWith(".part") })
    }

    @Test
    fun aDownloadGoesOnWhereItWasCut() = runBlocking {
        val data = file("sample.zim").readBytes()
        val ranges = ArrayList<String?>()
        serve("/w.zim") { x ->
            ranges.add(x.requestHeaders.getFirst("Range"))
            x.responseHeaders.add("ETag", "\"1\"")
            if (ranges.size == 1) { x.sendResponseHeaders(200, data.size.toLong()); x.responseBody.write(data, 0, 500); x.responseBody.flush(); runCatching { x.close() } }
            else {
                val from = Regex("\\d+").find(ranges.last()!!)!!.value.toInt()
                x.responseHeaders.add("Content-Range", "bytes $from-${data.size - 1}/${data.size}")
                x.send(data.copyOfRange(from, data.size), code = 206)
            }
        }
        val lib = library()
        val d = lib.download("$base/w.zim", category = "Survival")
        until("download") { lib.item(d.id)!!.status == LibraryItem.READY }
        assertNull(ranges[0])
        assertTrue("$ranges", ranges[1]!!.startsWith("bytes=") && ranges.size == 2)
        assertArrayEquals(data, lib.fileOf(lib.item(d.id)!!).readBytes())
        assertEquals("Survival", lib.item(d.id)!!.category)
        assertTrue("the same address is not downloaded twice", runCatching { lib.download("$base/w.zim") }.exceptionOrNull()!!.message!!.contains("already in the library"))
    }

    @Test
    fun saysWhyADownloadFailed() {
        serve("/page.pdf") { it.send("<!doctype html><html><body>Moved</body></html>".toByteArray(), "text/html") }
        serve("/busy.pdf") { it.sendResponseHeaders(503, -1) }
        val lib = library()
        val gone = lib.download("$base/gone.epub")
        val page = lib.download("$base/page.pdf")
        val busy = lib.download("$base/busy.pdf")
        until("answers") { listOf(gone, page).all { lib.item(it.id)!!.status == LibraryItem.ERROR } && lib.item(busy.id)!!.let { it.status == LibraryItem.QUEUED && it.error.isNotEmpty() } }
        assertTrue(lib.item(gone.id)!!.error.contains("404"))
        assertTrue(lib.item(page.id)!!.error, lib.item(page.id)!!.error.contains("web page instead"))
        assertTrue(runCatching { lib.download("nonsense") }.exceptionOrNull() is LibraryException)
        lib.pause(busy.id)
        assertEquals(LibraryItem.PAUSED, lib.item(busy.id)!!.status)
    }

    @Test
    fun listsCopiesAndFillsTheHubsLibrary() = runBlocking {
        val data = file("sample.zim").readBytes()
        val shelf = JSONArray().put(JSONObject().put("id", 4).put("title", "Hub wiki").put("kind", "zim").put("size", data.size).put("status", "ready").put("fulltext", "ready"))
        val sent = ByteArrayOutputStream()
        var renamed = ""
        serve("/api/library") { it.send(JSONObject().put("items", shelf).toString().toByteArray(), "application/json") }
        serve("/api/library/4/file") { it.send(data) }
        serve("/api/library/uploads") { it.send("""{"id":"u1"}""".toByteArray(), "application/json") }
        serve("/api/library/uploads/u1") { assertEquals("offset=${sent.size()}", it.requestURI.query); sent.write(it.requestBody.readBytes()); it.send("{}".toByteArray(), "application/json") }
        serve("/api/library/uploads/u1/finish") { shelf.put(JSONObject().put("id", 5).put("title", "x").put("kind", "epub").put("size", sent.size()).put("status", "ready")); it.send("""{"id":5,"kind":"epub"}""".toByteArray(), "application/json") }
        serve("/api/library/5") { renamed = it.requestBody.readBytes().decodeToString(); it.send("{}".toByteArray(), "application/json") }

        val lib = library(base)
        lib.refreshHub()
        val h = lib.hubItems.value.single()
        assertEquals("hub:4" to true, h.key to h.onHub)
        val copy = lib.saveFromHub(h)
        until("copy") { lib.item(copy.id)!!.isReady }
        assertArrayEquals(data, lib.fileOf(lib.item(copy.id)!!).readBytes())
        assertEquals(copy.id, lib.copyOf(h)!!.id)

        val book = lib.import(uri(file("book.epub")), false)
        lib.update(book.id, "Our book", "Medical")
        lib.send(listOf(book.id))
        until("sent") { renamed.isNotEmpty() && lib.item(book.id)!!.let { it.send.isEmpty() && it.hubId != null } && lib.hubItems.value.size == 2 }
        assertArrayEquals(file("book.epub").readBytes(), sent.toByteArray())
        assertEquals(5L, lib.item(book.id)!!.hubId)
        assertEquals("Our book" to "Medical", JSONObject(renamed).let { it.getString("title") to it.getString("category") })
        assertNull(lib.transfer.value)

        // Out of reach: the list stays. No longer connected: it goes.
        val offline = library(null)
        offline.refreshHub()
        assertEquals(2, offline.hubItems.value.size)
        offline.forgetHub()
        assertTrue(library(null).hubItems.value.isEmpty())
        assertEquals(2, offline.items.value.size)
    }

    /** A shelf that behaves like the Hub's, with the uploads it has seen. */
    private inner class Shelf {
        val items = java.util.concurrent.CopyOnWriteArrayList<JSONObject>()
        val got = ByteArrayOutputStream()
        val offsets = java.util.concurrent.CopyOnWriteArrayList<String>()
        @Volatile var refuse: (HttpExchange) -> Boolean = { false }
        var opened = 0

        init {
            serve("/api/library") { it.send(JSONObject().put("free", 5_000_000).put("items", JSONArray(items)).toString().toByteArray(), "application/json") }
            serve("/api/library/uploads") { opened++; got.reset(); it.send("""{"id":"u"}""".toByteArray(), "application/json") }
            serve("/api/library/uploads/u") { x ->
                val body = x.requestBody.readBytes()
                when {
                    refuse(x) -> x.sendResponseHeaders(503, -1)
                    x.requestMethod == "PUT" -> { offsets.add(x.requestURI.query); got.write(body); x.send("{}".toByteArray(), "application/json") }
                    else -> x.send(JSONObject().put("received", got.size()).put("size", size).toString().toByteArray(), "application/json")
                }
            }
            serve("/api/library/uploads/u/finish") { val o = add(9, "doc", "pdf", got.size().toLong(), "doc.pdf"); it.send(o.toString().toByteArray(), "application/json") }
            serve("/api/library/9") { x -> if (x.requestMethod == "DELETE") items.removeAll { it.getLong("id") == 9L }; x.send("{}".toByteArray(), "application/json") }
        }
        var size = 0L
        fun add(id: Long, title: String, kind: String, size: Long, name: String) = JSONObject().put("id", id).put("title", title).put("kind", kind).put("size", size).put("name", name).put("status", "ready").also { items.add(it) }
    }
    /** A PDF of more than one piece. */
    private fun large() = File(context.cacheDir, "doc.pdf").apply { writeBytes(pdf("password.pdf").readBytes() + ByteArray(5_000_000) { (it % 251).toByte() }) }

    @Test
    fun sendingGoesOnWhereItStopped() = runBlocking {
        val hub = Shelf()
        val lib = library(base)
        val f = large()
        hub.size = f.length()
        val doc = lib.import(uri(f), false)
        // Importing starts the queue too: were that still running, it would go on sending beside the app opened below.
        until("read") { lib.item(doc.id)!!.fulltext !in setOf("queued", "working") }
        hub.refuse = { hub.got.size() > 3_000_000 }
        lib.send(listOf(doc.id))
        until("waiting") { lib.item(doc.id)!!.sendError == "Waiting for the Hub" }
        assertTrue(lib.item(doc.id)!!.sending)
        hub.refuse = { false }
        // The app was closed meanwhile.
        val again = library(base)
        again.start()
        until("sent") { again.item(doc.id)!!.let { it.hubId == 9L && it.send.isEmpty() } }
        assertEquals("one upload", 1, hub.opened)
        assertEquals("nothing twice", hub.offsets.distinct(), hub.offsets.toList())
        assertArrayEquals(f.readBytes(), hub.got.toByteArray())
        assertEquals(5_000_000L, again.hubFree.value)
    }

    @Test
    fun knowsWhatIsOnBothAndWhatIsNotAnyMore() = runBlocking {
        val hub = Shelf()
        val lib = library(base)
        val f = large()
        val doc = lib.import(uri(f), false)
        // It came to the Hub another way: the same file, nothing to send.
        hub.add(9, "Doc of the Hub", "pdf", f.length(), "doc.pdf")
        hub.add(3, "doc", "pdf", f.length() + 1, "doc.pdf")
        lib.send(listOf(doc.id))
        until("recognised") { lib.item(doc.id)!!.let { it.hubId == 9L && it.send.isEmpty() } }
        assertEquals(0, hub.opened)
        val both = com.example.ui.screens.ShelfEntry.of(lib.items.value, lib.hubItems.value)
        assertEquals(listOf(true to true, false to true), both.map { it.here to it.onHub })
        lib.hubDelete(9)
        assertNull("only here again, so it can be sent", lib.item(doc.id)!!.hubId)
        assertTrue(com.example.ui.screens.ShelfEntry.of(lib.items.value, lib.hubItems.value).first().canSend)
        // And it is a file that exists only here, for the export.
        assertTrue(lib.onlyHere(lib.item(doc.id)!!))
        // Stopped before it left.
        val offline = library(null)
        offline.send(listOf(doc.id))
        until("waiting") { offline.item(doc.id)!!.sendError.isNotEmpty() }
        offline.stopSending(doc.id)
        assertEquals("", offline.item(doc.id)!!.send)
    }

    @Test
    fun readsMapFilesOfTheHub() = runBlocking {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 1, 2, 3)
        val db = File(context.cacheDir, "trails.mbtiles").apply { delete() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(db, null).use {
            it.execSQL("CREATE TABLE metadata(name TEXT, value TEXT)"); it.execSQL("CREATE TABLE tiles(zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            it.execSQL("INSERT INTO metadata VALUES ('name', 'Trails'), ('bounds', '-74,45,-73,46')")
            it.execSQL("INSERT INTO tiles VALUES (2, 1, 3, ?)", arrayOf(png))
        }
        val pm = File(context.cacheDir, "world.pmtiles").apply { writeBytes(pmtiles(listOf(Triple(0, 0, 0) to png, Triple(1, 1, 0) to png + 9, Triple(2, 3, 2) to png + 7))) }
        val hub = Shelf()
        hub.add(1, "Trails", "mbtiles", db.length(), "trails.mbtiles"); hub.add(2, "World", "pmtiles", pm.length(), "world.pmtiles")
        serve("/api/library/1/file") { it.send(db.readBytes()) }
        serve("/api/library/2/file") { it.send(pm.readBytes()) }
        val lib = library(base)
        lib.refreshHub()
        val (a, b) = lib.hubItems.value.map { lib.saveFromHub(it).id }
        until("copies") { lib.items.value.all { it.isReady } }
        assertEquals("lib$a", lib.item(a)!!.mapKey)
        assertArrayEquals("rows count from the bottom", png, lib.tile(a, 2, 1, 0))
        assertNull(lib.tile(a, 2, 0, 0))
        assertArrayEquals(png + 9, lib.tile(b, 1, 1, 0))
        assertArrayEquals(png + 7, lib.tile(b, 2, 3, 2))
        assertNull(lib.tile(b, 1, 0, 0))
        // Still there after a restart, and exported under a name the import accepts.
        val later = library(null)
        assertArrayEquals(png, later.tile(a, 2, 1, 0))
        assertTrue(later.items.value.all { PhoneLibrary.FILE.matches(it.file) })
        assertTrue(runCatching { lib.import(uri(File(context.cacheDir, "bad.pmtiles").apply { writeBytes("PMTiles\u0002rest".toByteArray()) }), false) }.isFailure)
    }

    /** As `makePmtiles` in the Hub's `test/tools.test.mjs`. */
    private fun pmtiles(tiles: List<Pair<Triple<Int, Int, Int>, ByteArray>>): ByteArray {
        assertEquals(listOf(1L, 2L, 3L, 4L), listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0).map { (x, y) -> com.example.data.local.PmtilesFile.tileId(1, x, y) })
        val sorted = tiles.map { (p, d) -> com.example.data.local.PmtilesFile.tileId(p.first, p.second, p.third) to d }.sortedBy { it.first }
        val out = ByteArrayOutputStream()
        fun varint(n: Long) { var v = n; while (v >= 0x80) { out.write((v and 0x7f or 0x80).toInt()); v = v shr 7 }; out.write(v.toInt()) }
        varint(sorted.size.toLong())
        var last = 0L
        sorted.forEach { varint(it.first - last); last = it.first }
        sorted.forEach { varint(1) }
        sorted.forEach { varint(it.second.size.toLong()) }
        sorted.forEachIndexed { i, _ -> varint(if (i == 0) 1 else 0) }
        val dir = ByteArrayOutputStream().also { z -> java.util.zip.GZIPOutputStream(z).use { it.write(out.toByteArray()) } }.toByteArray()
        val h = java.nio.ByteBuffer.allocate(127).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        h.put("PMTiles".toByteArray()).put(3)
        h.putLong(8, 127).putLong(16, dir.size.toLong()).putLong(24, 127L + dir.size).putLong(56, 127L + dir.size)
        h.put(97, 2).put(98, 1).put(99, 2).put(101, 2).putInt(102, -1_800_000_000).putInt(106, -850_000_000).putInt(110, 1_800_000_000).putInt(114, 850_000_000)
        return h.array() + dir + sorted.fold(ByteArray(0)) { all, t -> all + t.second }
    }

    /** Against a real Hub: `READY_HUB=http://127.0.0.1:8787` started with an empty DATA_DIR. */
    @Test
    fun worksWithARealHub() = runBlocking {
        val url = System.getenv("READY_HUB")
        assumeTrue(url != null)
        val lib = library(url)
        val mine = lib.import(uri(file("sample.zim")), false)
        val paper = lib.import(uri(pdf("manual.pdf").takeIf { it.exists() } ?: pdf("password.pdf")), false)
        lib.send(listOf(mine.id, paper.id))
        until("sent") { listOf(mine, paper).all { lib.item(it.id)!!.hubId != null } }
        assertEquals("pdf", lib.hubItems.value.first { it.id == lib.item(paper.id)!!.hubId }.kind)
        // Deleted there: it can be sent again. Deleted here: the Hub keeps it.
        lib.hubDelete(lib.item(paper.id)!!.hubId!!)
        assertNull(lib.item(paper.id)!!.hubId)
        lib.send(listOf(paper.id))
        until("sent again") { lib.item(paper.id)!!.hubId != null && lib.item(paper.id)!!.send.isEmpty() }
        lib.delete(paper.id)
        lib.refreshHub()
        assertTrue(lib.hubItems.value.any { it.kind == "pdf" })
        lib.upload(uri(file("files.zim")))
        lib.upload(uri(file("book2.epub")))
        lib.delete(mine.id)
        until("the Hub's index") { runBlocking { lib.refreshHub() }; lib.hubItems.value.all { it.fulltext in setOf("ready", "") && it.status == "ready" } }
        val wiki = lib.hubItems.value.first { it.title == "Survival wiki" }
        val s = lib.source(wiki)
        assertEquals("C/Water", s.home())
        assertEquals(LibraryTarget.Page("C/Water"), s.find("C/H2O"))
        val r = libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/Water"), null, false)
        assertTrue(r.data.readBytes().decodeToString().contains("Boiling kills germs"))
        assertEquals("345", libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/v.mp4"), "bytes=3-5", false).also { assertEquals(206, it.statusCode) }.data.readBytes().decodeToString())
        assertEquals(404, libraryResponse(s, Uri.parse(LIBRARY_ORIGIN + "C/Nope"), null, false).statusCode)
        assertTrue(s.titles("S", null).items.any { it.title == "Salt" })
        assertTrue(s.search("germs").any { it.path == "C/Water" })
        assertTrue(lib.search("germs").any { it.key == wiki.key })
        val files = lib.source(lib.hubItems.value.first { it.docs != null })
        val doc = files.find("C/files/bow line.pdf") as LibraryTarget.Document
        assertEquals("application/pdf", doc.mime)
        assertTrue(files.extract(doc).length() > 0)
        val book = lib.source(lib.hubItems.value.first { it.kind == "epub" })
        assertTrue(book.spine.isNotEmpty())
        assertEquals(200, libraryResponse(book, Uri.parse(LIBRARY_ORIGIN + LibraryPages.encodePath(book.home())), null, false).statusCode)
        lib.hubUpdate(wiki.id, JSONObject().put("favorite", true))
        assertTrue(lib.hubItems.value.first { it.id == wiki.id }.favorite)
        lib.hubDelete(wiki.id)
        assertTrue(lib.hubItems.value.none { it.id == wiki.id })
    }

    /** How long real archives take to become searchable: READY_ZIMS names a folder with some. */
    @Test
    fun indexesRealArchives() = runBlocking {
        val from = System.getenv("READY_ZIMS")
        assumeTrue(from != null)
        val lib = library()
        for ((name, query) in listOf("vikidia" to "volcan éruption", "nhs" to "ibuprofen children dose", "zimgit-water" to "water")) {
            val f = File(from!!).listFiles { x -> x.name.startsWith(name) }!!.single()
            val t = System.nanoTime()
            val i = lib.import(uri(f), false)
            while (lib.item(i.id)!!.fulltext.let { it == "queued" || it == "working" }) Thread.sleep(50)
            val done = System.nanoTime()
            val hits = lib.search(query, i.key)
            println("PERF $name ${i.pages} pages, docs ${i.docs}, ${lib.item(i.id)!!.fulltext} in ${(done - t) / 1_000_000} ms, index ${lib.index.indexFile(i.id).length() / 1_000_000} MB, search ${(System.nanoTime() - done) / 1_000_000} ms: ${hits.take(4).map { it.title + " / " + it.snippet.take(60) }}")
            assertTrue(name, hits.isNotEmpty())
        }
    }
}
