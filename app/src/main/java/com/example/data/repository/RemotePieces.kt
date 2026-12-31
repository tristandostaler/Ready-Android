package com.example.data.repository

import com.example.data.remote.ReadyApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** A file of this phone, for others. */
class FilePieces(private val file: File, override val name: String = file.name) : Pieces {
    override val size = file.length()
    override suspend fun read(from: Long, length: Int): ByteArray = withContext(Dispatchers.IO) { ByteArray(length).also { b -> RandomAccessFile(file, "r").use { it.seek(from); it.readFully(b) } } }
}

private fun Response.piece(from: Long, length: Int, size: Long?): ByteArray {
    if (code != 206 || !Regex("bytes $from-${from + length - 1}/${size ?: "\\d+"}").matches(header("Content-Range").orEmpty())) throw IOException("The server does not give parts (HTTP $code)")
    val b = ByteArray(length)
    java.io.DataInputStream(body!!.byteStream()).readFully(b)
    return b
}
private fun Response.total(): Long = header("Content-Range")?.takeIf { code == 206 }?.substringAfterLast('/')?.toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("The server does not give parts (HTTP $code)")

/** A file on a web site, in pieces. */
class WebPieces private constructor(private val client: OkHttpClient, private val url: String, override val size: Long, val etag: String) : Pieces {
    override val name get() = PhoneLibrary.cleanName(url.substringBefore('?').substringBefore('#').substringAfterLast('/'))
    override val lanes get() = 3

    override suspend fun read(from: Long, length: Int): ByteArray = withContext(Dispatchers.IO) {
        client.newCall(request(url, "bytes=$from-${from + length - 1}", etag)).execute().use { it.piece(from, length, size) }
    }

    companion object {
        private fun request(url: String, range: String, etag: String = "") = Request.Builder().url(url).header("User-Agent", "Ready").header("Accept-Encoding", "identity").header("Range", range).apply { if (etag.isNotEmpty()) header("If-Range", etag) }.build()

        suspend fun open(client: OkHttpClient, url: String): WebPieces = withContext(Dispatchers.IO) {
            client.newCall(request(url, "bytes=0-0")).execute().use { r -> WebPieces(client, url, r.total(), r.header("ETag")?.takeIf { !it.startsWith("W/") } ?: r.header("Last-Modified").orEmpty()) }
        }

        /** For addresses that another phone gives: only by HTTPS, and never to a device of this phone's own network. */
        fun strict(allowed: (InetAddress) -> Boolean = ::isPublic): OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followSslRedirects(false)
            // Sees every address that is really connected to, after names and redirects.
            .addNetworkInterceptor { c -> if (c.connection()?.route()?.socketAddress?.address?.let(allowed) != true) throw IOException("Not a public address"); c.proceed(c.request()) }
            .build()

        internal fun isPublic(a: InetAddress): Boolean {
            if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || a.isMulticastAddress) return false
            val b = a.address.map { it.toInt() and 0xFF }
            return if (a is Inet6Address) b[0] and 0xFE != 0xFC && !(b[0] == 0 && b[1] == 0x64) && !(b[0] == 0x20 && b[1] == 0x02) else b[0] != 0 && b[0] < 240 && !(b[0] == 100 && b[1] in 64..127) && !(b[0] == 192 && b[1] == 0 && b[2] == 0)
        }
    }
}

/** A file of the Hub, in pieces. */
class HubPieces private constructor(override val name: String, override val size: Long, private val path: String, private val get: Get) : Pieces {
    fun interface Get { suspend fun get(path: String, range: String, use: (Response) -> ByteArray): ByteArray }

    override suspend fun read(from: Long, length: Int): ByteArray = try { get.get(path, "bytes=$from-${from + length - 1}") { it.piece(from, length, size) } } catch (e: IllegalStateException) { throw e as? kotlinx.coroutines.CancellationException ?: IOException(e.message) }

    companion object {
        suspend fun open(name: String, path: String, get: Get): HubPieces {
            var size = 0L
            get.get(path, "bytes=0-0") { r -> size = r.total(); ByteArray(0) }
            return HubPieces(name, size, path, get)
        }
    }
}
