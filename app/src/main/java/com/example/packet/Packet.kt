package com.example.packet

import java.io.ByteArrayOutputStream
import java.util.Locale

/** How a phone and a packet modem talk (KISS): frames between 0xC0 bytes, each with its kind first. A frame may be spread over several Bluetooth packets. */
object Kiss {
    const val DATA = 0
    /** How long to key the radio before the data, in steps of 10 ms. */
    const val TX_DELAY = 1
    /** "SetHardware": what one modem can do and others pass over. */
    const val HARDWARE = 6
    private const val END = 0xC0
    private const val ESC = 0xDB
    private const val ESC_END = 0xDC
    private const val ESC_ESC = 0xDD

    fun frame(kind: Int, data: ByteArray): ByteArray = ByteArrayOutputStream(data.size + 8).apply {
        write(END)
        for (b in byteArrayOf(kind.toByte()) + data) when (val v = b.toInt() and 0xFF) {
            END -> { write(ESC); write(ESC_END) }
            ESC -> { write(ESC); write(ESC_ESC) }
            else -> write(v)
        }
        write(END)
    }.toByteArray()

    /** Gives each whole frame to [onFrame]. Frames longer than [longest] are noise. */
    class Reader(private val longest: Int = 1024, private val onFrame: (kind: Int, data: ByteArray) -> Unit) {
        private val frame = ByteArrayOutputStream()
        private var escaped = false
        private var tooLong = false

        fun feed(bytes: ByteArray) {
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                if (v == END) {
                    val whole = frame.toByteArray()
                    if (whole.isNotEmpty() && !tooLong) onFrame(whole[0].toInt() and 0x0F, whole.copyOfRange(1, whole.size))
                    frame.reset(); escaped = false; tooLong = false
                    continue
                }
                if (v == ESC && !escaped) { escaped = true; continue }
                if (frame.size() >= longest) { tooLong = true; continue }
                frame.write(if (!escaped) v else when (v) { ESC_END -> END; ESC_ESC -> ESC; else -> v })
                escaped = false
            }
        }
    }
}

/** Names of stations: one to six letters and digits, and a number from 1 to 15 for those who have several. */
object CallSign {
    private val FORM = Regex("[A-Z0-9]{1,6}(-([1-9]|1[0-5]))?")
    /** [typed] as it goes on the air, or null when it cannot be one. A call sign has a letter and a digit. */
    fun of(typed: String): String? = typed.trim().uppercase(Locale.ROOT).removeSuffix("-0").takeIf { c -> FORM.matches(c) && c.substringBefore('-').let { b -> b.length >= 3 && b.any { it.isDigit() } && b.any { it.isLetter() } } }
}

/** One packet on the air: an AX.25 "UI" frame, without its checksum, which the modem adds and checks. */
class Ax25Frame(val from: String, val to: String, val path: List<String>, val info: ByteArray) {
    fun bytes(): ByteArray = ByteArrayOutputStream().apply {
        // The sender comes after the receiver, and the last address says so.
        write(address(to, 0xE0, false)); write(address(from, 0x60, path.isEmpty()))
        path.forEachIndexed { i, p -> write(address(p, 0x60, i == path.lastIndex)) }
        write(UI); write(NO_LAYER_3); write(info)
    }.toByteArray()

    companion object {
        private const val UI = 0x03
        private const val NO_LAYER_3 = 0xF0

        private fun address(call: String, flags: Int, last: Boolean): ByteArray {
            val name = call.substringBefore('-').padEnd(6)
            val number = call.substringAfter('-', "0").toInt()
            return ByteArray(7) { i -> (if (i < 6) name[i].code shl 1 else flags or (number shl 1) or (if (last) 1 else 0)).toByte() }
        }

        /** Null when it is anything else. */
        fun read(b: ByteArray): Ax25Frame? {
            val calls = mutableListOf<String>()
            var at = 0
            while (true) {
                if (at + 7 > b.size || calls.size == 10) return null
                val name = CharArray(6) { i -> ((b[at + i].toInt() and 0xFF) ushr 1).toChar() }.concatToString().trimEnd()
                if (name.isEmpty() || name.any { it !in 'A'..'Z' && it !in '0'..'9' }) return null
                val end = b[at + 6].toInt()
                val number = end shr 1 and 0x0F
                calls += if (number == 0) name else "$name-$number"
                at += 7
                if (end and 1 == 1) break
            }
            if (calls.size < 2 || at + 2 > b.size || b[at].toInt() and 0xEF != UI || b[at + 1].toInt() and 0xFF != NO_LAYER_3) return null
            return Ax25Frame(calls[1], calls[0], calls.drop(2), b.copyOfRange(at + 2, b.size))
        }
    }
}

/** The parts of APRS that Ready uses: a position, and a text from one station to another. */
object Aprs {
    /** The most bytes of text in a message. */
    const val MAX_TEXT = 67

    class Message(val to: String, val text: String, /** To confirm it with. */ val id: String?, /** It confirms this one of ours. */ val ack: String?, /** It refuses this one. */ val rejected: String?)

    /** [id]: null when nobody needs to confirm it. */
    fun message(to: String, text: String, id: String?) = ":${to.padEnd(9)}:${clean(text)}${id?.let { "{$it" }.orEmpty()}".toByteArray()
    fun ack(to: String, id: String) = ":${to.padEnd(9)}:ack$id".toByteArray()
    /** These have a meaning of their own in a message. */
    fun clean(text: String) = text.replace(Regex("[|~\\{\\p{Cntrl}]"), " ")

    private val MESSAGE = Regex(":([A-Z0-9 \\-]{9}):(.*)", RegexOption.DOT_MATCHES_ALL)
    private val ACK = Regex("(ack|rej)([A-Za-z0-9]{1,5})(\\}[A-Za-z0-9]{0,5})?\\s*")
    private val ID = Regex("(.*)\\{([A-Za-z0-9]{1,5})(?:\\}([A-Za-z0-9]{0,5}))?\\s*", RegexOption.DOT_MATCHES_ALL)

    fun readMessage(info: ByteArray): Message? {
        val (to, said) = MESSAGE.matchEntire(info.toString(Charsets.UTF_8))?.destructured ?: return null
        ACK.matchEntire(said)?.let { m -> m.groupValues[2].let { id -> return Message(to.trim(), "", null, id.takeIf { m.groupValues[1] == "ack" }, id.takeIf { m.groupValues[1] == "rej" }) } }
        // "{12}05": number 12, which also confirms our number 05.
        val m = ID.matchEntire(said) ?: return Message(to.trim(), said.trim(), null, null, null)
        return Message(to.trim(), m.groupValues[1].trim(), m.groupValues[2], m.groupValues[3].ifEmpty { null }, null)
    }

    /**
     * Degrees and minutes to two decimals, as every program reads them, with the rest of the digits (`!w..!`) for those that know them: together about 20 cm.
     * The picture on their maps is a person.
     */
    fun position(lat: Double, lon: Double, comment: String): String {
        fun split(v: Double, most: Int): Triple<Int, Int, Int> {
            // In 91sts of a hundredth of a minute.
            val all = Math.floor(Math.abs(v) * 60 * 100 * 91 + 0.5).toLong().coerceAtMost(most * 6000L * 91)
            val hundredths = (all / 91).toInt()
            return Triple(hundredths / 6000, hundredths % 6000, (all % 91).toInt())
        }
        val (aDeg, aMin, aMore) = split(lat, 90)
        val (oDeg, oMin, oMore) = split(lon, 180)
        return String.format(Locale.US, "=%02d%02d.%02d%s/%03d%02d.%02d%s[!w%c%c!%s", aDeg, aMin / 100, aMin % 100, if (lat < 0) "S" else "N", oDeg, oMin / 100, oMin % 100, if (lon < 0) "W" else "E", (33 + aMore).toChar(), (33 + oMore).toChar(), comment)
    }

    private val POSITION = Regex("=(\\d{2})(\\d{2})\\.(\\d{2})([NS])/(\\d{3})(\\d{2})\\.(\\d{2})([EW])\\[!w([!-\\{])([!-\\{])!(.*)", RegexOption.DOT_MATCHES_ALL)
    /** Only in the form of [position]: latitude, longitude and the comment. */
    fun readPosition(text: String): Triple<Double, Double, String>? {
        val g = POSITION.matchEntire(text)?.groupValues ?: return null
        fun degrees(at: Int, more: Int) = g[at].toInt() + (g[at + 1].toInt() + (g[at + 2].toInt() + (g[more][0].code - 33) / 91.0) / 100) / 60
        val lat = degrees(1, 9) * if (g[4] == "S") -1 else 1
        val lon = degrees(5, 10) * if (g[8] == "W") -1 else 1
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) Triple(lat, lon, g[11]) else null
    }
}
