package com.example.nearby

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

/** A file that goes along. [open] gives its content from a position on. */
class ShareFile(val name: String, val size: Long, val open: (from: Long) -> InputStream) {
    companion object {
        fun of(name: String, f: File) = ShareFile(name, f.length()) { from -> f.inputStream().also { it.channel.position(from) } }
        fun of(name: String, b: ByteArray) = ShareFile(name, b.size.toLong()) { from -> ByteArrayInputStream(b, from.toInt(), b.size - from.toInt()) }
    }
}

/** One phone that gets something, as the one that shares sees it. [got]: bytes of the files. */
data class ShareGuest(val id: Long, val name: String, val got: Long, val total: Long, val done: Boolean, val here: Boolean)

/**
 * Serves one share on the local network, on one port. A browser gets a page and the app file (the APK), and nothing else. What the user chose from their data goes
 * only to Ready with the code, over an encrypted connection ([SecureStream]); that side is [ShareClient].
 */
class ShareServer(
    private val apk: File?, private val apkName: String, private val page: String,
    private val key: ByteArray, private val manifest: JSONObject, files: List<ShareFile>,
    private val onChange: () -> Unit = {}
) : Closeable {
    private val files = files.associateBy { it.name }
    private val socket = listen(ShareLink.PORT) ?: listen(0) ?: throw IOException("This phone could not open a connection for others")
    private fun listen(port: Int): ServerSocket? {
        val s = ServerSocket()
        return try { s.reuseAddress = true; s.bind(InetSocketAddress(port)); s } catch (_: IOException) { runCatching { s.close() }; null }
    }

    val port: Int get() = socket.localPort
    private val open = ConcurrentHashMap.newKeySet<Socket>()
    private val room = Semaphore(24)
    private val guests = ConcurrentHashMap<Long, ShareGuest>()
    private val devs = ConcurrentHashMap<Long, String>()
    private val ids = AtomicLong()
    val apkDownloads = AtomicLong()
    /** When someone last did something here. */
    @Volatile var lastUse = System.nanoTime(); private set
    val busy: Boolean get() = open.isNotEmpty()

    fun guests(): List<ShareGuest> = guests.values.sortedBy { it.id }

    init {
        thread(name = "ready-share", isDaemon = true) {
            while (!socket.isClosed) {
                val s = try { socket.accept() } catch (_: IOException) { if (socket.isClosed) break else continue }
                if (!room.tryAcquire()) { runCatching { s.close() }; continue }
                open += s
                thread(name = "ready-share-guest", isDaemon = true) {
                    try { s.soTimeout = 15_000; s.tcpNoDelay = true; serve(s) } catch (_: Exception) { /* It left, or is no phone with the code. */ }
                    finally { runCatching { s.close() }; open -= s; room.release(); lastUse = System.nanoTime(); onChange() }
                }
            }
        }
    }

    override fun close() { runCatching { socket.close() }; open.forEach { runCatching { it.close() } } }

    private fun serve(s: Socket) {
        val input = PushbackInputStream(BufferedInputStream(s.getInputStream()), 4)
        val head = ByteArray(4)
        var n = 0
        while (n < 4) { val r = input.read(head, n, 4 - n); if (r < 0) return; n += r }
        input.unread(head)
        if (String(head, Charsets.ISO_8859_1) == "RDN1") ready(s, input) else web(s, input)
    }

    // ---- Ready ----

    private fun ready(s: Socket, input: InputStream) {
        val secure = SecureStream.open(NearStream(Way.WIFI, false, input, BufferedOutputStream(s.getOutputStream(), 1 shl 17)) { s.close() }, key)
        val hello = JSONObject(String(secure.receive()))
        val dev = hello.optString("dev").take(40)
        // The same phone again, after its connection was lost, goes on in its own line.
        val known = guests.values.firstOrNull { it.name == hello.optString("name").take(60) && !it.here && dev.isNotEmpty() && devs[it.id] == dev }
        val id = known?.id ?: ids.incrementAndGet()
        devs[id] = dev
        fun set(change: (ShareGuest) -> ShareGuest) { guests.computeIfPresent(id) { _, g -> change(g) }; lastUse = System.nanoTime(); onChange() }
        guests[id] = known?.copy(here = true) ?: ShareGuest(id, hello.optString("name").take(60).ifBlank { "A phone" }, 0, 0, done = false, here = true)
        onChange()
        try {
            // Someone reads the list before they choose.
            s.soTimeout = 15 * 60_000
            val list = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(manifest.toString().toByteArray()) } }.toByteArray()
            send(secure, ShareFile.of("", list), 0) {}
            while (true) {
                val ask = JSONObject(String(secure.receive()))
                when {
                    ask.has("get") -> {
                        val f = files[ask.getString("get")]
                        val from = ask.optLong("from")
                        if (f == null || from !in 0..f.size) secure.send(JSONObject().put("error", "Not shared").toString().toByteArray())
                        else send(secure, f, from) { b -> guests.computeIfPresent(id) { _, g -> g.copy(got = g.got + b) }; lastUse = System.nanoTime(); onChange() }
                    }
                    ask.has("want") -> set { it.copy(total = ask.getLong("want"), got = ask.optLong("have"), done = false) }
                    ask.has("done") -> { set { it.copy(done = true) }; return }
                }
            }
        } finally { set { it.copy(here = false) } }
    }

    private fun send(to: SecureStream, f: ShareFile, from: Long, onBytes: (Int) -> Unit) {
        val input = try { f.open(from) } catch (e: Exception) { return to.send(JSONObject().put("error", "It can no longer be read on the other phone").toString().toByteArray()) }
        input.use {
            to.send(JSONObject().put("size", f.size).toString().toByteArray())
            var left = f.size - from
            val b = ByteArray(SecureStream.MAX_FRAME)
            while (left > 0) {
                var n = 0
                val want = minOf(left, b.size.toLong()).toInt()
                while (n < want) { val r = it.read(b, n, want - n); if (r < 0) throw IOException("A file became shorter"); n += r }
                to.send(if (n == b.size) b else b.copyOf(n))
                left -= n
                onBytes(n)
            }
        }
    }

    // ---- Browsers ----

    private fun web(s: Socket, input: InputStream) {
        val lines = generateSequence { line(input)?.takeIf { it.isNotEmpty() } }.take(100).toList()
        val request = lines.firstOrNull()?.split(' ') ?: return
        val out = BufferedOutputStream(s.getOutputStream(), 1 shl 16)
        fun head(status: String, type: String, length: Long, vararg more: String) = out.write(
            (listOf("HTTP/1.1 $status", "Content-Type: $type", "Content-Length: $length", "Connection: close", "X-Content-Type-Options: nosniff", "Cache-Control: no-store") + more)
                .joinToString("\r\n", postfix = "\r\n\r\n").toByteArray()
        )
        val get = request[0] == "GET"
        if (!get && request[0] != "HEAD") { head("405 Method Not Allowed", "text/plain", 0); return out.flush() }
        when (request.getOrNull(1)?.substringBefore('?')) {
            "/" -> page.toByteArray().let { head("200 OK", "text/html; charset=utf-8", it.size.toLong()); if (get) out.write(it) }
            "/$apkName" -> if (apk == null) head("404 Not Found", "text/plain", 0) else {
                val size = apk.length()
                val range = lines.firstOrNull { it.startsWith("Range:", true) }?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
                val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0
                val to = (range?.groupValues?.get(2)?.toLongOrNull() ?: (size - 1)).coerceAtMost(size - 1)
                if (from > to) head("416 Range Not Satisfiable", "text/plain", 0, "Content-Range: bytes */$size")
                else {
                    head(if (range == null) "200 OK" else "206 Partial Content", "application/vnd.android.package-archive", to - from + 1, "Accept-Ranges: bytes",
                        "Content-Disposition: attachment; filename=\"$apkName\"", *(if (range == null) emptyArray() else arrayOf("Content-Range: bytes $from-$to/$size")))
                    if (get) RandomAccessFile(apk, "r").use { f ->
                        f.seek(from)
                        var left = to - from + 1
                        val b = ByteArray(1 shl 16)
                        while (left > 0) { val n = f.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) break; out.write(b, 0, n); left -= n; lastUse = System.nanoTime() }
                        out.flush()
                        if (to == size - 1) { apkDownloads.incrementAndGet(); onChange() }
                    }
                }
            }
            else -> head("404 Not Found", "text/plain", 0)
        }
        out.flush()
    }

    private fun line(input: InputStream): String? {
        val b = StringBuilder()
        while (b.length < 8_192) { val c = input.read(); if (c < 0) return null; if (c == '\n'.code) return b.toString().trimEnd('\r'); b.append(c.toChar()) }
        return null
    }
}

/** The other side of [ShareServer]: Ready on the phone that receives. */
class ShareClient(private val socket: Socket, key: ByteArray, name: String, dev: String) : Closeable {
    private val secure: SecureStream
    /** What is offered. */
    val manifest: JSONObject

    init {
        socket.soTimeout = 30_000
        socket.tcpNoDelay = true
        secure = SecureStream.open(NearStream(Way.WIFI, true, BufferedInputStream(socket.getInputStream(), 1 shl 17), socket.getOutputStream()) { socket.close() }, key)
        ask(JSONObject().put("name", name).put("dev", dev))
        val size = answer().getLong("size")
        if (size !in 0..MAX_LIST) throw IOException("The list of the other phone is too long")
        val o = ByteArrayOutputStream()
        while (o.size() < size) o.write(secure.receive())
        // Whatever it claims, this phone's memory is not filled.
        val text = GZIPInputStream(ByteArrayInputStream(o.toByteArray())).use { z ->
            val all = ByteArrayOutputStream(); val b = ByteArray(1 shl 16)
            while (true) { val n = z.read(b); if (n < 0) break; all.write(b, 0, n); if (all.size() > MAX_LIST) throw IOException("The list of the other phone is too long") }
            all.toString("UTF-8")
        }
        manifest = JSONObject(text)
    }

    private fun ask(o: JSONObject) = secure.send(o.toString().toByteArray())
    private fun answer() = JSONObject(String(secure.receive())).also { a -> a.optString("error").takeIf { it.isNotEmpty() }?.let { throw NotGiven(it) } }

    /** The other phone answered, but not with the file. */
    class NotGiven(why: String) : IOException(why)

    /** How much is asked for in all, and how much of it is here; for the other phone's screen. */
    fun want(total: Long, have: Long) = ask(JSONObject().put("want", total).put("have", have))
    fun done() = runCatching { ask(JSONObject().put("done", true)) }

    /** Gets a file into [to], from where an earlier try stopped. */
    fun get(name: String, size: Long, to: File, onBytes: (Int) -> Unit) {
        var have = to.length()
        if (have > size) { to.delete(); have = 0 }
        if (have == size && to.isFile) return
        ask(JSONObject().put("get", name).put("from", have))
        if (answer().getLong("size") != size) throw NotGiven("It changed on the other phone")
        to.parentFile?.mkdirs()
        java.io.FileOutputStream(to, true).use { out ->
            while (have < size) {
                val b = secure.receive()
                if (have + b.size > size) throw IOException("More than was announced")
                out.write(b)
                have += b.size
                onBytes(b.size)
            }
        }
        if (size == 0L) to.createNewFile()
    }

    override fun close() { runCatching { socket.close() } }

    companion object { private const val MAX_LIST = 48L * 1024 * 1024 }
}

/** The names of files in a list, for [ShareFile]s described there. */
fun JSONObject.shareObjects(key: String): List<JSONObject> = (optJSONArray(key) ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }
