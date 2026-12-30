package com.example.mesh

/**
 * What a phone and a MeshCore companion radio say to each other: one frame per command, one reply per command (contacts come as several), and
 * pushes at any moment (codes from 0x80). From docs/BLE_PROTOCOL.md of github.com/HDDen/meshcore-open. `scripts/meshcore-upstream.json` lists
 * the files this follows; a scheduled job says when they change.
 */
object MeshProtocol {
    const val MAX_FRAME = 176
    /** Bytes of a text message; in a channel the radio's own name and ": " count too. */
    const val MAX_TEXT = 160
    const val MAX_CHANNEL_DATA = 165
    /** The firmware protocol version from which data can be sent in a channel. */
    const val CHANNEL_DATA_VERSION = 11

    const val OK = 0
    const val ERR = 1
    const val CONTACTS_START = 2
    const val CONTACT = 3
    const val CONTACTS_END = 4
    const val SELF_INFO = 5
    const val SENT = 6
    const val NO_MORE_MESSAGES = 10
    const val BATTERY = 12
    const val DEVICE_INFO = 13
    const val CHANNEL_INFO = 18
    const val REPEAT_FREQUENCIES = 26
    const val PUSH_ADVERT = 0x80
    const val PUSH_PATH = 0x81
    const val PUSH_CONFIRMED = 0x82
    const val PUSH_WAITING = 0x83
    const val PUSH_NEW_ADVERT = 0x8A
    val MESSAGES = setOf(7, 8, 16, 17, 27)

    const val ERR_TABLE_FULL = 3

    fun deviceQuery() = byteArrayOf(22, 4)
    fun appStart(app: String) = ByteWriter().u8(1).u8(1).bytes(ByteArray(6)).bytes(app.toByteArray()).u8(0).done()
    fun contacts() = byteArrayOf(4)
    fun setTime(s: Long) = ByteWriter().u8(6).u32(s).done()
    fun advert(flood: Boolean) = byteArrayOf(7, if (flood) 1 else 0)
    fun nextMessage() = byteArrayOf(10)
    /** [repeat] is left out for firmware that does not know it. */
    fun setRadio(t: RadioTuning, repeat: Boolean) = ByteWriter().u8(11).u32(t.freqKhz).u32(t.bandwidthHz).u8(t.sf).u8(t.cr).apply { if (repeat) u8(if (t.repeat) 1 else 0) }.done()
    fun repeatFrequencies() = byteArrayOf(60)
    fun resetPath(key: ByteArray) = byteArrayOf(13) + key
    fun battery() = byteArrayOf(20)
    fun getChannel(i: Int) = byteArrayOf(31, i.toByte())
    fun setChannel(i: Int, name: String, key: ByteArray) = ByteWriter().u8(32).u8(i).fixed(name, 32).bytes(key.copyOf(16)).done()

    /** A person's radio, reached by flooding until a route is known. */
    fun addContact(key: ByteArray, name: String) =
        ByteWriter().u8(9).bytes(key.copyOf(32)).u8(TYPE_PERSON).u8(0).u8(0xFF).bytes(ByteArray(64)).fixed(name, 32).u32(0).done()

    fun direct(key: ByteArray, text: String, time: Long, attempt: Int) =
        ByteWriter().u8(2).u8(0).u8(attempt).u32(time).bytes(key.copyOf(6)).bytes(text.toByteArray()).u8(0).done()
    fun channelText(i: Int, text: String, time: Long) = ByteWriter().u8(3).u8(0).u8(i).u32(time).bytes(text.toByteArray()).done()
    fun channelData(i: Int, type: Int, data: ByteArray) = ByteWriter().u8(62).u8(i).u8(0xFF).u16(type).bytes(data).done()

    const val TYPE_PERSON = 1

    fun readContact(frame: ByteArray): MeshContact {
        val r = ByteReader(frame, 1)
        val key = r.bytes(32)
        val type = r.u8()
        r.u8()
        val path = r.u8()
        r.bytes(64)
        val name = r.fixed(32)
        return MeshContact(key.hex(), name, type, if (path == 0xFF) null else path and 0x3F, r.u32())
    }

    fun readSelf(frame: ByteArray): MeshSelf {
        val r = ByteReader(frame, 1)
        r.u8(); r.u8(); r.u8()
        val key = r.bytes(32).hex()
        r.bytes(4 + 4 + 4)
        val freq = r.u32(); val bw = r.u32(); val sf = r.u8(); val cr = r.u8()
        return MeshSelf(key, r.rest().toString(Charsets.UTF_8).trimEnd('\u0000'), freq, bw, sf, cr)
    }

    fun readDevice(frame: ByteArray): MeshDevice {
        val v = frame.getOrElse(1) { 0 }.toInt() and 0xFF
        val channels = frame.getOrElse(3) { 0 }.toInt() and 0xFF
        fun text(at: Int, n: Int) = if (frame.size > at) ByteReader(frame, at).let { it.fixed(minOf(n, it.left)) } else ""
        return MeshDevice(v, if (channels > 0) channels else 8, text(20, 40), text(60, 20), frame.size > 80 && frame[80].toInt() != 0)
    }

    fun readChannel(frame: ByteArray): MeshChannel {
        val r = ByteReader(frame, 1)
        return MeshChannel(r.u8(), r.fixed(32), r.bytes(16))
    }

    fun readMessage(frame: ByteArray): MeshIncoming {
        val r = ByteReader(frame)
        val code = r.u8()
        if (code >= 16) r.bytes(3)
        return when (code) {
            7, 16 -> {
                val from = r.bytes(6).hex()
                val hops = hops(r.u8())
                val type = r.u8()
                val time = r.u32()
                if (type == 2) r.bytes(4)
                MeshIncoming.Direct(from, r.rest().toString(Charsets.UTF_8).trimEnd('\u0000'), time, hops, plain = type == 0)
            }
            8, 17 -> {
                val i = r.u8()
                val hops = hops(r.u8())
                r.u8()
                val time = r.u32()
                val text = r.rest().toString(Charsets.UTF_8).trimEnd('\u0000')
                val colon = text.indexOf(": ")
                if (colon < 0) MeshIncoming.Channel(i, "", text, time, hops)
                else MeshIncoming.Channel(i, text.substring(0, colon), text.substring(colon + 2), time, hops)
            }
            27 -> {
                val i = r.u8()
                val hops = hops(r.u8())
                val type = r.u16()
                MeshIncoming.Data(i, type, r.bytes(r.u8()), hops)
            }
            else -> throw MeshFormatException("not a message")
        }
    }

    private fun hops(raw: Int) = if (raw == 0xFF) 0 else raw and 0x3F
}

/** Someone, or a repeater, room or sensor, that the radio knows. [hops] is null until a route is known. */
data class MeshContact(val key: String, val name: String, val type: Int, val hops: Int?, val lastAdvert: Long) {
    val isPerson get() = type == MeshProtocol.TYPE_PERSON
}

data class MeshSelf(val key: String, val name: String, val freqKhz: Long, val bandwidthHz: Long, val sf: Int, val cr: Int)
data class MeshDevice(val version: Int, val channels: Int, val model: String, val firmware: String, /** Passes on what it hears from others. */ val repeats: Boolean = false)
class MeshChannel(val index: Int, val name: String, val key: ByteArray) {
    val isFree get() = name.isEmpty() && key.all { it.toInt() == 0 }
}

sealed class MeshIncoming {
    /** [from]: the first 6 bytes of the sender's key. [plain]: false for a repeater's answers and the like. */
    data class Direct(val from: String, val text: String, val time: Long, val hops: Int, val plain: Boolean) : MeshIncoming()
    data class Channel(val index: Int, val sender: String, val text: String, val time: Long, val hops: Int) : MeshIncoming()
    class Data(val index: Int, val type: Int, val data: ByteArray, val hops: Int) : MeshIncoming()
}

/** The envelope of MCO Advanced for data in a channel (`docs/CHANNEL_APP_DATA.md` there), and Ready's own type for files. */
object MeshAppData {
    const val MCO = 0x0120
    const val MCMP3 = 0x20
    /** In the range MeshCore leaves free for development; other apps ignore it. */
    const val READY = 0xFFD7

    fun envelope(sender: String, subtype: Int, body: ByteArray): ByteArray {
        val name = sender.toByteArray()
        return ByteWriter().varuint(name.size).bytes(name).u8(subtype).bytes(body).done()
    }

    class Envelope(val sender: String, val subtype: Int, val body: ByteArray)
    fun open(data: ByteArray): Envelope {
        val r = ByteReader(data)
        return Envelope(strictUtf8(r.bytes(r.varuint())), r.u8(), r.rest())
    }
}
