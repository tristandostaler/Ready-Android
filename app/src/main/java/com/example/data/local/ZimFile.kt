package com.example.data.local

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.InflaterInputStream
import com.github.luben.zstd.ZstdInputStreamNoFinalizer

/** A book or archive that can't be read, with a message for the user. */
class LibraryException(message: String) : IOException(message)

/** Reads a file at any position, from several threads at once: one on the phone, or one on a web site ([RemoteFile]). */
class FileBytes(val size: Long, private val readAt: (ByteBuffer, Long) -> Int, private val owner: Closeable? = null) : Closeable {
    constructor(channel: FileChannel, owner: Closeable? = null) : this(channel.size(), { b, at -> channel.read(b, at) }, Closeable { runCatching { channel.close() }; owner?.close() })

    fun read(offset: Long, length: Int): ByteArray {
        val n = minOf(length.toLong(), size - offset).coerceAtLeast(0).toInt()
        val b = ByteBuffer.allocate(n)
        while (b.hasRemaining()) if (readAt(b, offset + b.position()) <= 0) break
        return if (b.hasRemaining()) b.array().copyOf(b.position()) else b.array()
    }

    /** The bytes from [offset], [length] of them. */
    fun stream(offset: Long, length: Long): InputStream = object : InputStream() {
        var at = offset
        val end = minOf(size, offset + length)
        override fun read(): Int { val b = ByteArray(1); return if (read(b, 0, 1) < 0) -1 else b[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (at >= end) return -1
            val n = readAt(ByteBuffer.wrap(b, off, minOf(len.toLong(), end - at).toInt()), at)
            if (n > 0) at += n
            return n
        }
        override fun skip(n: Long): Long { val k = n.coerceIn(0, end - at); at += k; return k }
        override fun available(): Int = (end - at).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }

    override fun close() { runCatching { owner?.close() } }

    companion object {
        fun of(file: File): FileBytes { val f = RandomAccessFile(file, "r"); return FileBytes(f.channel, f) }
    }
}

private fun ByteArray.u16(o: Int) = (this[o].toInt() and 0xff) or ((this[o + 1].toInt() and 0xff) shl 8)
private fun ByteArray.u32(o: Int): Long = (u16(o).toLong()) or (u16(o + 2).toLong() shl 16)
private fun ByteArray.i64(o: Int): Long = ByteBuffer.wrap(this, o, 8).order(ByteOrder.LITTLE_ENDIAN).long
private fun ByteArray.zero(from: Int): Int { for (i in from until size) if (this[i] == 0.toByte()) return i; return -1 }

private fun compareBytes(a: ByteArray, b: ByteArray): Int {
    for (i in 0 until minOf(a.size, b.size)) { val c = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff); if (c != 0) return c }
    return a.size - b.size
}

/**
 * Reader for ZIM archives, the format of Kiwix (offline Wikipedia, WikiMed, iFixit…). Reads straight from the file, a few
 * kilobytes at a time, so a 100 GB archive opens as fast as a small one. Ported from the Hub's `server/zim.mjs`: change both.
 *
 * A ZIM holds entries (pages, images, styles) sorted by namespace + path, and their contents packed in compressed
 * clusters. Archives since 2021 keep pages in namespace C, metadata in M, the main page in W and lists in X; older
 * ones use A (articles), I (images), - (layout) and M. Paths here always start with the namespace: "C/Water".
 */
class ZimFile(private val bytes: FileBytes) : Closeable {
    class Entry(
        val index: Int, val ns: Char, val path: String, internal val raw: ByteArray, val title: String,
        val redirect: Int?, val mime: String, internal val cluster: Int, internal val blob: Int
    ) {
        val full: String get() = "$ns/$path"
        val isPage: Boolean get() = mime.startsWith("text/html") || mime.startsWith("text/plain") || mime.startsWith("application/pdf")
    }

    /** Where a content is: in [data], or in the archive itself at [at]. */
    class Blob(val data: ByteArray?, val at: Long, val size: Long)

    data class PageRef(val path: String, val title: String)
    data class TitlePage(val total: Int, val offset: Int, val next: Int?, val items: List<PageRef>)
    data class Doc(val title: String, val about: String, val author: String, val path: String, val mime: String)

    class Titles(val n: Int, val number: (Int) -> Int, private val entry: (Int) -> Entry) {
        fun at(i: Int): Entry = entry(number(i))
    }

    val size: Long get() = bytes.size
    val count: Int
    private val clusters: Int
    private val pathPtr: Long
    private val titlePtr: Long
    private val clusterPtr: Long
    private val mainIndex: Long
    private val mimes = ArrayList<String>()
    private val modern: Boolean
    /** Where pages live: C since 2021, A before. */
    val ns: Char

    private val cache = LinkedHashMap<Int, ByteArray>(16, 0.75f, true)
    private var cached = 0L

    init {
        try {
            val h = bytes.read(0, 80)
            if (h.size < 80 || !isZim(h)) throw LibraryException("That is not a ZIM file")
            val n = h.u32(24)
            val c = h.u32(28)
            pathPtr = h.i64(32); titlePtr = h.i64(40); clusterPtr = h.i64(48)
            val mimePtr = h.i64(56)
            mainIndex = h.u32(64)
            val checksum = h.i64(72)
            if (n > Int.MAX_VALUE || c > Int.MAX_VALUE || pathPtr < 0 || clusterPtr < 0 || mimePtr < 0 ||
                clusterPtr + c * 8 > size || pathPtr + n * 8 > size || checksum + 16 > size
            ) throw LibraryException("This ZIM file is incomplete: the download or copy was cut off")
            count = n.toInt(); clusters = c.toInt()
            val m = bytes.read(mimePtr, 64 * 1024)
            var p = 0
            while (p < m.size) { val e = m.zero(p); if (e <= p) break; mimes.add(String(m, p, e - p, Charsets.UTF_8)); p = e + 1 }
            val first = if (count > 0 && entry(0).ns == 'C') 0 else lowerBound('C', "")
            val hasC = first < count && entry(first).ns == 'C'
            modern = hasC && (find('X', "listing/titleOrdered/v1") != null || (find('M', "Title") != null && lowerBound('A', "") == lowerBound('B', "")))
            ns = if (modern) 'C' else 'A'
        } catch (e: Throwable) {
            bytes.close()
            throw e
        }
    }

    override fun close() { synchronized(cache) { cache.clear(); cached = 0 }; bytes.close() }

    /** Directory entry number [i] (in path order). */
    fun entry(i: Int): Entry {
        if (i !in 0 until count) throw LibraryException("That page is not in this archive")
        val at = bytes.read(pathPtr + i * 8L, 8).i64(0)
        var b = bytes.read(at, 512)
        if (b.size < 16) throw LibraryException("This archive is damaged (bad entry)")
        val redirect = b.u16(0) == REDIRECT
        val start = if (redirect) 12 else 16
        var e1 = b.zero(start)
        var e2 = if (e1 < 0) -1 else b.zero(e1 + 1)
        if (e2 < 0) {
            b = bytes.read(at, 70_000)
            e1 = b.zero(start)
            e2 = if (e1 < 0) -1 else b.zero(e1 + 1)
            if (e2 < 0) throw LibraryException("This archive is damaged (bad entry)")
        }
        val raw = b.copyOfRange(start, e1)
        val path = String(raw, Charsets.UTF_8)
        val title = String(b, e1 + 1, e2 - e1 - 1, Charsets.UTF_8).ifEmpty { path }
        val space = (b[3].toInt() and 0xff).toChar()
        return if (redirect) Entry(i, space, path, raw, title, b.u32(8).toInt(), "", 0, 0)
        else Entry(i, space, path, raw, title, null, mimes.getOrNull(b.u16(0)) ?: "application/octet-stream", b.u32(8).toInt(), b.u32(12).toInt())
    }

    /** First entry at or after namespace + path. */
    fun lowerBound(ns: Char, path: String): Int {
        val key = path.toByteArray()
        fun before(i: Int): Boolean { val e = entry(i); return (if (e.ns != ns) e.ns.compareTo(ns) else compareBytes(e.raw, key)) < 0 }
        var lo = 0
        var hi = count
        // Details and lists are a handful of entries at the very end: looking from there reads one place instead of twenty,
        // which matters when the archive is on a web site.
        if (ns == 'M' || ns == 'W' || ns == 'X') {
            var step = 1
            while (hi > 0) {
                val i = (hi - step).coerceAtLeast(0)
                if (before(i)) { lo = i + 1; break }
                hi = i
                step *= 2
            }
        }
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (before(mid)) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun find(ns: Char, path: String): Entry? {
        val i = lowerBound(ns, path)
        return if (i >= count) null else entry(i).takeIf { it.ns == ns && it.path == path }
    }

    /** Follows redirects to the entry that holds the content. */
    fun resolve(e: Entry): Entry {
        var x = e
        var hops = 0
        while (x.redirect != null) {
            if (hops++ > 20) throw LibraryException("This page redirects in a circle")
            x = entry(x.redirect!!)
        }
        return x
    }

    /** Entry for a content path "C/Water" (redirects followed), or null. A path without its namespace is tried in the page namespace. */
    fun lookup(full: String): Entry? {
        val e = (if (full.length >= 2 && full[1] == '/' && full[0] in '!'..'~') find(full[0], full.substring(2)) else null) ?: find(ns, full)
        return e?.let(::resolve)
    }

    private class Cluster(val at: Long, val comp: Int, val wide: Boolean)

    private fun cluster(n: Int): Cluster {
        if (n !in 0 until clusters) throw LibraryException("This archive is damaged (bad cluster)")
        val at = bytes.read(clusterPtr + n * 8L, 8).i64(0)
        val info = bytes.read(at, 1).firstOrNull()?.toInt() ?: throw LibraryException("This archive is damaged (bad cluster)")
        return Cluster(at + 1, info and 15, info and 16 != 0)
    }

    /** Decompressed bytes of a compressed cluster, from a small cache. */
    private fun inflate(n: Int, c: Cluster): ByteArray = synchronized(cache) {
        cache[n]?.let { return it }
        val from = bytes.stream(c.at, Long.MAX_VALUE / 2)
        val input: InputStream = when (c.comp) {
            5 -> ZstdInputStreamNoFinalizer(from)
            2 -> InflaterInputStream(from)
            else -> throw LibraryException(unsupported(c.comp))
        }
        val out = try {
            input.use {
                // The table of offsets at the start says how long the whole is, so nothing past its end is touched.
                val w = if (c.wide) 8 else 4
                val first = readFully(it, ByteArray(w))
                val head = if (c.wide) first.i64(0) else first.u32(0)
                if (head < w || head > MAX_CLUSTER || head % w != 0L) throw LibraryException("This archive is damaged (bad blob)")
                val table = readFully(it, first.copyOf(head.toInt()), w)
                val end = if (c.wide) table.i64(table.size - 8) else table.u32(table.size - 4)
                if (end < head) throw LibraryException("This archive is damaged (bad blob)")
                if (end > MAX_CLUSTER) throw LibraryException("This page is too large to open on a phone")
                readFully(it, table.copyOf(end.toInt()), table.size)
            }
        } catch (e: LibraryException) {
            throw e
        } catch (e: IOException) {
            throw LibraryException("This archive is damaged (a compressed block can't be read)")
        }
        cache[n] = out
        cached += out.size
        val old = cache.entries.iterator()
        while (cached > CACHE_BYTES && old.hasNext()) { val e = old.next(); if (e.key != n) { cached -= e.value.size; old.remove() } }
        out
    }

    private fun readFully(from: InputStream, into: ByteArray, start: Int = 0): ByteArray {
        var at = start
        while (at < into.size) { val n = from.read(into, at, into.size - at); if (n < 0) throw EOFException(); at += n }
        return into
    }

    fun blob(e: Entry): Blob {
        val c = cluster(e.cluster)
        val w = if (c.wide) 8 else 4
        fun off(b: ByteArray, o: Int) = if (c.wide) b.i64(o) else b.u32(o)
        fun check(n: Long) { if (e.blob < 0 || e.blob >= n) throw LibraryException("This archive is damaged (bad blob)") }
        if (c.comp == 0 || c.comp == 1) {
            check(off(bytes.read(c.at, w), 0) / w - 1)
            val p = bytes.read(c.at + e.blob.toLong() * w, w * 2)
            return Blob(null, c.at + off(p, 0), off(p, w) - off(p, 0))
        }
        val data = inflate(e.cluster, c)
        check(off(data, 0) / w - 1)
        val from = off(data, e.blob * w).toInt()
        val to = off(data, (e.blob + 1) * w).toInt()
        if (from < 0 || to < from || to > data.size) throw LibraryException("This archive is damaged (bad blob)")
        return Blob(data.copyOfRange(from, to), 0, (to - from).toLong())
    }

    /** Content of an entry in memory. */
    fun content(e: Entry, max: Int = MAX_CLUSTER): ByteArray {
        val b = blob(e)
        b.data?.let { return it }
        if (b.size > max) throw LibraryException("That file is too large to open")
        return bytes.read(b.at, b.size.toInt())
    }

    /** Content of an entry, or part of it, without loading a large file in memory. */
    fun stream(e: Entry, from: Long = 0, length: Long = Long.MAX_VALUE / 4): InputStream {
        val b = blob(e)
        val n = minOf(length, b.size - from).coerceAtLeast(0)
        return b.data?.let { ByteArrayInputStream(it, from.toInt(), n.toInt()) } ?: bytes.stream(b.at + from, n)
    }

    fun meta(name: String): String? = runCatching {
        find('M', name)?.let { String(content(resolve(it), 1024 * 1024), Charsets.UTF_8).trim().ifEmpty { null } }
    }.getOrNull()

    /** The page an archive opens on. */
    val main: Entry? by lazy {
        val e = (if (mainIndex != NONE && mainIndex < count) entry(mainIndex.toInt()) else null) ?: find('W', "mainPage")
        e?.let(::resolve)
    }

    /** Picture for the shelf. */
    fun icon(): ByteArray? {
        val i = lowerBound('M', "Illustration_")
        val e = (if (i < count) entry(i).takeIf { it.ns == 'M' && it.path.startsWith("Illustration_") } else null) ?: find('-', "favicon") ?: find('I', "favicon.png")
        return e?.let { content(resolve(it), 4 * 1024 * 1024) }?.takeIf { it.isNotEmpty() }
    }

    // ---------------- Titles ----------------

    /** The pages in title order. Only real pages where the archive says which those are. */
    val titles: Titles by lazy {
        val e = if (modern) find('X', "listing/titleOrdered/v1")?.let(::resolve) else null
        if (e != null) {
            val b = blob(e)
            val number = { i: Int -> (b.data?.u32(i * 4) ?: bytes.read(b.at + i * 4L, 4).u32(0)).toInt() }
            Titles((b.size / 4).toInt(), number, ::entry)
        } else if (titlePtr <= 0 || titlePtr + count * 4L > size) {
            Titles(0, { 0 }, ::entry)
        } else {
            // Older archives: the header's list, over every namespace. Pages are the ones in A (or C).
            val all = { i: Int -> bytes.read(titlePtr + i * 4L, 4).u32(0).toInt() }
            fun bound(ns: Char): Int {
                var lo = 0
                var hi = count
                while (lo < hi) { val m = (lo + hi) ushr 1; if (entry(all(m)).ns < ns) lo = m + 1 else hi = m }
                return lo
            }
            val from = bound(ns)
            Titles(bound(ns + 1) - from, { i -> all(from + i) }, ::entry)
        }
    }

    /** Position of the first title at or after [text]. */
    fun titlePosition(text: String): Int {
        val key = text.toByteArray()
        var lo = 0
        var hi = titles.n
        while (lo < hi) { val m = (lo + hi) ushr 1; if (compareBytes(titles.at(m).title.toByteArray(), key) < 0) lo = m + 1 else hi = m }
        return lo
    }

    /** Pages whose title starts with the words typed, whatever their capitals. */
    fun suggest(query: String, limit: Int = 10): List<PageRef> {
        val q = query.replace(Regex("\\s+"), " ").trim()
        if (q.isEmpty()) return emptyList()
        fun cap(s: String) = s.replaceFirstChar { it.uppercase() }
        val low = q.lowercase()
        val seen = HashSet<Int>()
        val out = ArrayList<PageRef>()
        for (v in listOf(q, cap(q), cap(low), low.split(' ').joinToString(" ", transform = ::cap), low, q.uppercase()).distinct()) {
            var i = titlePosition(v)
            var n = 0
            while (i < titles.n && n < limit) {
                val e = titles.at(i)
                if (!e.title.startsWith(v)) break
                val r = resolve(e)
                if (r.isPage && seen.add(r.index)) out.add(PageRef(r.full, e.title))
                i++; n++
            }
        }
        return out.sortedWith(compareBy({ it.title.length }, { it.title })).take(limit)
    }

    /** Part of the alphabetical list, from a letter or a position. */
    fun browse(from: String = "", offset: Int? = null, limit: Int = 100): TitlePage {
        val start = offset?.coerceAtLeast(0) ?: if (from.isNotEmpty()) titlePosition(from) else 0
        val end = minOf(titles.n, start + limit)
        return TitlePage(titles.n, start, end.takeIf { it < titles.n }, (start until end).map { i -> titles.at(i).let { PageRef(it.full, it.title) } })
    }

    /**
     * The documents of an archive that is a collection of files (PDFs, videos) behind a front page made by a script, which
     * Ready does not run. Null for ordinary archives.
     */
    val documents: List<Doc>? by lazy {
        if (!modern) return@lazy null
        channel().ifEmpty { null }?.let { return@lazy it }
        if (titles.n > 10) return@lazy null
        val list = ArrayList<Doc>()
        fun add(e: Entry?, title: String, about: String = "", author: String = "") {
            if (e != null) resolve(e).let { list.add(Doc(title, about, author, it.full, it.mime)) }
        }
        // Collections made with Kiwix's nautilus keep their list in database.js.
        val db = find('C', "database.js")
        if (db != null) {
            for (d in parseDatabase(String(content(resolve(db), 20 * 1024 * 1024), Charsets.UTF_8))) {
                val files = (d["fp"] as? List<*>).orEmpty()
                fun text(k: String) = (d[k] as? String).orEmpty()
                files.forEachIndexed { i, f -> add(find('C', "files/$f"), text("ti").ifEmpty { "$f" } + if (files.size > 1) " (${i + 1})" else "", text("dsc"), text("aut")) }
            }
        }
        if (list.isEmpty() && count < 300_000) {
            var i = lowerBound('C', "")
            while (i < count && list.size < 5000) {
                val e = entry(i++)
                if (e.ns != 'C') break
                if (e.redirect != null || !DOC_MIME.containsMatchIn(e.mime)) continue
                // "videos/how-to-can-food/video.webm" is best named by its folder.
                val parts = e.path.split('/')
                val file = parts.last()
                val name = when {
                    e.title != e.path -> e.title
                    GENERIC_NAME.containsMatchIn(file) && parts.size > 1 -> parts[parts.size - 2]
                    else -> file.replace(Regex("\\.\\w{2,5}$"), "")
                }
                add(e, name.replace(Regex("[-_]+"), " ").trim())
            }
        }
        // Without a list, only an archive that is mostly files is a collection: a small wiki with one PDF keeps its pages.
        if (db == null && list.size < titles.n) list.clear()
        list.ifEmpty { null }
    }

    /**
     * The videos of a channel saved with Kiwix's youtube2zim: "videos/<id>/video.webm", described by "videos/<slug>.json",
     * where the slug ends with the start of the id. "index/<slug>" has the title. Empty for other archives.
     */
    private fun channel(): List<Doc> {
        if (find('C', "channel.json") == null) return emptyList()
        val files = ArrayList<Pair<String, Entry>>()
        val slugs = HashMap<String, MutableList<String>>()
        var i = lowerBound('C', "videos/")
        while (i < count && files.size < 5000) {
            val e = entry(i++)
            if (e.ns != 'C' || !e.path.startsWith("videos/")) break
            val parts = e.path.split('/')
            if (parts.size > 2) { if (e.redirect == null && (e.mime.startsWith("video/") || e.mime.startsWith("audio/"))) files.add(parts[1] to e) }
            else if (parts[1].endsWith(".json")) parts[1].dropLast(5).let { slugs.getOrPut(it.takeLast(4)) { ArrayList() }.add(it) }
        }
        return files.map { (id, e) ->
            val near = slugs[id.take(4)].orEmpty()
            val slug = if (near.size < 2) near.firstOrNull() else near.firstOrNull { s -> find('C', "videos/$s.json")?.let { "\"$id\"" in String(content(resolve(it), 1024 * 1024), Charsets.UTF_8) } == true }
            val title = slug?.let { find('C', "index/$it")?.title }?.takeIf { !it.startsWith("index/") } ?: slug?.dropLast(5)?.replace(Regex("[-_]+"), " ")?.trim() ?: id
            Doc(title, "", "", e.full, e.mime)
        }.sortedBy { d -> Regex("\\d+").replace(d.title.lowercase()) { it.value.padStart(12, '0') } }
    }

    /** What to show in place of a front page that is only a script: [path] is the page the archive offers instead, if any. */
    class Front(val path: String?)

    /** Null when the front page shows something by itself. */
    val front: Front? by lazy {
        val m = main?.takeIf { it.mime.startsWith("text/html") } ?: return@lazy null
        val html = try { String(content(m, 5 * 1024 * 1024), Charsets.UTF_8) } catch (e: LibraryException) { return@lazy null }
        // The maps of maps2zim have a hidden error message in their page.
        if (!LibraryPages.needsScript(html) && meta("Scraper")?.startsWith("maps2zim", true) != true) return@lazy null
        for (block in NOSCRIPT.findAll(html)) for (link in LINK.findAll(block.groupValues[1])) {
            val href = link.groupValues[1]
            if (Regex("^([a-z][a-z0-9+.-]*:|/)", RegexOption.IGNORE_CASE).containsMatchIn(href)) continue
            val path = runCatching { java.net.URI("http://x/" + LibraryPages.encodePath(m.path)).resolve(href).path.removePrefix("/") }.getOrNull() ?: continue
            val e = find(m.ns, path)?.let(::resolve) ?: continue
            if (e.index != m.index && e.mime.startsWith("text/html")) return@lazy Front(e.full)
        }
        Front(null)
    }

    /** The page list of a LibreTexts archive, whose pages a script would draw. Null for other archives. */
    private val book: Textbook? by lazy {
        val e = find('C', "content/shared.json") ?: return@lazy null
        val json = String(content(resolve(e), 64 * 1024 * 1024), Charsets.UTF_8)
        try { Textbook(json) } catch (x: org.json.JSONException) { null } catch (x: NoSuchElementException) { null }
    }

    /** The page of a LibreTexts archive an entry stands for. */
    fun bookPageOf(e: Entry): Textbook.Page? {
        if (e.ns != 'C') return null
        if (e.index == main?.index) return book?.root
        val id = e.path.removePrefix("index/page_")
        return if (id == e.path || id.isEmpty() || !id.all(Char::isDigit)) null else book?.page(id)
    }

    /** The entry that holds the text of a page: itself, or the data of a LibreTexts page. */
    fun textEntry(e: Entry): Entry = bookPageOf(e)?.let { find('C', "content/page_content_${it.id}.json") }?.let(::resolve) ?: e

    /** HTML of a page with its text, for reading, indexing and searching. [whole]: with the title and links to other pages. */
    fun html(e: Entry, max: Int, whole: Boolean = false): String {
        val p = bookPageOf(e) ?: return String(content(e, max), Charsets.UTF_8)
        val data = textEntry(e)
        val body = if (data.index == e.index) null else String(content(data, max), Charsets.UTF_8).let { try { org.json.JSONObject(it).optString("htmlBody") } catch (x: org.json.JSONException) { null } }
        return if (whole) book!!.html(p, body, "../".repeat(e.path.count { it == '/' })) { find('C', "index/page_$it") != null } else Textbook.formulas(body.orEmpty())
    }

    /** The page to show for one that only sends the reader to the script: its plain copy where there is one. */
    fun plain(e: Entry): String? {
        val to = front?.path ?: return null
        val name = e.path.removePrefix("index/")
        if (name == e.path || '/' in name) return null
        val dir = to.substring(2, to.lastIndexOf('/') + 1)
        val slug = java.text.Normalizer.normalize(e.title, java.text.Normalizer.Form.NFKD).replace(Regex("[\\u0300-\\u036f]"), "").lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return listOf(name, "${name.substringBefore('_')}_$slug").firstNotNullOfOrNull { find('C', "$dir$it.html") }?.full
    }

    /** Throws when the archive's pages use a compression Ready does not read. */
    fun checkReadable(samples: Int = 8) {
        val seen = HashSet<Int>()
        fun look(e: Entry?) {
            val r = e?.let(::resolve) ?: return
            if (seen.add(r.cluster)) cluster(r.cluster).comp.let { if (it !in setOf(0, 1, 2, 5)) throw LibraryException(unsupported(it)) }
        }
        look(main)
        val n = titles.n
        if (n > 0) for (k in 0 until samples) look(titles.at((k.toLong() * (n - 1) / 7).toInt()))
        if (seen.isEmpty()) throw LibraryException("This ZIM file has no pages")
    }

    companion object {
        private const val MAGIC = 0x044d495aL
        private const val NONE = 0xffffffffL
        private const val REDIRECT = 0xffff
        private const val MAX_CLUSTER = 128 * 1024 * 1024
        private const val CACHE_BYTES = 24L * 1024 * 1024
        private val NOSCRIPT = Regex("<noscript\\b[^>]*>([\\s\\S]*?)</noscript\\s*>", RegexOption.IGNORE_CASE)
        private val LINK = Regex("<a\\b[^>]*\\shref\\s*=\\s*[\"']([^\"'#?]+)", RegexOption.IGNORE_CASE)
        private val DOC_MIME = Regex("^(application/(pdf|epub)|video/(mp4|webm|ogg)|audio/)")
        private val GENERIC_NAME = Regex("^(video|audio|index|file)\\.", RegexOption.IGNORE_CASE)

        fun isZim(head: ByteArray) = head.size >= 4 && head.u32(0) == MAGIC

        private fun unsupported(c: Int) =
            if (c == 4) "This archive uses the older xz compression, which Ready cannot read. Download a newer version of it (made since 2021)."
            else "This archive uses a compression Ready cannot read. Download a newer version of it."

        /** Reads the list in a nautilus database.js (`var DATABASE = [ {'ti': 'Name', 'fp': ['a.pdf']}, ];`) as data, never as code. */
        internal fun parseDatabase(text: String): List<Map<String, Any?>> {
            var i = text.indexOf('[')
            if (i < 0) return emptyList()
            fun bad(): Nothing = throw IllegalArgumentException("bad list")
            fun ws() { while (i < text.length && (text[i].isWhitespace() || text[i] == ',' || text[i] == ':')) i++ }
            fun value(depth: Int): Any? {
                ws()
                if (depth > 6 || i >= text.length) bad()
                val c = text[i]
                if (c == '[' || c == '{') {
                    i++
                    val list = ArrayList<Any?>()
                    val map = LinkedHashMap<String, Any?>()
                    ws()
                    while (true) {
                        if (i >= text.length) bad()
                        if (text[i] == (if (c == '[') ']' else '}')) break
                        if (c == '[') list.add(value(depth + 1)) else { val k = value(depth + 1).toString(); map[k] = value(depth + 1) }
                        ws()
                    }
                    i++
                    return if (c == '[') list else map
                }
                if (c == '"' || c == '\'') {
                    val out = StringBuilder()
                    i++
                    while (true) {
                        if (i >= text.length) bad()
                        val x = text[i]
                        if (x == c) break
                        if (x != '\\') { out.append(x); i++; continue }
                        val e = text.getOrNull(++i) ?: bad()
                        if (e == 'x' || e == 'u') {
                            val n = if (e == 'x') 2 else 4
                            out.append((text.substring(i + 1, minOf(text.length, i + 1 + n)).toIntOrNull(16) ?: 32).toChar())
                            i += n
                        } else out.append(when (e) { 'n' -> '\n'; 't' -> '\t'; 'r' -> ""; else -> e })
                        i++
                    }
                    i++
                    return out.toString()
                }
                val word = Regex("^[\\w.+-]+").find(text.substring(i, minOf(text.length, i + 40)))?.value ?: bad()
                i += word.length
                return word.takeIf { it !in setOf("null", "None", "undefined") }
            }
            @Suppress("UNCHECKED_CAST")
            return runCatching { (value(0) as List<*>).mapNotNull { it as? Map<String, Any?> } }.getOrDefault(emptyList())
        }
    }
}
