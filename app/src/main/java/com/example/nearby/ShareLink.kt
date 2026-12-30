package com.example.nearby

import android.net.Uri
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * How to reach a phone that shares: its addresses, the code that opens what it shares, and its own Wi-Fi network when it made one. As a web address it is a page
 * any phone can open. What follows the # stays on the phone that opens it: a browser never sends it, and only Ready uses it.
 */
data class ShareLink(val hosts: List<String>, val port: Int, val code: String, val ssid: String = "", val password: String = "") {
    /** What to type in a browser. */
    val page: String get() = "http://${hosts.first()}:$port/"
    val url: String get() = page + "#" + listOfNotNull(
        "c" to code, ("s" to ssid).takeIf { ssid.isNotEmpty() }, ("p" to password).takeIf { password.isNotEmpty() },
        ("h" to hosts.drop(1).joinToString(",")).takeIf { hosts.size > 1 }
    ).joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

    /** Read by the camera of any phone, to join the network. */
    val wifi: String? get() = ssid.takeIf { it.isNotEmpty() }?.let { "WIFI:T:${if (password.isEmpty()) "nopass" else "WPA"};S:${escape(it)};P:${escape(password)};;" }
    private fun escape(s: String) = s.replace(Regex("([\\\\;,:\"])"), "\\\\$1")

    val key: ByteArray get() = keyOf(code)

    companion object {
        const val SCHEME = "ready-share"
        /** The first one to try; any other will do. */
        const val PORT = 47_392
        private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private const val CODE = 16

        fun newCode(): String = NearCrypto.random(CODE).map { LETTERS[(it.toInt() and 0xFF) % LETTERS.length] }.joinToString("")
        fun shown(code: String) = code.chunked(4).joinToString(" ")
        fun keyOf(code: String) = NearCrypto.mac("ready share".toByteArray(), code.toByteArray())
        /** What was typed, as a code; null when it cannot be one. */
        fun cleanCode(s: String): String? = s.uppercase().filter { it.isLetterOrDigit() }.takeIf { c -> c.length == CODE && c.all { it in LETTERS } }

        /** Only addresses of a phone or a home network: a code never sends Ready to a site on the internet. */
        fun isLocal(host: String): Boolean {
            val p = host.split('.').map { n -> n.takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt()?.takeIf { it <= 255 } ?: return false }
            return p.size == 4 && (p[0] == 10 || p[0] == 192 && p[1] == 168 || p[0] == 172 && p[1] in 16..31 || p[0] == 169 && p[1] == 254 || p[0] == 100 && p[1] in 64..127 || p[0] == 127)
        }

        fun parse(text: String): ShareLink? {
            val m = Regex("(?:http|$SCHEME)://([0-9.]+):(\\d{1,5})/?#(.+)", RegexOption.IGNORE_CASE).matchEntire(text.trim()) ?: return null
            val q = m.groupValues[3].split('&').associate { it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("") }
            val hosts = (listOf(m.groupValues[1]) + q["h"].orEmpty().split(',').filter { it.isNotEmpty() }).distinct().filter(::isLocal).take(6)
            val port = m.groupValues[2].toInt()
            return ShareLink(hosts.ifEmpty { return null }, port.takeIf { it in 1..65_535 } ?: return null, cleanCode(q["c"].orEmpty()) ?: return null, q["s"].orEmpty().take(64), q["p"].orEmpty().take(64))
        }

        /** An address and a code typed by hand. */
        fun typed(address: String, code: String): ShareLink? {
            val a = address.trim().removePrefix("http://").trimEnd('/')
            val host = a.substringBefore(':')
            val port = if (':' in a) a.substringAfter(':').toIntOrNull()?.takeIf { it in 1..65_535 } ?: return null else PORT
            return if (isLocal(host)) ShareLink(listOf(host), port, cleanCode(code) ?: return null) else null
        }

        fun of(uri: Uri?): ShareLink? = uri?.takeIf { it.scheme.equals(SCHEME, true) }?.let { parse(it.toString()) }

        /** The dark squares of a QR code, row by row, without a margin. */
        fun qr(text: String): Array<BooleanArray> {
            val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.CHARACTER_SET to "UTF-8"))
            return Array(m.height) { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
        }
    }
}
