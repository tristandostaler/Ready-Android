package com.example.packet

import com.example.mesh.fitUtf8
import com.example.mesh.hex
import com.example.mesh.unhex
import java.io.IOException
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * What Ready says to the family over a handheld radio. Everything can be read by anyone who listens: amateur radio does not allow encryption. The family's key only
 * proves who wrote it: each packet has a mark made with the key and all that it says, and one without the right mark is not taken for the family's.
 *
 * The forms, in packets to [TO]: `{{RM<mark><time>,<part>/<parts>,<to>|<from>|<text>` for a message, `{{RK<mark><uid>,<parts here>|<by>` to confirm it, `{{RS<mark><time>|<name>`
 * when someone stops sharing their position. Positions are ordinary APRS ones. Numbers are in base 36.
 */
sealed class FamilyPacket {
    class Part(val time: Long, val index: Int, val total: Int, /** Null for the whole family. */ val to: String?, val from: String, val text: ByteArray) : FamilyPacket()
    /** [parts]: one bit for each part that arrived. */
    class Got(val uid: String, val parts: Int, val by: String) : FamilyPacket()
    class Stopped(val time: Long, val name: String) : FamilyPacket()
    class Position(val lat: Double, val lon: Double, val acc: Double?, val time: Long, val forHub: Boolean, val name: String) : FamilyPacket()

    companion object {
        /** Says which program sent a packet. */
        const val TO = "APZRDY"
        const val MAX_PARTS = 6
        /** What the radio apps receive whole is 254 bytes, of which up to 44 are addresses. */
        const val MAX_INFO = 208
        private const val MARK = 10
        private const val START = "{{R"

        private fun mark(key: String, said: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key.unhex(), "HmacSHA256")); update("handheld\n".toByteArray()); doFinal(said) }.copyOf(MARK / 2).hex()
        private fun sign(key: String, kind: Char, body: ByteArray): ByteArray = "$START$kind".toByteArray().let { it + mark(key, it + body).toByteArray() + body }
        private fun name(s: String) = s.replace("%", "%25").replace("|", "%7C")
        private fun unname(s: String) = s.replace("%7C", "|").replace("%25", "%")
        private fun Long.short() = toString(36)

        /** A message in as many packets as it needs. [short]: as [Frs] wants them. */
        fun message(key: String, from: String, to: String?, time: Long, text: String, short: Boolean = false): List<ByteArray> {
            val tail = ",${to?.let(::name).orEmpty()}|${name(from)}|"
            val room = (if (short) Frs.MAX_INFO else MAX_INFO) - START.length - 1 - MARK - time.short().length - 4 - tail.toByteArray().size
            val least = if (short) 16 else 40
            fun next(rest: String): ByteArray {
                for (most in room downTo least) fitUtf8(rest, most).let { b -> if (!short || Frs.fits(sign(key, 'M', "${time.short()},9/9$tail".toByteArray() + b))) return b }
                throw IOException("The names are too long for a handheld radio")
            }
            val parts = mutableListOf<ByteArray>()
            var rest = text
            do { val b = next(rest); parts += b; rest = rest.substring(b.toString(Charsets.UTF_8).length) } while (rest.isNotEmpty())
            if (parts.size > MAX_PARTS) throw IOException("Too long for a handheld radio, which can carry about ${MAX_PARTS * parts[0].size} letters${if (short) " on FRS and GMRS" else ""}")
            return parts.mapIndexed { i, b -> sign(key, 'M', "${time.short()},${i + 1}/${parts.size}$tail".toByteArray() + b) }
        }
        fun got(key: String, uid: String, parts: Int, by: String) = sign(key, 'K', "$uid,${parts.toString(36)}|${name(by)}".toByteArray())
        fun stopped(key: String, time: Long, name: String) = sign(key, 'S', "${time.short()}|${name(name)}".toByteArray())
        fun position(key: String, p: Position): ByteArray {
            // The name comes first: other programs show it next to the place.
            val said = Aprs.position(p.lat, p.lon, "${name(p.name)} {R${if (p.forHub) 1 else 0}${p.time.short()},${p.acc?.let { Math.round(it).coerceIn(0, 99_999).toString(36) }.orEmpty()},")
            return (said + mark(key, said.toByteArray())).toByteArray()
        }

        private val MESSAGE = Regex("([0-9a-z]{1,9}),(\\d)/(\\d),([^|]*)\\|([^|]+)\\|")
        private val GOT = Regex("([0-9a-f]{16}),([0-9a-z]{1,4})\\|([^|]+)")
        private val STOPPED = Regex("([0-9a-z]{1,9})\\|([^|]+)")
        private val PLACE = Regex("(.+) \\{R([01])([0-9a-z]{1,9}),([0-9a-z]{0,4}),", RegexOption.DOT_MATCHES_ALL)

        /** Null when it is not of a family with one of [keys]. */
        fun read(keys: List<String>, info: ByteArray): FamilyPacket? {
            fun marked(said: ByteArray, mark: String) = keys.any { java.security.MessageDigest.isEqual(mark(it, said).toByteArray(), mark.toByteArray()) }
            val text = info.toString(Charsets.UTF_8)
            if (text.startsWith("=")) {
                if (info.size <= MARK) return null
                val said = info.copyOf(info.size - MARK)
                if (!marked(said, info.copyOfRange(info.size - MARK, info.size).toString(Charsets.US_ASCII))) return null
                val (lat, lon, comment) = Aprs.readPosition(said.toString(Charsets.UTF_8)) ?: return null
                val (name, hub, time, acc) = PLACE.matchEntire(comment)?.destructured ?: return null
                return Position(lat, lon, acc.ifEmpty { null }?.toLong(36)?.toDouble(), time.toLong(36), hub == "1", unname(name))
            }
            val head = START.length + 1 + MARK
            if (!text.startsWith(START) || info.size < head) return null
            val body = info.copyOfRange(head, info.size)
            if (!marked(info.copyOf(START.length + 1) + body, info.copyOfRange(START.length + 1, head).toString(Charsets.US_ASCII))) return null
            val said = body.toString(Charsets.UTF_8)
            return when (info[START.length].toInt().toChar()) {
                'M' -> MESSAGE.matchAt(said, 0)?.let { m ->
                    val (time, index, total, to, from) = m.destructured
                    if (index.toInt() !in 1..total.toInt() || total.toInt() > MAX_PARTS) return null
                    Part(time.toLong(36), index.toInt() - 1, total.toInt(), to.ifEmpty { null }?.let(::unname), unname(from), body.copyOfRange(m.value.toByteArray().size, body.size))
                }
                'K' -> GOT.matchEntire(said)?.destructured?.let { (uid, parts, by) -> Got(uid, parts.toInt(36), unname(by)) }
                'S' -> STOPPED.matchEntire(said)?.destructured?.let { (time, name) -> Stopped(time.toLong(36), unname(name)) }
                else -> null
            }
        }
    }
}
