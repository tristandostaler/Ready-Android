package com.example.data.local

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.URLDecoder
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

/** One line of a book's contents. */
data class TocEntry(val title: String, val path: String, val hash: String, val level: Int)

private const val MAX_ENTRY = 100L * 1024 * 1024
private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ")

internal fun codePoint(n: Int?): String = if (n != null && n > 0 && n < 0x110000) String(Character.toChars(n)) else ""

/** Replaces the entities of XML text. */
internal fun unxml(s: String): String = Regex("&(#x?[0-9a-f]+|\\w+);", RegexOption.IGNORE_CASE).replace(s) { m ->
    val e = m.groupValues[1]
    if (e[0] != '#') NAMED[e] ?: m.value
    else codePoint(if (e[1] == 'x' || e[1] == 'X') e.substring(2).toIntOrNull(16) else e.substring(1).toIntOrNull())
}
internal fun plainText(s: String) = unxml(s.replace(Regex("<[^>]*>"), " ")).replace(Regex("\\s+"), " ").trim()
internal fun attrOf(tag: String, name: String): String? =
    Regex("(?:^|\\s)${Regex.escape(name)}\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')", RegexOption.IGNORE_CASE).find(tag)
        ?.let { m -> unxml(m.groups[1]?.value ?: m.groups[2]?.value.orEmpty()) }
private fun tags(xml: String, name: String) = Regex("<(?:[\\w-]+:)?$name\\b([^>]*)>", RegexOption.IGNORE_CASE).findAll(xml).map { it.groupValues[1] }.toList()
private fun inner(xml: String, name: String) =
    Regex("<(?:[\\w-]+:)?$name\\b[^>]*>([\\s\\S]*?)</(?:[\\w-]+:)?$name>", RegexOption.IGNORE_CASE).findAll(xml).map { plainText(it.groupValues[1]) }.toList()

/** Decodes %xx in a path, leaving + alone. A bad one is kept as it is. */
internal fun decodePath(s: String): String = runCatching { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

/** Joins a link to the folder of the file it is in: ("OEBPS/text/a.xhtml", "../img/b.png") -> "OEBPS/img/b.png". */
internal fun joinPath(base: String, href: String): String {
    val h = decodePath(href.substringBefore('#'))
    val out = if (h.startsWith("/")) ArrayList() else ArrayList(base.split('/').dropLast(1))
    for (p in h.split('/')) when (p) { ".." -> out.removeLastOrNull(); "", "." -> {}; else -> out.add(p) }
    return out.joinToString("/")
}
private fun hashOf(href: String) = href.indexOf('#').let { if (it < 0) "" else href.substring(it) }

/**
 * Reader for EPUB books: a zip of web pages with a package file that gives the title, the reading order and the contents.
 * Ported from the Hub's `server/epub.mjs`: change both.
 */
class EpubBook(private val bytes: FileBytes) : Closeable {
    private class Packed(val method: Int, val packed: Long, val size: Long, val at: Long)
    private class Item(val path: String, val mime: String, val props: String)

    private val files = HashMap<String, Packed>()
    private val byPath: Map<String, Item>
    val title: String
    val author: String
    val language: String
    val description: String
    /** The chapters in reading order. */
    val spine: List<String>
    val toc: List<TocEntry>
    val coverPath: String?

    init {
        try {
            readDirectory()
            val opfPath = text("META-INF/container.xml")?.let { c -> tags(c, "rootfile").firstOrNull()?.let { attrOf(it, "full-path") } }
            val opf = opfPath?.let(::text) ?: throw LibraryException("That is not an EPUB book")
            if (Regex("<(?:[\\w-]+:)?EncryptedData", RegexOption.IGNORE_CASE).containsMatchIn(text("META-INF/encryption.xml").orEmpty()) && "META-INF/rights.xml" in files) {
                throw LibraryException("This book is copy-protected (DRM): only the store's own app can open it")
            }
            title = inner(opf, "title").firstOrNull().orEmpty()
            author = inner(opf, "creator").filter { it.isNotEmpty() }.joinToString(", ")
            language = inner(opf, "language").firstOrNull().orEmpty()
            description = plainText(inner(opf, "description").firstOrNull().orEmpty())
            val items = LinkedHashMap<String?, Item>()
            for (t in tags(opf, "item")) items[attrOf(t, "id")] = Item(joinPath(opfPath, attrOf(t, "href").orEmpty()), attrOf(t, "media-type").orEmpty(), attrOf(t, "properties").orEmpty())
            byPath = items.values.associateBy { it.path }
            spine = tags(opf, "itemref").mapNotNull { items[attrOf(it, "idref")]?.path }.filter { it in files }
            if (spine.isEmpty()) throw LibraryException("This book has no pages")
            val cover = items.values.firstOrNull { Regex("\\bcover-image\\b").containsMatchIn(it.props) }
                ?: items[tags(opf, "meta").firstOrNull { attrOf(it, "name") == "cover" }?.let { attrOf(it, "content") }]
            coverPath = cover?.takeIf { Regex("^image/(jpeg|png|gif|webp)$").matches(it.mime) && it.path in files }?.path
            toc = contents(opf, items)
        } catch (e: Throwable) {
            bytes.close()
            throw e
        }
    }

    override fun close() = bytes.close()

    private fun readDirectory() {
        val from = (bytes.size - 65557).coerceAtLeast(0)
        val tail = bytes.read(from, 65557)
        fun ByteArray.u16(o: Int) = (this[o].toInt() and 0xff) or ((this[o + 1].toInt() and 0xff) shl 8)
        fun ByteArray.u32(o: Int): Long = u16(o).toLong() or (u16(o + 2).toLong() shl 16)
        var at = tail.size - 22
        while (at >= 0 && tail.u32(at) != 0x06054b50L) at--
        if (at < 0) throw LibraryException("That file is not a complete EPUB book")
        val n = tail.u16(at + 10)
        val len = tail.u32(at + 12)
        val off = tail.u32(at + 16)
        if (off + len > bytes.size || len > MAX_ENTRY) throw LibraryException("That file is not a complete EPUB book")
        val dir = bytes.read(off, len.toInt())
        var p = 0
        for (i in 0 until n) {
            if (p + 46 > dir.size || dir.u32(p) != 0x02014b50L) break
            val nl = dir.u16(p + 28)
            if (p + 46 + nl > dir.size) break
            files[String(dir, p + 46, nl, Charsets.UTF_8)] = Packed(dir.u16(p + 10), dir.u32(p + 20), dir.u32(p + 24), dir.u32(p + 42))
            p += 46 + nl + dir.u16(p + 30) + dir.u16(p + 32)
        }
    }

    private fun get(name: String): ByteArray? {
        val e = files[name] ?: return null
        if (e.size > MAX_ENTRY || e.packed > MAX_ENTRY) throw LibraryException("A file in this book is too large")
        val h = bytes.read(e.at, 30)
        if (h.size < 30 || h[0] != 'P'.code.toByte() || h[1] != 'K'.code.toByte()) throw LibraryException("This book is damaged")
        fun u16(o: Int) = (h[o].toInt() and 0xff) or ((h[o + 1].toInt() and 0xff) shl 8)
        val data = e.at + 30 + u16(26) + u16(28)
        return when (e.method) {
            0 -> bytes.read(data, e.packed.toInt())
            8 -> {
                val inflater = Inflater(true)
                try {
                    val out = ByteArrayOutputStream(e.size.toInt().coerceAtLeast(32))
                    val b = ByteArray(1 shl 14)
                    InflaterInputStream(bytes.stream(data, e.packed), inflater).use { z ->
                        while (true) {
                            val n = z.read(b)
                            if (n < 0) break
                            out.write(b, 0, n)
                            if (out.size() > MAX_ENTRY) throw LibraryException("A file in this book is too large")
                        }
                    }
                    out.toByteArray()
                } catch (x: LibraryException) { throw x } catch (x: IOException) { throw LibraryException("This book is damaged") } finally { inflater.end() }
            }
            else -> throw LibraryException("This book uses a compression Ready cannot read")
        }
    }

    private fun text(name: String): String? = get(name)?.let { String(it, Charsets.UTF_8) }

    /** The contents, from the EPUB 3 nav or the EPUB 2 ncx. */
    private fun contents(opf: String, items: Map<String?, Item>): List<TocEntry> {
        val out = ArrayList<TocEntry>()
        val ic = RegexOption.IGNORE_CASE
        val nav = items.values.firstOrNull { Regex("\\bnav\\b").containsMatchIn(it.props) }
        val navXml = nav?.let { text(it.path) }
        if (navXml != null) {
            val body = Regex("<nav\\b[^>]*(?:epub:)?type\\s*=\\s*[\"'][^\"']*\\btoc\\b[^\"']*[\"'][^>]*>([\\s\\S]*?)</nav>", ic).find(navXml)?.groupValues?.get(1)
                ?: Regex("<nav\\b[^>]*>([\\s\\S]*?)</nav>", ic).find(navXml)?.groupValues?.get(1).orEmpty()
            var level = 0
            for (m in Regex("<(/?)ol\\b[^>]*>|<a\\b([^>]*)>([\\s\\S]*?)</a>", ic).findAll(body)) {
                val a = m.groups[2]?.value
                if (a == null) level += if (m.groups[1]?.value.isNullOrEmpty()) 1 else -1
                else attrOf(a, "href")?.let { out.add(TocEntry(plainText(m.groups[3]?.value.orEmpty()), joinPath(nav.path, it), hashOf(it), level.coerceAtLeast(1))) }
            }
        }
        if (out.isEmpty()) {
            val ncx = items[tags(opf, "spine").firstOrNull()?.let { attrOf(it, "toc") }] ?: items.values.firstOrNull { it.mime == "application/x-dtbncx+xml" }
            val xml = ncx?.let { text(it.path) }.orEmpty()
            var level = 0
            var name = ""
            for (m in Regex("<(/?)(?:[\\w-]+:)?navPoint\\b[^>]*>|<(?:[\\w-]+:)?text\\b[^>]*>([\\s\\S]*?)</(?:[\\w-]+:)?text>|<(?:[\\w-]+:)?content\\b([^>]*)>", ic).findAll(xml)) {
                val t = m.groups[2]?.value
                val c = m.groups[3]?.value
                when {
                    t != null -> name = plainText(t)
                    c != null -> attrOf(c, "src")?.let { if (level > 0) out.add(TocEntry(name, joinPath(ncx!!.path, it), hashOf(it), level)) }
                    else -> level += if (m.groups[1]?.value.isNullOrEmpty()) 1 else -1
                }
            }
        }
        return out.filter { it.title.isNotEmpty() && it.path in files }.take(2000)
    }

    /** A file of the book with its type, or null. */
    fun file(path: String): Pair<String, ByteArray>? = get(path)?.let { (byPath[path]?.mime?.ifEmpty { null } ?: "application/octet-stream") to it }
}
