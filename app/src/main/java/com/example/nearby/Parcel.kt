package com.example.nearby

import com.example.mesh.hex
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Everything between nearby phones is encrypted with keys made from the family's channel key. Whoever does not have it reads nothing and is not answered. */
object NearCrypto {
    private val random = SecureRandom()
    fun random(n: Int) = ByteArray(n).also(random::nextBytes)

    fun mac(key: ByteArray, vararg data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); data.forEach(::update); doFinal() }
    /** A key for one purpose. */
    fun derive(family: ByteArray, purpose: String) = mac(family, "ready nearby $purpose".toByteArray())

    private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, about: ByteArray?) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); about?.let(::updateAAD) }
    fun seal(key: ByteArray, nonce: ByteArray, plain: ByteArray, about: ByteArray? = null): ByteArray = gcm(Cipher.ENCRYPT_MODE, key, nonce, about).doFinal(plain)
    fun open(key: ByteArray, nonce: ByteArray, sealed: ByteArray, about: ByteArray? = null): ByteArray = gcm(Cipher.DECRYPT_MODE, key, nonce, about).doFinal(sealed)

    fun newPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    fun agree(mine: PrivateKey, theirs: ByteArray): ByteArray =
        KeyAgreement.getInstance("ECDH").run { init(mine); doPhase(KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(theirs)), true); generateSecret() }
}

/** What a parcel says, once opened. */
sealed class NearBody {
    class Attached(val name: String, val mime: String, val tag: String, val content: ByteArray)
    /** To the family; inside a [Box], to one person. [time]: seconds, as in the message's uid. */
    class Message(val from: String, val time: Long, val text: String, val file: Attached?) : NearBody()
    /** For the phones in [keys] only: the others of the family carry it without being able to read it. */
    class Box(val dev: String, val name: String, val pub: ByteArray, val keys: Map<String, ByteArray>, val sealed: ByteArray) : NearBody() {
        /** The phones it is for. */
        val to get() = keys.keys - NO_RADIO
        /** Whether a radio may pass it on. Not when its writer uses a radio already, or chose nearby phones only. */
        val radio get() = NO_RADIO !in keys
    }
    /** [by] has the message [uid]. */
    class Got(val uid: String, val by: String) : NearBody()
    /** The phone [dev] is [name]'s, and has the public key [pub]. */
    class Hello(val dev: String, val name: String, val pub: ByteArray) : NearBody()
    /** Where the phone [dev], [name]'s, is; without a [spot], it no longer shares that. [forHub]: whether whoever reaches the Hub may pass it on.
     * [fromHub]: another phone read it there, so it ends when the Hub no longer has it; then, or when it was heard by radio, [dev] stands for the person and not for a phone. */
    class Position(val dev: String, val name: String, val forHub: Boolean, val spot: Spot?, val fromHub: Boolean = false, /** Whether a radio may carry it on. */ val radio: Boolean = false) : NearBody()
    /** [acc] in metres, when known. [time]: seconds. */
    class Spot(val lat: Double, val lon: Double, val acc: Double?, val time: Long)

    companion object { /** In the place of a phone's id, which older versions pass over. */ const val NO_RADIO = "no-radio" }
}

class Offer(val id: String, val size: Int, val created: Long)

/**
 * The unit phones hand to each other: sealed once by who writes it, then carried as it is. The same message from the same family key always gives the same bytes
 * and so the same id, whichever phone packs it.
 */
object Parcel {
    const val MAX = 10 * 1024 * 1024 + 65_536
    const val KEEP_S = 7 * 86400L
    private const val VERSION = 1
    private const val HEAD = 5

    fun id(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).copyOf(16).hex()
    fun created(head: ByteArray) = ByteBuffer.wrap(head, 1, 4).int.toLong() and 0xFFFFFFFFL

    fun pack(family: ByteArray, created: Long, body: NearBody): ByteArray {
        val plain = write(body)
        val head = ByteBuffer.allocate(HEAD).put(VERSION.toByte()).putInt(created.toInt()).array()
        // Made from the content: never the same for two different ones.
        val nonce = NearCrypto.mac(NearCrypto.derive(family, "nonce"), head, plain).copyOf(12)
        return head + nonce + NearCrypto.seal(NearCrypto.derive(family, "parcel"), nonce, plain, head)
    }

    /** Null when none of the [families]' keys opens it. */
    fun open(families: List<ByteArray>, bytes: ByteArray): NearBody? {
        if (bytes.size < HEAD + 28 || bytes[0].toInt() != VERSION) return null
        for (f in families) try {
            return read(NearCrypto.open(NearCrypto.derive(f, "parcel"), bytes.copyOfRange(HEAD, HEAD + 12), bytes.copyOfRange(HEAD + 12, bytes.size), bytes.copyOf(HEAD)))
        } catch (_: GeneralSecurityException) { } catch (_: IOException) { return null }
        return null
    }

    /** [to]: the public key of each phone, by its id. */
    fun box(dev: String, name: String, pair: KeyPair, to: Map<String, ByteArray>, m: NearBody.Message, radio: Boolean = true): NearBody.Box {
        val key = NearCrypto.random(32)
        val pub = pair.public.encoded
        // The key is used once, and so is each wrapping of it: the nonce goes along.
        val keys = to.mapValues { (d, theirs) -> NearCrypto.random(12).let { it + NearCrypto.seal(wrap(NearCrypto.agree(pair.private, theirs), dev, d), it, key) } }
        return NearBody.Box(dev, name, pub, if (radio) keys else keys + (NearBody.NO_RADIO to ByteArray(0)), NearCrypto.seal(key, ByteArray(12), write(m)))
    }

    /** Null when it is for others. */
    fun unbox(b: NearBody.Box, dev: String, pair: KeyPair): NearBody.Message? = try {
        b.keys[dev]?.let { k ->
            val key = NearCrypto.open(wrap(NearCrypto.agree(pair.private, b.pub), b.dev, dev), k.copyOf(12), k.copyOfRange(12, k.size))
            read(NearCrypto.open(key, ByteArray(12), b.sealed)) as? NearBody.Message
        }
    } catch (_: GeneralSecurityException) { null } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }

    private fun wrap(secret: ByteArray, from: String, to: String) = NearCrypto.mac(secret, "ready nearby box $from $to".toByteArray())

    private fun write(b: NearBody): ByteArray = ByteArrayOutputStream().also { raw ->
        DataOutputStream(raw).run {
            fun bytes(x: ByteArray) { writeShort(x.size); write(x) }
            when (b) {
                is NearBody.Message -> {
                    writeByte(1); writeUTF(b.from); writeLong(b.time); writeUTF(b.text); writeBoolean(b.file != null)
                    b.file?.let { writeUTF(it.name); writeUTF(it.mime); writeUTF(it.tag); write(it.content) }
                }
                is NearBody.Box -> { writeByte(2); writeUTF(b.dev); writeUTF(b.name); bytes(b.pub); writeByte(b.keys.size); b.keys.forEach { (d, k) -> writeUTF(d); bytes(k) }; write(b.sealed) }
                is NearBody.Got -> { writeByte(3); writeUTF(b.uid); writeUTF(b.by) }
                is NearBody.Hello -> { writeByte(4); writeUTF(b.dev); writeUTF(b.name); bytes(b.pub) }
                is NearBody.Position -> {
                    writeByte(5); writeUTF(b.dev); writeUTF(b.name); writeBoolean(b.forHub); writeBoolean(b.spot != null)
                    b.spot?.let { writeDouble(it.lat); writeDouble(it.lon); writeDouble(it.acc ?: Double.NaN); writeLong(it.time) }
                    // Older versions do not write these, and do not look at them.
                    writeBoolean(b.fromHub); writeBoolean(b.radio)
                }
            }
        }
    }.toByteArray()

    private fun read(plain: ByteArray): NearBody {
        val raw = ByteArrayInputStream(plain)
        return DataInputStream(raw).run {
            fun bytes() = ByteArray(readUnsignedShort()).also(::readFully)
            fun rest() = ByteArray(raw.available()).also(::readFully)
            when (readByte().toInt()) {
                1 -> NearBody.Message(readUTF(), readLong(), readUTF(), if (readBoolean()) NearBody.Attached(readUTF(), readUTF(), readUTF(), rest()) else null)
                2 -> NearBody.Box(readUTF(), readUTF(), bytes(), (0 until readUnsignedByte()).associate { readUTF() to bytes() }, rest())
                3 -> NearBody.Got(readUTF(), readUTF())
                4 -> NearBody.Hello(readUTF(), readUTF(), bytes())
                5 -> NearBody.Position(readUTF(), readUTF(), readBoolean(), if (readBoolean()) NearBody.Spot(readDouble(), readDouble(), readDouble().takeIf { it.isFinite() && it >= 0 }, readLong()) else null, raw.available() > 0 && readBoolean(), raw.available() > 0 && readBoolean())
                else -> throw IOException("From a newer version of Ready")
            }
        }
    }
}

/** The parcels this phone carries, one file each, and pieces of those still arriving. */
class ParcelStore(private val dir: File, private val maxBytes: Long = 200L * 1024 * 1024, private val keepS: Long = Parcel.KEEP_S, private val most: Int = Parcel.MAX, private val aheadS: Long = 2 * 86400L) {
    private val all = HashMap<String, Offer>()
    /** Older ones were dropped for lack of room: not taken again. */
    private var floor = 0L

    init {
        dir.mkdirs()
        for (f in dir.listFiles().orEmpty()) {
            if (NAME.matches(f.name)) runCatching { all[f.name] = Offer(f.name, f.length().toInt(), Parcel.created(f.inputStream().use { i -> ByteArray(5).also { DataInputStream(i).readFully(it) } })) }.onFailure { f.delete() }
            else if (System.currentTimeMillis() - f.lastModified() > keepS * 1000) f.delete()
        }
        prune()
    }

    @Synchronized fun list(): List<Offer> = all.values.toList()
    @Synchronized operator fun get(id: String): Offer? = all[id]
    fun file(id: String) = File(dir, id)
    private fun part(id: String) = File(dir, "$id.part")

    @Synchronized fun wants(o: Offer): Boolean = NAME.matches(o.id) && o.id !in all && o.created > floor && fits(o)
    fun fits(o: Offer): Boolean { val now = System.currentTimeMillis() / 1000; return o.size in 33..most && o.created > now - keepS && o.created < now + aheadS }

    /** Its id. */
    @Synchronized fun add(bytes: ByteArray): String {
        val id = Parcel.id(bytes)
        if (id !in all) { part(id).run { writeBytes(bytes); renameTo(file(id)) }; all[id] = Offer(id, bytes.size, Parcel.created(bytes)); prune() }
        return id
    }

    @Synchronized fun remove(id: String) { all.remove(id); file(id).delete(); part(id).delete() }

    @Synchronized fun clear() { all.clear(); floor = 0; dir.listFiles().orEmpty().forEach { it.delete() } }

    fun arrived(id: String) = part(id).length().toInt()

    /** Adds the next piece. The whole parcel when it was the last one. Throws when what arrived is not what was promised. */
    fun piece(o: Offer, data: ByteArray): ByteArray? {
        val f = part(o.id)
        f.appendBytes(data)
        if (f.length() < o.size) return null
        val bytes = f.readBytes()
        if (Parcel.id(bytes) != o.id) { f.delete(); throw IOException("A parcel arrived damaged") }
        return bytes
    }

    @Synchronized fun prune() {
        val oldest = System.currentTimeMillis() / 1000 - keepS
        all.values.filter { it.created <= oldest }.forEach { remove(it.id) }
        var total = all.values.sumOf { it.size.toLong() }
        for (o in all.values.sortedBy { it.created }) { if (total <= maxBytes) break; total -= o.size; floor = o.created; remove(o.id) }
    }

    private companion object { val NAME = Regex("[0-9a-f]{32}") }
}
