package com.example.nearby

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** What phones say to each other when one of them stands in for the Hub ([com.example.data.repository.StandIn]): some JSON, and perhaps a picture. */
class StandInMessage(val json: JSONObject, val data: ByteArray = ByteArray(0)) {
    fun bytes(): ByteArray {
        val j = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(json.toString().toByteArray()) } }.toByteArray()
        return ByteBuffer.allocate(4 + j.size + data.size).putInt(j.size).put(j).put(data).array()
    }

    companion object {
        const val MAX = 48 * 1024 * 1024

        fun of(b: ByteArray): StandInMessage {
            if (b.size < 4) throw IOException("Not a message")
            val n = ByteBuffer.wrap(b).int
            if (n !in 0..b.size - 4) throw IOException("Not a message")
            val out = ByteArrayOutputStream()
            GZIPInputStream(ByteArrayInputStream(b, 4, n)).use { i ->
                val part = ByteArray(65_536)
                while (true) { val r = i.read(part); if (r < 0) break; out.write(part, 0, r); if (out.size() > MAX) throw IOException("Too much") }
            }
            return StandInMessage(JSONObject(out.toString("UTF-8")), b.copyOfRange(4 + n, b.size))
        }
    }
}
