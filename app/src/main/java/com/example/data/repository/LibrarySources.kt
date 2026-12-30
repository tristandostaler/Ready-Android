package com.example.data.repository

import android.net.Uri
import com.example.data.local.EpubBook
import com.example.data.local.LibraryException
import com.example.data.local.LibraryPages
import com.example.data.local.RemoteFile
import com.example.data.local.TocEntry
import com.example.data.local.ZimFile
import com.example.data.model.LibraryHit
import com.example.data.model.LibraryItem
import com.example.data.remote.ReadyApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Response
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.UUID

/** What a link leads to: a page to show, or a file (a PDF, a book) with its own viewer. */
sealed interface LibraryTarget {
    /** [path] is the page's own path, redirects followed: links on it start from there. */
    data class Page(val path: String) : LibraryTarget
    data class Document(val path: String, val mime: String, val title: String) : LibraryTarget
}

/** A page, picture or style for the reader. [from] is set when only a part was asked for. */
class LibraryContent(val mime: String, val stream: InputStream, val size: Long? = null, val from: Long? = null, val total: Long? = null)

/** Something the reader shows page by page. [load] is called by the reader's own threads, the others may take a while. */
interface LibrarySource {
    val key: String
    val title: String
    val kind: String
    val toc: List<TocEntry> get() = emptyList()
    /** The chapters of a book in order; empty for an archive. */
    val spine: List<String> get() = emptyList()
    suspend fun home(): String
    suspend fun find(path: String): LibraryTarget
    fun load(path: String, from: Long? = null, to: Long? = null, dark: Boolean = false): LibraryContent?
    /** Copies a file of an archive into the cache, for its viewer. */
    suspend fun extract(doc: LibraryTarget.Document): File
    suspend fun titles(from: String, offset: Int?): ZimFile.TitlePage = ZimFile.TitlePage(0, 0, null, emptyList())
    suspend fun search(query: String): List<LibraryHit> = emptyList()
}

private const val HTML = "text/html; charset=utf-8"
private val SHOWN = Regex("^(text|image|audio|video|font)/|^application/(x-)?(javascript|json|ld\\+json|xml|xhtml\\+xml|font|font-.*|vnd\\.ms-fontobject)\\b")

private fun html(s: String) = s.toByteArray().let { LibraryContent(HTML, ByteArrayInputStream(it), it.size.toLong()) }

internal fun cacheFile(dir: File, mime: String): File {
    dir.mkdirs()
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 24 * 3600_000L }?.forEach { it.delete() }
    return File(dir, "${UUID.randomUUID()}.${if ("pdf" in mime) "pdf" else if ("epub" in mime) "epub" else "bin"}")
}

/** An archive: on this phone, or a [preview] of one on its web site. */
class ZimSource(private val library: PhoneLibrary, private val zim: ZimFile, override val key: String, override val title: String, private val preview: Boolean = false) : LibrarySource {
    override val kind = "zim"

    override suspend fun home() = zim.main?.full ?: zim.titles.takeIf { it.n > 0 }?.at(0)?.let { zim.resolve(it).full } ?: throw LibraryException("This archive has no pages")

    override suspend fun find(path: String): LibraryTarget {
        val asked = zim.lookup(path) ?: throw LibraryException("That page is not in this archive")
        val e = instead(asked)?.let(zim::lookup) ?: asked
        return if (SHOWN.containsMatchIn(e.mime)) LibraryTarget.Page(e.full)
        else LibraryTarget.Document(e.full, e.mime, zim.documents?.firstOrNull { it.path == e.full }?.title ?: e.title)
    }

    /** The page the archive offers in place of one that is only a script. */
    private fun instead(e: ZimFile.Entry): String? =
        if (!e.mime.startsWith("text/html") || zim.documents != null) null else if (e.index == zim.main?.index) zim.front?.path else zim.plain(e)

    override fun load(path: String, from: Long?, to: Long?, dark: Boolean): LibraryContent? {
        val asked = zim.lookup(path) ?: return null
        val e = instead(asked)?.let(zim::lookup) ?: asked
        // The front page of a collection is made by a script that is not run here: show the same list without it.
        if (zim.documents != null && e.index == zim.main?.index) return html(LibraryPages.list(zim, dark))
        if (zim.bookPageOf(e) != null) return html(LibraryPages.prepare(zim.html(e, 50_000_000, whole = true), book = true, dark = dark))
        if (e.mime.startsWith("text/html")) {
            val page = String(zim.content(e, 50_000_000), Charsets.UTF_8)
            if (zim.documents == null && zim.front != null && (e.index == zim.main?.index || LibraryPages.needsScript(page))) return html(if (com.example.data.local.ZimMap.isMap(zim)) LibraryPages.mapPage(zim, dark) else LibraryPages.scriptPage(zim, dark))
            return html(LibraryPages.prepare(page, dark = dark))
        }
        val size = zim.blob(e).size
        if (from == null) return LibraryContent(e.mime, zim.stream(e), size)
        val end = minOf(to ?: (size - 1), size - 1)
        return LibraryContent(e.mime, zim.stream(e, from, end - from + 1), (end - from + 1).coerceAtLeast(0), from, size)
    }

    override suspend fun extract(doc: LibraryTarget.Document): File {
        val e = zim.lookup(doc.path) ?: throw LibraryException("That file is not in this archive")
        return cacheFile(library.opened, doc.mime).also { f -> zim.stream(e).use { i -> f.outputStream().use { i.copyTo(it) } } }
    }

    override suspend fun titles(from: String, offset: Int?): ZimFile.TitlePage = zim.documents?.let { docs ->
        val all = docs.sortedBy { it.title.lowercase() }.filter { it.title.lowercase() >= from.lowercase() }
        ZimFile.TitlePage(docs.size, 0, null, all.map { ZimFile.PageRef(it.path, it.title) })
    } ?: zim.browse(from, offset)

    override suspend fun search(query: String): List<LibraryHit> {
        if (!preview) return library.search(query, key)
        // Its text has no index before it is downloaded: titles only.
        val words = LibraryPages.words(query)
        return withContext(Dispatchers.IO) {
            zim.documents?.filter { d -> words.all { it in "${d.title} ${d.about}".lowercase() } }?.map { LibraryHit(key, title, kind, it.title, it.about, it.path) }
                ?: zim.suggest(query, 30).map { LibraryHit(key, title, kind, it.title, path = it.path) }
        }
    }
}

/** A book, from the library or from inside an archive. */
class EpubSource(private val book: EpubBook, override val key: String, override val title: String, private val library: PhoneLibrary?) : LibrarySource {
    override val kind = "epub"
    override val toc = book.toc
    override val spine = book.spine
    override suspend fun home() = book.spine.first()
    override suspend fun find(path: String): LibraryTarget = if (book.file(path) != null) LibraryTarget.Page(path) else throw LibraryException("That page is not in this book")
    override fun load(path: String, from: Long?, to: Long?, dark: Boolean): LibraryContent? {
        val (mime, data) = book.file(path) ?: return null
        return if ("html" in mime) html(LibraryPages.prepare(String(data, Charsets.UTF_8), book = true, dark = dark)) else LibraryContent(mime, ByteArrayInputStream(data), data.size.toLong())
    }
    override suspend fun extract(doc: LibraryTarget.Document): File = throw LibraryException("That file is not in this book")
    override suspend fun search(query: String) = library?.search(query, key).orEmpty()
}

/** A web page, a text, a recording or a video: one file. */
class FileSource(private val file: File, override val key: String, override val title: String, override val kind: String) : LibrarySource {
    private val mime = when (file.extension) { "mp4", "m4v" -> "video/mp4"; "webm" -> "video/webm"; "ogg", "oga" -> "audio/ogg"; "wav" -> "audio/wav"; "m4a" -> "audio/mp4"; "flac" -> "audio/flac"; else -> "audio/mpeg" }
    override suspend fun home() = "page"
    override suspend fun find(path: String): LibraryTarget = if (path == "page") LibraryTarget.Page(path) else throw LibraryException("That page is not on this phone")
    override fun load(path: String, from: Long?, to: Long?, dark: Boolean): LibraryContent? = when {
        path == "page" && kind == "html" -> html(LibraryPages.prepare(file.readText(), dark = dark))
        path == "page" && kind == "text" -> html(LibraryPages.prepare("<html><head></head><body><pre style=\"white-space:pre-wrap;font:inherit\">${LibraryPages.escape(file.readText())}</pre></body></html>", book = true, dark = dark))
        path == "page" -> html("<!doctype html><meta name=\"viewport\" content=\"width=device-width\"><style>body{margin:0;background:#000;color:#fff;font-family:sans-serif}video{width:100%;max-height:95vh}</style><video controls src=\"media\"></video><p style=\"padding:0 1rem\">${LibraryPages.escape(title)}</p>")
        path == "media" && kind == "media" -> {
            val size = file.length()
            val start = from ?: 0
            val end = minOf(to ?: (size - 1), size - 1)
            val input = file.inputStream().also { s -> s.channel.position(start) }
            LibraryContent(mime, input, end - start + 1, from, size)
        }
        else -> null
    }
    override suspend fun extract(doc: LibraryTarget.Document): File = throw LibraryException("That file is not on this phone")
}

/** An archive, book or page read from the Hub, without a copy on this phone. */
private const val MEDIA_PIECE = 4L * 1024 * 1024

class HubSource(private val library: PhoneLibrary, private val item: LibraryItem, private val details: JSONObject) : LibrarySource {
    override val key = item.key
    override val title = item.title
    override val kind = item.kind
    private val base = "/api/library/${item.id}/content/"
    override val spine = details.optJSONArray("spine")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
    override val toc = details.optJSONArray("toc")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.filter { it.optString("path").isNotEmpty() }.map { TocEntry(it.optString("title"), it.optString("path"), it.optString("hash"), it.optInt("level", 1)) }
    }.orEmpty()
    /** The page [find] just got, for the [load] that follows. */
    @Volatile private var last: Triple<String, String, ByteArray>? = null

    override suspend fun home() = if (kind == "html") "" else details.optString("main").takeIf { it.isNotEmpty() && it != "null" } ?: titles("", null).items.firstOrNull()?.path ?: throw LibraryException("This archive has no pages")

    private fun pathOf(r: Response): String = Uri.decode(r.request.url.encodedPath.substringAfter(base, ""))

    override suspend fun find(path: String): LibraryTarget {
        val (real, mime, data) = library.hubGet(base + LibraryPages.encodePath(path)) { r -> Triple(pathOf(r), r.header("Content-Type").orEmpty(), if (r.header("Content-Type").orEmpty().startsWith("text/html")) r.body!!.bytes() else ByteArray(0)) }
        if (!mime.startsWith("text/html")) return LibraryTarget.Page(real)
        // The Hub answers with a stand-in page for a file that has its own viewer.
        val start = String(data, 0, minOf(data.size, 2000), Charsets.UTF_8)
        Regex("<meta name=\"ready-file\" content=\"([^\"]*)\"><title>([^<]*)</title>").find(start)?.let { m -> return LibraryTarget.Document(real, com.example.data.local.unxml(m.groupValues[1]), com.example.data.local.unxml(m.groupValues[2])) }
        last = Triple(real, mime, data)
        return LibraryTarget.Page(real)
    }

    override fun load(path: String, from: Long?, to: Long?, dark: Boolean): LibraryContent? {
        fun page(data: ByteArray) = html(LibraryPages.prepare(String(data, Charsets.UTF_8), dark = dark))
        last?.takeIf { it.first == path }?.let { last = null; return page(it.third) }
        // A film is asked for "from here to the end": it goes piece by piece, as a piece is in memory here. The player asks for the next.
        val headers = if (from != null) mapOf("Range" to "bytes=$from-${minOf(to ?: Long.MAX_VALUE, from + MEDIA_PIECE - 1)}") else emptyMap()
        return try {
            runBlocking {
                library.hubGet(base + LibraryPages.encodePath(path), headers) { r ->
                    val mime = r.header("Content-Type").orEmpty()
                    if ((r.body?.contentLength() ?: 0) > 100_000_000) throw LibraryException("Copy this to the phone to play it")
                    val data = r.body!!.bytes()
                    if (mime.startsWith("text/html")) page(data)
                    else LibraryContent(mime, ByteArrayInputStream(data), data.size.toLong(), if (r.code == 206) from else null, r.header("Content-Range")?.substringAfter('/')?.toLongOrNull())
                }
            }
        } catch (e: ReadyApiException) { null } catch (e: java.io.IOException) { null } catch (e: IllegalStateException) { null }
    }

    override suspend fun extract(doc: LibraryTarget.Document): File = cacheFile(library.opened, doc.mime).also { f ->
        library.hubGet(base + LibraryPages.encodePath(doc.path) + "?raw=1") { r -> f.outputStream().use { r.body!!.byteStream().copyTo(it) } }
    }

    override suspend fun titles(from: String, offset: Int?): ZimFile.TitlePage {
        if (kind != "zim") return super.titles(from, offset)
        val o = library.hubGet("/api/library/${item.id}/titles?from=${Uri.encode(from)}" + (offset?.let { "&offset=$it" } ?: "")) { JSONObject(it.body!!.string()) }
        val a = o.getJSONArray("items")
        return ZimFile.TitlePage(o.optInt("total"), o.optInt("offset"), if (o.isNull("next")) null else o.optInt("next"), (0 until a.length()).map { i -> a.getJSONObject(i).let { ZimFile.PageRef(it.getString("path"), it.getString("title")) } })
    }

    override suspend fun search(query: String) = library.search(query, key)
}

/** Opens an item for the reader. PDFs and pictures have the file viewer instead: [PhoneLibrary.fileOf]. */
suspend fun PhoneLibrary.source(item: LibraryItem): LibrarySource = when {
    item.onHub -> HubSource(this, item, hubGet("/api/library/${item.id}") { JSONObject(it.body!!.string()) })
    item.kind == "zim" -> ZimSource(this, zim(item), item.key, item.title)
    item.kind == "epub" -> EpubSource(epub(item), item.key, item.title, this)
    else -> FileSource(fileOf(item).takeIf { it.isFile } ?: throw LibraryException("The file is no longer on this phone. Delete the item and add it again."), item.key, item.title, item.kind)
}

/**
 * An item of the web opened before it is downloaded: pages of an archive or a book are read from its site as they are
 * shown ([source]); smaller things (a PDF, a picture, a text) are in the cache until it is closed ([file]).
 */
class LibraryPreview(val title: String, val kind: String, val size: Long, val source: LibrarySource?, val file: File?, private val remote: RemoteFile) : Closeable {
    override fun close() { remote.close(); file?.delete() }
}
