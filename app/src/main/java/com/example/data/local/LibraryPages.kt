package com.example.data.local

import java.net.URLEncoder

/** Making pages of books and archives fit to show, and finding words in them. Ported from the Hub's `server/library.mjs`. */
object LibraryPages {
    private val IC = RegexOption.IGNORE_CASE
    private val VOID = Regex("^(area|base|br|col|embed|hr|img|input|link|meta|param|source|track|wbr)$", IC)
    private val SVG = Regex("^(path|circle|rect|line|polygon|polyline|ellipse|use|image|stop)$", IC)
    private val META_VIEWPORT = Regex("<meta\\b[^>]*name\\s*=\\s*[\"']?viewport[^>]*>", IC)
    private val NO_ZOOM = Regex("[,;]?\\s*(?:user-scalable|minimum-scale|maximum-scale)\\s*=\\s*[\\w.-]+", IC)
    private val META_REFRESH = Regex("<meta\\b[^>]*http-equiv\\s*=\\s*[\"']?refresh[^>]*>", IC)
    private val HEAD_END = Regex("</head\\s*>", IC)
    private const val READER_CSS = "body{max-width:46rem;margin:0 auto!important;padding:1rem 1.1rem 4rem!important;line-height:1.55;overflow-wrap:break-word}img,svg,video{max-width:100%;height:auto}"
    private const val DARK_CSS = "html{background:#fff;filter:invert(.91) hue-rotate(180deg)}img,video,canvas,svg image{filter:invert(1) hue-rotate(180deg)}"

    /**
     * What a page may do, sent with every page: no scripts, no frames, no forms and nothing from outside its own archive.
     * The reader refuses such requests too; this holds even if one slips past it.
     */
    const val POLICY = "default-src 'self' data: blob:; script-src 'none'; style-src 'self' 'unsafe-inline' data:; connect-src 'none'; frame-src 'none'; form-action 'none'; object-src 'none'"

    fun escape(s: String) = buildString { for (c in s) if (c in "&<>\"") append("&#").append(c.code).append(';') else append(c) }

    /** A path as part of an address: every piece encoded, slashes kept. */
    fun encodePath(path: String) = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /** A stored page made fit to show. [book]: a page of an EPUB, which is XHTML without a layout of its own. */
    fun prepare(html: String, book: Boolean = false, dark: Boolean = false): String {
        var s = META_REFRESH.replace(html) { if (Regex("url\\s*=\\s*[\"']?\\s*(?:[a-z][a-z0-9+.-]*:|//)", IC).containsMatchIn(it.value)) "" else it.value }
        // Some pages forbid zooming, which helps nobody on a phone.
        s = META_VIEWPORT.replace(s) { NO_ZOOM.replace(it.value, "") }
        var extra = if (dark) "<style>$DARK_CSS</style>" else ""
        if (book) {
            s = s.replace(Regex("^\\s*<\\?xml[^>]*\\?>"), "").replaceFirst(Regex("<!DOCTYPE[^>]*>", IC), "")
            // "<a id='x'/>" is a whole element in XHTML but only an opening tag in HTML.
            s = Regex("<([a-z][\\w-]*)([^<>]*)/>", IC).replace(s) { m ->
                val tag = m.groupValues[1]
                if (VOID.matches(tag) || SVG.matches(tag)) m.value else "<$tag${m.groupValues[2]}></$tag>"
            }
            extra = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>$READER_CSS</style>$extra"
        }
        if (extra.isNotEmpty()) {
            val head = HEAD_END.find(s)
            s = if (head != null) s.substring(0, head.range.first) + extra + s.substring(head.range.first) else if (book) extra + s else s + extra
        }
        return if (book) "<!doctype html>\n$s" else s
    }

    /** The list shown in place of the front page of a collection of files, which needs a script. */
    fun list(zim: ZimFile, dark: Boolean = false): String {
        val icons = mapOf("pdf" to "📄", "epub" to "📖", "video" to "🎬", "audio" to "🎧")
        val up = "../".repeat((zim.main?.path ?: "").count { it == '/' })
        val items = zim.documents.orEmpty().joinToString("") { d ->
            val icon = icons.entries.firstOrNull { it.key in d.mime }?.value.orEmpty()
            "<li><a href=\"$up${escape(encodePath(d.path.drop(2)))}\"><b>$icon ${escape(d.title)}</b></a>" +
                (if (d.author.isNotEmpty()) " <small>${escape(d.author)}</small>" else "") + (if (d.about.isNotEmpty()) "<br>${escape(d.about)}" else "") + "</li>"
        }
        return "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>${escape(zim.meta("Title") ?: "Contents")}</title>" +
            "<style>${READER_CSS}body{font-family:sans-serif}ul{list-style:none;padding:0}li{padding:.7rem 0;border-top:1px solid #ddd}small{color:#666}${if (dark) DARK_CSS else ""}</style>" +
            "<h1>${escape(zim.meta("Title").orEmpty())}</h1><p>${escape(zim.meta("Description").orEmpty())}</p><ul>$items</ul>"
    }

    private val NOT_SHOWN = Regex("<(script|style|noscript|head|title)\\b[\\s\\S]*?</\\1\\s*>", IC)
    private val SOMETHING = Regex("<(a|img|picture|svg|video|audio|object|iframe|input|table)\\b", IC)

    /** Whether a page is empty until its script has run. */
    fun needsScript(html: String): Boolean {
        if (!html.contains("<script", ignoreCase = true) || META_REFRESH.containsMatchIn(html)) return false
        val body = html.replace(Regex("<!--[\\s\\S]*?-->"), "").replace(NOT_SHOWN, "")
        return !SOMETHING.containsMatchIn(body) && body.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().length < 80
    }

    /** Shown in place of the page of a map, before it is downloaded: a map in the library opens on the offline map. */
    fun mapPage(zim: ZimFile, dark: Boolean = false): String = notePage(
        zim, dark, "<p>${escape(zim.meta("Description").orEmpty())}</p><p><b>\uD83D\uDDFA\uFE0F This is a map.</b></p>" +
            "<p>It cannot be looked at here, but once it is downloaded it opens on <b>Offline maps</b>, with your places, your position and the route planner.</p>"
    )

    /** Shown in place of a page that is only a script. */
    fun scriptPage(zim: ZimFile, dark: Boolean = false): String = notePage(
        zim, dark, "<p><b>Ready cannot show this item.</b></p>" +
            "<p>It is made as an app: its pages are drawn by scripts (JavaScript), and Ready never runs scripts from downloaded files, to keep your data safe. Downloading it will not change that.</p>" +
            "<p>To use it, open its file (.zim) in the free Kiwix app, from kiwix.org.</p>"
    )

    private fun notePage(zim: ZimFile, dark: Boolean, text: String): String {
        val title = escape(zim.meta("Title").orEmpty())
        return "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>${title.ifEmpty { "Cannot be shown" }}</title>" +
            "<style>${READER_CSS}body{font-family:sans-serif}${if (dark) DARK_CSS else ""}</style><h1>$title</h1>$text"
    }

    private val SKIPPED = setOf("script", "style", "head", "title", "template", "noscript")
    private val BLOCKS = setOf("p", "div", "tr", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "section", "article", "header", "footer", "blockquote", "br", "dt", "dd", "td", "th")
    private val ENTITIES = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "euro" to "€", "pound" to "£", "copy" to "©", "reg" to "®", "ndash" to "–", "mdash" to "—", "hellip" to "…", "deg" to "°", "times" to "×")

    /** Readable text of a page: block elements become line breaks. One pass without regular expressions: whole archives go through it. */
    fun text(html: String): String {
        val out = StringBuilder(html.length / 3)
        var i = 0
        val n = html.length
        var space = false
        var line = 0 // line breaks waiting
        fun put(c: Char) {
            if (c.isWhitespace() || c == '\u00a0') { space = true; return }
            if (out.isNotEmpty()) { if (line > 0) repeat(minOf(line, 2)) { out.append('\n') } else if (space) out.append(' ') }
            line = 0; space = false
            out.append(c)
        }
        while (i < n) {
            val c = html[i]
            if (c == '<') {
                if (html.startsWith("<!--", i)) { val e = html.indexOf("-->", i + 4); i = if (e < 0) n else e + 3; continue }
                val next = html.getOrElse(i + 1) { ' ' }
                if (!next.isLetter() && next != '/' && next != '!' && next != '?') { put(c); i++; continue }
                val closing = next == '/'
                var k = i + if (closing) 2 else 1
                val from = k
                while (k < n && html[k].isLetterOrDigit()) k++
                val name = html.substring(from, k).lowercase()
                // The end of the tag; a > inside quotes does not count.
                var quote = 0.toChar()
                while (k < n) { val x = html[k]; if (quote != 0.toChar()) { if (x == quote) quote = 0.toChar() } else if (x == '"' || x == '\'') quote = x else if (x == '>') break; k++ }
                i = minOf(n, k + 1)
                if (!closing && name in SKIPPED && html.getOrNull(k - 1) != '/') {
                    val e = html.indexOf("</$name", i, ignoreCase = true)
                    if (e >= 0) i = (html.indexOf('>', e).takeIf { it >= 0 } ?: (n - 1)) + 1 else if (name != "head") i = n
                }
                if (name in BLOCKS) { line++; if (!closing && name == "li") { put('•'); space = true } }
                continue
            }
            if (c == '&') {
                val e = html.indexOf(';', i + 1)
                if (e in i + 2..i + 10) {
                    val name = html.substring(i + 1, e)
                    val s = if (name[0] == '#') codePoint(if (name.getOrNull(1) == 'x' || name.getOrNull(1) == 'X') name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()) else ENTITIES[name.lowercase()]
                    if (s != null) { s.forEach(::put); i = e + 1; continue }
                }
            }
            put(c)
            i++
        }
        return out.toString()
    }

    private val WORD = Regex("[\\p{L}\\p{N}]+")

    /** The words of a search, without single letters. */
    fun words(q: String): List<String> = WORD.findAll(q.lowercase()).map { it.value }.filter { it.length > 1 || it[0].isDigit() }.distinct().take(12).toList()

    /** A word without its ending, so that "burn" also finds "burns" and "burning". */
    fun stem(w: String): String {
        if (w.length <= 4 || w[0].isDigit()) return w
        for (end in listOf("ings", "ing", "ies", "ied", "es", "ed", "ly", "s", "e", "y")) if (w.endsWith(end) && w.length - end.length >= 4) return w.dropLast(end.length)
        return w
    }

    /** Part of a text around the first word found, with ** around matches. */
    fun excerpt(body: String, query: String, length: Int = 200): String {
        val flat = body.replace(Regex("\\s+"), " ")
        val stems = words(query).map { stem(it) }
        if (stems.isEmpty()) return flat.take(length)
        val hits = WORD.findAll(flat).filter { m -> val w = m.value.lowercase(); stems.any { w.startsWith(it) } }
        val from = ((hits.firstOrNull()?.range?.first ?: 0) - 60).coerceAtLeast(0)
        val part = flat.substring(from, minOf(flat.length, from + length))
        val marked = WORD.replace(part) { m -> val w = m.value.lowercase(); if (stems.any { w.startsWith(it) }) "**${m.value}**" else m.value }
        return (if (from > 0) "…" else "") + marked + if (from + length < flat.length) "…" else ""
    }
}
