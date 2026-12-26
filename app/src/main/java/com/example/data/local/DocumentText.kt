package com.example.data.local

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * Text of the receipts and warranties that are not PDFs: saved emails, web pages and text files. Emails follow the Hub's
 * `server/textfiles.mjs`. Nothing here opens or runs the content, it only decodes it.
 */
object DocumentText {
    private val IC = RegexOption.IGNORE_CASE
    private val SPACES = Regex("[ \\t\\u00a0]+")

    /** Null for a file without text to read, such as a photo. [asIs] leaves the spacing of a plain text file alone. */
    fun of(bytes: ByteArray, ext: String, asIs: Boolean = false): String? {
        if (bytes.take(512).any { it == 0.toByte() }) return null
        val start = String(bytes, 0, minOf(bytes.size, 2048), Charsets.ISO_8859_1).trimStart('\uFEFF', '\u00ef', '\u00bb', '\u00bf', ' ', '\r', '\n', '\t')
        return when {
            ext == "eml" || looksLikeEmail(start) -> email(String(bytes, Charsets.ISO_8859_1))
            ext == "html" || ext == "htm" || Regex("^<(!doctype html|html|head|body)", IC).containsMatchIn(start) -> LibraryPages.text(String(bytes, Charsets.UTF_8))
            else -> String(bytes, Charsets.UTF_8).let { if (asIs) it else tidy(it) }
        }
    }

    /** The Hub's answer does not always say that a file is an email. */
    private fun looksLikeEmail(start: String): Boolean {
        val lines = start.lines()
        if (!Regex("^[A-Za-z][A-Za-z0-9-]*:").containsMatchIn(lines.first())) return false
        val head = lines.takeWhile { it.isNotEmpty() }
        return listOf("from", "to", "subject", "date", "received", "mime-version", "message-id").count { k -> head.any { it.startsWith("$k:", ignoreCase = true) } } >= 3
    }

    private fun tidy(s: String) = s.replace("\r\n", "\n").replace('\r', '\n').replace(SPACES, " ").replace(Regex(" *\\n *"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim('\uFEFF', ' ', '\n')

    private fun decode(b: ByteArray, charset: String): String = String(b, runCatching { Charset.forName(charset.trim()) }.getOrDefault(Charsets.UTF_8))
    private fun base64(s: String): ByteArray = runCatching { android.util.Base64.decode(s, android.util.Base64.DEFAULT) }.getOrDefault(ByteArray(0))

    private fun quotedPrintable(s: String): ByteArray {
        val out = ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '=') {
                if (s.startsWith("\r\n", i + 1)) { i += 3; continue }
                if (s.startsWith("\n", i + 1)) { i += 2; continue }
                val n = if (i + 2 < s.length && s[i + 1].isLetterOrDigit()) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (n != null) { out.write(n); i += 3; continue }
            }
            out.write(c.code)
            i++
        }
        return out.toByteArray()
    }

    /** Encoded words in headers: =?UTF-8?B?...?= and =?ISO-8859-1?Q?...?=. */
    private val WORD = Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=(\\s+(?==\\?))?")
    private fun header(s: String) = WORD.replace(s) { m ->
        val (charset, kind, text) = m.destructured
        decode(if (kind.equals("b", true)) base64(text) else quotedPrintable(text.replace('_', ' ')), charset.substringBefore('*'))
    }

    private fun split(raw: String): Pair<Map<String, String>, String> {
        val m = Regex("\\r?\\n\\r?\\n").find(raw)
        val head = if (m != null) raw.substring(0, m.range.first) else raw
        val out = LinkedHashMap<String, String>()
        for (line in head.replace(Regex("\\r?\\n[ \\t]+"), " ").lines()) {
            val i = line.indexOf(':')
            if (i > 0) line.substring(0, i).trim().lowercase().let { k -> if (k !in out) out[k] = line.substring(i + 1).trim() }
        }
        return out to if (m != null) raw.substring(m.range.last + 1) else ""
    }

    private fun param(header: String, name: String) =
        Regex("$name\\s*=\\s*(?:\"([^\"]*)\"|([^;\\s]+))", IC).find(header)?.let { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }.orEmpty()

    /** The first plain text and the first HTML of a message. */
    private class Body { var text = ""; var html = "" }

    private fun part(raw: String, depth: Int, out: Body) {
        if (depth > 8) return
        val (headers, body) = split(raw)
        val typeHeader = headers["content-type"] ?: "text/plain"
        val type = typeHeader.lowercase()
        when {
            type.startsWith("multipart/") -> {
                val boundary = param(typeHeader, "boundary").ifEmpty { return }
                body.split(Regex("\\r?\\n?--${Regex.escape(boundary)}(?:--)?[ \\t]*\\r?\\n?")).forEach { if (it.isNotBlank()) part(it, depth + 1, out) }
            }
            type.startsWith("message/rfc822") -> part(body, depth + 1, out)
            headers["content-disposition"].orEmpty().contains("attachment", true) -> {}
            type.startsWith("text/html") && out.html.isEmpty() -> out.html = body(headers, typeHeader, body)
            type.startsWith("text/plain") && out.text.isEmpty() -> out.text = body(headers, typeHeader, body)
        }
    }

    private fun body(headers: Map<String, String>, type: String, body: String): String = decode(
        when (headers["content-transfer-encoding"].orEmpty().trim().lowercase()) {
            "base64" -> base64(body)
            "quoted-printable" -> quotedPrintable(body)
            else -> body.toByteArray(Charsets.ISO_8859_1)
        },
        param(type, "charset").ifEmpty { "utf-8" }
    )

    private fun email(raw: String): String {
        val headers = split(raw).first
        val body = Body().also { part(raw, 0, it) }
        val head = listOf("subject", "from", "to", "date").mapNotNull { k -> headers[k]?.let { "${k.replaceFirstChar(Char::uppercase)}: ${header(it)}" } }
        return (head.joinToString("\n") + "\n\n" + if (body.text.isNotBlank()) tidy(body.text) else LibraryPages.text(body.html)).trim()
    }
}
