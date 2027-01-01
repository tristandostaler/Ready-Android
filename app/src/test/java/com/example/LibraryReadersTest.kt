package com.example

import com.example.data.local.EpubBook
import com.example.data.local.FileBytes
import com.example.data.local.LibraryCatalog
import com.example.data.local.LibraryException
import com.example.data.local.LibraryPages
import com.example.data.local.LibrarySuggestions
import com.example.data.local.ZimFile
import com.example.data.local.joinPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The files in resources/library are made with the Hub's test/lib/archives.mjs, so both apps read the same archives. */
class LibraryReadersTest {
    private fun file(name: String) = File(javaClass.getResource("/library/$name")!!.toURI())
    private fun zim(name: String) = ZimFile(FileBytes.of(file(name)))
    private fun ZimFile.text(path: String) = String(content(lookup(path)!!))

    @Test
    fun readsAnArchive() = zim("sample.zim").use { z ->
        assertEquals("Survival wiki", z.meta("Title"))
        assertEquals("C/Water", z.main?.full)
        assertTrue(z.text("C/Water").contains("Boiling kills germs"))
        assertEquals("a redirect leads to its page", "C/Water", z.lookup("C/H2O")?.full)
        assertEquals("the namespace can be left out", "C/Salt", z.lookup("Salt")?.full)
        assertTrue(z.text("C/Eau/ç?a").contains("Accents"))
        assertNull(z.lookup("C/Nope"))
        assertNotNull(z.icon())
        assertEquals("a part of a file stored as it is", "345", String(z.stream(z.lookup("C/v.mp4")!!, 3, 3).readBytes()))
        assertNull("a small wiki is not a collection of files", z.documents)
        z.checkReadable()
    }

    @Test
    fun findsAndListsTitles() = zim("sample.zim").use { z ->
        assertEquals(listOf("C/Water"), z.suggest("water").map { it.path })
        assertEquals(listOf("C/Water"), z.suggest("h2o").map { it.path })
        assertEquals(listOf("Éclair"), z.suggest("éc").map { it.title })
        assertTrue(z.suggest("zzz").isEmpty())
        assertEquals(listOf("H2O", "Salt", "Water purification", "Éclair"), z.browse().items.map { it.title })
        val page = z.browse(from = "S", limit = 1)
        assertEquals("Salt", page.items.single().title)
        assertEquals(2, page.next)
    }

    @Test
    fun readsOlderArchives() = zim("old.zim").use { z ->
        assertEquals("A/Water", z.main?.full)
        assertEquals(listOf("Fire", "Water"), z.browse().items.map { it.title })
        assertTrue(z.text("A/Fire").contains("Old fire"))
    }

    @Test
    fun listsTheFilesOfACollection() = zim("files.zim").use { z ->
        val d = z.documents!!.single()
        assertEquals("Bowline & co", d.title)
        assertEquals("It's a loop", d.about)
        assertEquals("C/files/bow line.pdf", d.path)
        val html = LibraryPages.list(z)
        assertTrue(html, html.contains("href=\"files/bow%20line.pdf\"") && html.contains("Bowline &#38; co"))
    }

    @Test
    fun listsTheVideosOfAChannel() = zim("script-videos.zim").use { z ->
        assertEquals(
            listOf("How to store water" to "C/videos/ab-12345678/video.webm", "Make a BIGGER fire" to "C/videos/Zz_9bbbbbbb/video.webm", "Make a fire" to "C/videos/Zz_9aaaaaaa/video.webm", "no page here" to "C/videos/Qq11ccccccc/video.webm"),
            z.documents!!.map { it.title to it.path }
        )
        assertTrue(LibraryPages.list(z).contains("href=\"videos/ab-12345678/video.webm\""))
    }

    @Test
    fun knowsAFrontPageThatIsOnlyAScript() {
        zim("sample.zim").use { z -> assertNull(z.front) }
        zim("script-books.zim").use { z ->
            assertEquals("C/plain/books.html", z.front?.path)
            assertEquals("C/plain/book_the-art-of-fire.html", z.plain(z.lookup("C/index/book_7")!!))
            assertNull(z.plain(z.lookup("C/7.html")!!))
        }
        zim("script-app.zim").use { z ->
            assertNotNull(z.front)
            assertNull(z.front?.path)
            assertTrue(LibraryPages.needsScript(z.text("C/sim.html")))
            assertFalse(LibraryPages.needsScript(z.text("C/about.html")))
            assertTrue(LibraryPages.scriptPage(z).contains("Ready cannot show this item"))
        }
        assertFalse(LibraryPages.needsScript("<script>1</script><body><p>Short</p><a href=\"x\">Next</a></body>"))
    }

    @Test
    fun saysWhatIsWrongWithAnArchive() {
        zim("xz.zim").use { z -> assertTrue(assertThrows(LibraryException::class.java) { z.checkReadable() }.message!!.contains("xz")) }
        val cut = File.createTempFile("cut", ".zim").apply { writeBytes(file("sample.zim").readBytes().let { it.copyOf(it.size - 100) }) }
        assertTrue(assertThrows(LibraryException::class.java) { ZimFile(FileBytes.of(cut)) }.message!!.contains("incomplete"))
        assertThrows(LibraryException::class.java) { ZimFile(FileBytes.of(file("book.epub"))) }
        assertThrows(LibraryException::class.java) { EpubBook(FileBytes.of(file("sample.zim"))) }
    }

    @Test
    fun readsBooks() {
        for (name in listOf("book.epub", "book2.epub")) EpubBook(FileBytes.of(file(name))).use { b ->
            assertEquals("Knots & Ropes", b.title)
            assertEquals("Ana Diaz", b.author)
            assertEquals(listOf("OEBPS/text/one.xhtml", "OEBPS/text/two b.xhtml"), b.spine)
            assertEquals(name, listOf("Bowline/1", "Clove hitch/2"), b.toc.map { "${it.title}/${it.level}" })
            assertEquals("#x", b.toc[1].hash)
            assertEquals("OEBPS/text/two b.xhtml", b.toc[1].path)
            assertEquals("OEBPS/c.png", b.coverPath)
            val page = LibraryPages.prepare(String(b.file(b.spine[0])!!.second), book = true)
            assertTrue(page, page.startsWith("<!doctype html>") && page.contains("<title></title>") && page.contains("<a id=\"x\"></a>") && page.contains("viewport"))
            assertEquals("text/css", b.file("OEBPS/s.css")!!.first)
            assertNull(b.file("nope"))
        }
        assertEquals("OEBPS/img/b c.png", joinPath("OEBPS/text/a.xhtml", "../img/b%20c.png#x"))
        assertEquals("a+b.html", joinPath("x.html", "a+b.html"))
    }

    @Test
    fun turnsPagesIntoText() {
        assertEquals(
            "Boil water & wait — 1 < 2\nOne\nTwo",
            LibraryPages.text("<head><title>No</title><style>p{}</style></head><body><!-- no --><p>Boil&nbsp;water &amp; <b>wait</b> &#8212; 1 < 2</p><script>if (a<b) {}</script><div>One</div><p title=\"a>b\">Two</p>").replace("\n\n", "\n")
        )
        assertEquals("• Salt\n• Rope", LibraryPages.text("<ul><li>Salt</li><li>Rope</li></ul>").replace("\n\n", "\n"))
    }

    @Test
    fun removesWhatWouldLeaveThePage() {
        val s = LibraryPages.prepare("<head><meta http-equiv=\"refresh\" content=\"0;url=https://example.org/\"></head><p>x</p>", dark = true)
        assertFalse(s.contains("example.org"))
        assertTrue(s.contains("invert"))
        assertTrue("a move inside the archive stays", LibraryPages.prepare("<meta http-equiv=\"refresh\" content=\"0;url=Water\">").contains("Water"))
    }

    @Test
    fun everyPageCanBeZoomed() {
        val s = LibraryPages.prepare("<head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\"></head><p>maximum-scale=1 in a text</p>")
        assertEquals("<head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"></head><p>maximum-scale=1 in a text</p>", s)
    }

    @Test
    fun showsThePartAroundTheWords() {
        val s = LibraryPages.excerpt("x ".repeat(200) + "Treating burns with cool water.", "burn water")
        assertTrue(s, s.startsWith("…") && s.contains("**burns**") && s.contains("**water**"))
    }

    @Test
    fun readsTheKiwixCatalogue() {
        val (total, items) = LibraryCatalog.parse(
            """<feed><totalResults>41</totalResults><entry><title>WikiMed &amp; co</title><summary>Medical</summary><language>eng</language><name>wikipedia_en_medicine</name><flavour>mini</flavour><articleCount>72</articleCount>
            <link rel="http://opds-spec.org/image/thumbnail" href="/x.png"/><link rel="http://opds-spec.org/acquisition/open-access" type="application/x-zim" href="https://lb.example.org/a.zim.meta4" length="1234"/><updated>2026-10-01T00:00:00Z</updated></entry>
            <entry><title>No link</title></entry></feed>"""
        )
        assertEquals(41, total)
        assertEquals("https://lb.example.org/a.zim", items.single().url)
        assertEquals("WikiMed & co", items.single().title)
        assertEquals(1234L, items.single().size)
    }

    @Test
    fun suggestionsAreComplete() {
        assertTrue(LibrarySuggestions.ALL.size > 30)
        LibrarySuggestions.ALL.forEach { s ->
            assertTrue(s.key, (s.kiwix != null) != (s.url != null) && s.category in LibrarySuggestions.CATEGORIES && s.url?.startsWith("https://") != false)
        }
        assertEquals(LibrarySuggestions.ALL.size, LibrarySuggestions.ALL.map { it.key }.toSet().size)
    }

    /** Real archives, when READY_ZIMS names a folder with some. */
    @Test
    fun readsRealArchives() {
        val dir = System.getenv("READY_ZIMS")
        assumeTrue(dir != null)
        for (f in File(dir!!).listFiles { x -> x.extension == "zim" }!!.sorted()) ZimFile(FileBytes.of(f)).use { z ->
            val t = System.nanoTime()
            z.checkReadable()
            var chars = 0L
            val n = minOf(300, z.titles.n)
            for (k in 0 until n) z.resolve(z.titles.at((k.toLong() * z.titles.n / n).toInt())).let { if (it.mime.startsWith("text/html")) chars += LibraryPages.text(String(z.content(it))).length }
            println("REAL ${f.name}: ${z.meta("Title")} | ${z.titles.n} pages | main ${z.main?.full} | docs ${z.documents?.size} | $n pages, $chars chars, ${(System.nanoTime() - t) / 1_000_000} ms | ${z.suggest("wat", 3).map { it.title }}")
            assertTrue(f.name, chars > 0 || z.documents != null)
        }
    }
}
