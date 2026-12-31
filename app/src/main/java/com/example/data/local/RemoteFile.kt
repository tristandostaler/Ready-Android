package com.example.data.local

import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.Closeable
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * A file on a web site, read where it is: only the pieces asked for are fetched (HTTP ranges) and kept for a while, in
 * memory. It lets [ZimFile] and [EpubBook] open an item of the library before it is downloaded; the front page of a 100 GB
 * archive costs about a megabyte. Same idea as the Hub's `server/library-preview.mjs`. Not for the main thread.
 */
class RemoteFile private constructor(private val client: OkHttpClient?, private val home: String, private val near: Ranges?) : Closeable {
    /** Gives any part of a file. Fails with an IOException. */
    interface Ranges { val name: String; val size: Long; fun read(from: Long, length: Int): ByteArray }

    constructor(client: OkHttpClient, home: String) : this(client, home, null)
    /** A file that is on other phones nearby. */
    constructor(near: Ranges) : this(null, "", near)

    var size = 0L; private set
    var name = ""; private set
    /** The start of the file, to tell what it is. */
    var head = ByteArray(0); private set

    /** Where the last answer came from, after redirects. */
    @Volatile private var url = home
    @Volatile private var closed = false
    private var whole: ByteArray? = null
    private val lock = ReentrantLock()
    private val arrived = lock.newCondition()
    private val blocks = LinkedHashMap<Long, ByteArray>(16, 0.75f, true)
    private val coming = HashSet<Long>()
    /** Block where a fetch ended -> how many to take if reading goes on there. */
    private val ahead = HashMap<Long, Int>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()

    init {
        try {
            if (near != null) {
                size = near.size; name = near.name
                head = near.read(0, minOf(size, BLOCK.toLong()).toInt())
                blocks[0] = head
            }
            val first = { if (near == null) request(home, 0, BLOCK - 1L) { r -> start(r) } }
            try { first() } catch (e: LibraryException) { throw e } catch (e: IOException) { stopIfAsked(e); first() }
        } catch (e: LibraryException) { close(); throw e } catch (e: InterruptedIOException) { close(); throw if (e is SocketTimeoutException) unreachable() else e } catch (e: IOException) { close(); throw unreachable() }
    }

    val bytes: FileBytes = FileBytes(size, ::readAt, this)

    private fun unreachable() = LibraryException(if (near != null) "The phone that has it is out of reach." else "The site can't be reached. Check the internet connection.")
    /** An interrupted thread means the user went away, not that the site is slow. */
    private fun stopIfAsked(e: IOException) { if (e is InterruptedIOException && e !is SocketTimeoutException) throw e; if (closed) throw LibraryException("This preview was closed") }

    private fun <T> request(from: String, first: Long, last: Long, use: (Response) -> T): T {
        // Unpacked by nobody: positions must be those of the file itself.
        val call = client!!.newCall(Request.Builder().url(from).header("User-Agent", "Ready").header("Accept-Encoding", "identity").header("Range", "bytes=$first-$last").build())
        calls.add(call)
        try { if (closed) throw LibraryException("This preview was closed"); return call.execute().use(use) } finally { calls.remove(call) }
    }

    private fun start(r: Response) {
        if (r.code == 404 || r.code == 410) throw LibraryException("The site no longer has this file (HTTP ${r.code})")
        if (!r.isSuccessful) throw LibraryException("The site answered HTTP ${r.code}")
        url = r.request.url.toString()
        name = r.header("Content-Disposition")?.let { d -> Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.let(::decodePath) }
            ?: r.request.url.pathSegments.lastOrNull { it.isNotEmpty() } ?: r.request.url.host
        val total = Regex("^bytes 0-\\d+/(\\d+)$").find(r.header("Content-Range").orEmpty())?.groupValues?.get(1)?.toLongOrNull()
        val body = r.body ?: throw IOException("Empty answer")
        if (r.code == 206 && total != null) {
            size = total
            head = body.byteStream().use { readUpTo(it, minOf(total, BLOCK.toLong()).toInt()) }
            if (head.size.toLong() != minOf(total, BLOCK.toLong())) throw IOException("The connection was cut")
            blocks[0] = head
        } else {
            val tooLarge = "This site does not let Ready look inside the file before downloading it."
            if (body.contentLength() > MAX_WHOLE) throw LibraryException(tooLarge)
            val all = body.byteStream().use { readUpTo(it, MAX_WHOLE + 1) }
            if (all.size > MAX_WHOLE) throw LibraryException(tooLarge)
            if (all.isEmpty()) throw LibraryException("The site sent an empty file")
            whole = all
            size = all.size.toLong()
            head = all.copyOf(minOf(all.size, BLOCK))
        }
    }

    private fun readUpTo(from: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(max, BLOCK * MAX_AHEAD))
        val b = ByteArray(1 shl 14)
        while (out.size() < max) { val n = from.read(b, 0, minOf(b.size, max - out.size())); if (n < 0) break; out.write(b, 0, n) }
        return out.toByteArray()
    }

    /** Fills [into] with what one block has from [at] on; like FileChannel, it may give less than asked. */
    private fun readAt(into: ByteBuffer, at: Long): Int {
        if (at >= size) return -1
        whole?.let { w -> val n = minOf(into.remaining(), w.size - at.toInt()); into.put(w, at.toInt(), n); return n }
        val from = (at % BLOCK).toInt()
        val b = block(at / BLOCK, (from + into.remaining() + BLOCK - 1L) / BLOCK)
        val n = minOf(into.remaining(), b.size - from)
        into.put(b, from, n)
        return n
    }

    private fun block(n: Long, wanted: Long): ByteArray {
        var count = 1
        lock.withLock {
            while (true) {
                blocks[n]?.let { return it }
                if (closed) throw LibraryException("This preview was closed")
                if (n !in coming) break
                arrived.await()
            }
            val most = maxOf(wanted, (ahead.remove(n) ?: 1).toLong()).coerceAtMost(MAX_AHEAD.toLong())
            val end = (size + BLOCK - 1) / BLOCK
            while (count < most && n + count < end && !blocks.containsKey(n + count) && n + count !in coming) count++
            for (i in 0 until count) coming.add(n + i)
        }
        try {
            val data = fetch(n, count)
            return lock.withLock {
                for (i in 0 until count) blocks[n + i] = data.copyOfRange(i * BLOCK, minOf(data.size, (i + 1) * BLOCK))
                val first = blocks.getValue(n)
                val old = blocks.keys.iterator()
                while (blocks.size > CACHE && old.hasNext()) { old.next(); old.remove() }
                if (ahead.size > 200) ahead.clear()
                ahead[n + count] = minOf(MAX_AHEAD, count * 2)
                first
            }
        } finally { lock.withLock { for (i in 0 until count) coming.remove(n + i); arrived.signalAll() } }
    }

    private fun fetch(n: Long, count: Int): ByteArray {
        val from = n * BLOCK
        val length = (minOf(size, from + count.toLong() * BLOCK) - from).toInt()
        if (near != null) return try { near.read(from, length) } catch (e: IOException) { stopIfAsked(e); throw unreachable() }
        // Mirrors come and go: the last try asks the first address again, which may lead to another one.
        for (address in listOf(url, url, home)) try {
            return request(address, from, from + length - 1) { r ->
                if (r.code != 206 || r.header("Content-Range") != "bytes $from-${from + length - 1}/$size") throw IOException("The site answered HTTP ${r.code}")
                val data = r.body!!.byteStream().use { readUpTo(it, length) }
                if (data.size != length) throw IOException("The connection was cut")
                url = r.request.url.toString()
                data
            }
        } catch (e: IOException) { stopIfAsked(e) }
        throw LibraryException("The site stopped answering. Check the internet connection.")
    }

    override fun close() {
        closed = true
        // On another thread: closing a connection counts as using the network, which Android refuses on the main one.
        val left = calls.toList()
        if (left.isNotEmpty()) Thread { left.forEach { it.cancel() } }.start()
        lock.withLock { blocks.clear(); arrived.signalAll() }
    }

    companion object {
        private const val BLOCK = 64 * 1024
        /** Blocks fetched at once when reading on. */
        private const val MAX_AHEAD = 16
        /** Blocks kept: 16 MB. */
        private const val CACHE = 256
        private const val MAX_WHOLE = 50 * 1024 * 1024
    }
}
