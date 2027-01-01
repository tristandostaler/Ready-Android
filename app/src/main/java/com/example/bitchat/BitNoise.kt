package com.example.bitchat

import com.example.mesh.hex
import com.example.mesh.unhex
import com.google.crypto.tink.aead.internal.InsecureNonceChaCha20Poly1305
import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import com.google.crypto.tink.subtle.X25519
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.util.BitSet
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Who this phone is in Bitchat: one key to encrypt with, whose hash is its address, and one to sign with. They never leave the phone. */
class BitIdentity(private val noiseKey: ByteArray, signSeed: ByteArray) {
    val noise: ByteArray = X25519.publicFromPrivate(noiseKey)
    private val pair = Ed25519Sign.KeyPair.newKeyPairFromSeed(signSeed)
    private val signer = Ed25519Sign(pair.privateKey)
    val signing: ByteArray = pair.publicKey
    val fingerprint: String = fingerprint(noise)
    val id: String = fingerprint.take(16)
    val idBytes: ByteArray = id.unhex()
    fun sign(p: BitPacket): BitPacket = p.with(signature = signer.sign(p.signed()))
    fun handshake(initiator: Boolean) = NoiseHandshake(initiator, noiseKey)

    companion object {
        fun fingerprint(noise: ByteArray) = sha256(noise).hex()
        fun verify(p: BitPacket, key: ByteArray): Boolean {
            val s = p.signature ?: return false
            val v = try { Ed25519Verify(key) } catch (_: Exception) { return false }
            return p.signedForms().any { try { v.verify(s, it); true } catch (_: GeneralSecurityException) { false } }
        }
    }
}

internal fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach(::update); doFinal() }

/** `Noise_XX_25519_ChaChaPoly_SHA256`: both show and prove who they are, encrypted. */
class NoiseHandshake(val initiator: Boolean, private val own: ByteArray, prologue: ByteArray = ByteArray(0), private val once: ByteArray = X25519.generatePrivateKey()) {
    private var h = "Noise_XX_25519_ChaChaPoly_SHA256".toByteArray() // exactly 32 bytes
    private var ck = h
    private var k: ByteArray? = null
    private var n = 0L
    private var theirOnce: ByteArray? = null
    var theirs: ByteArray? = null; private set
    private var step = 0
    val hash get() = h
    val done get() = step == 3

    init { mix(prologue) }

    private fun mix(b: ByteArray) { h = sha256(h, b) }
    private fun mixKey(secret: ByteArray) {
        val t = hmac(ck, secret)
        ck = hmac(t, byteArrayOf(1)); k = hmac(t, ck, byteArrayOf(2)); n = 0
    }
    private fun dh(private: ByteArray, public: ByteArray): ByteArray = X25519.computeSharedSecret(private, public).also { s -> if (s.all { it == 0.toByte() }) throw GeneralSecurityException("A key that is no key") }
    private fun seal(b: ByteArray): ByteArray = (k?.let { InsecureNonceChaCha20Poly1305(it).encrypt(nonce(n++), b, h) } ?: b).also(::mix)
    private fun open(b: ByteArray): ByteArray { val p = k?.let { InsecureNonceChaCha20Poly1305(it).decrypt(nonce(n++), b, h) } ?: b; mix(b); return p }

    fun write(payload: ByteArray = ByteArray(0)): ByteArray {
        check((step % 2 == 0) == initiator && !done)
        val ours = X25519.publicFromPrivate(once)
        return when (step++) {
            0 -> { mix(ours); ours + seal(payload) }
            1 -> { mix(ours); mixKey(dh(once, theirOnce!!)); val s = seal(X25519.publicFromPrivate(own)); mixKey(dh(own, theirOnce!!)); ours + s + seal(payload) }
            else -> { val s = seal(X25519.publicFromPrivate(own)); mixKey(dh(own, theirOnce!!)); s + seal(payload) }
        }
    }

    /** Throws when it is not from who it should be. Of no use after that. */
    fun read(b: ByteArray): ByteArray {
        check((step % 2 == 0) != initiator && !done)
        fun part(from: Int, to: Int) = if (b.size < to) throw GeneralSecurityException("Too short") else b.copyOfRange(from, to)
        return when (step++) {
            0 -> { theirOnce = part(0, 32).also(::mix); open(part(32, b.size)) }
            1 -> {
                theirOnce = part(0, 32).also(::mix); mixKey(dh(once, theirOnce!!))
                theirs = open(part(32, 80)); mixKey(dh(once, theirs!!)); open(part(80, b.size))
            }
            else -> { theirs = open(part(0, 48)); mixKey(dh(once, theirs!!)); open(part(48, b.size)) }
        }
    }

    fun session(): NoiseSession {
        check(done)
        val t = hmac(ck, ByteArray(0)); val a = hmac(t, byteArrayOf(1)); val b = hmac(t, a, byteArrayOf(2))
        return if (initiator) NoiseSession(a, b, theirs!!) else NoiseSession(b, a, theirs!!)
    }

    companion object { internal fun nonce(n: Long): ByteArray = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putLong(n).array() }
}

/** An encrypted line to one phone. Each message says its number, as they may come in another order, or not at all. */
class NoiseSession(sendKey: ByteArray, readKey: ByteArray, val theirs: ByteArray) {
    private val sealer = InsecureNonceChaCha20Poly1305(sendKey)
    private val opener = InsecureNonceChaCha20Poly1305(readKey)
    private var next = 0L
    private var highest = -1L
    private var seen = BitSet()
    val used get() = next

    fun seal(b: ByteArray): ByteArray {
        if (next > 0xFFFF_FFFEL) throw GeneralSecurityException("Used up")
        val n = next++
        return ByteBuffer.allocate(4).putInt(n.toInt()).array() + sealer.encrypt(NoiseHandshake.nonce(n), b, ByteArray(0))
    }
    /** Throws when it is not from them, or came before. */
    fun open(b: ByteArray): ByteArray {
        if (b.size < 20) throw GeneralSecurityException("Too short")
        val n = ByteBuffer.wrap(b).int.toLong() and 0xFFFFFFFFL
        if (n <= highest - WINDOW || n <= highest && seen[(highest - n).toInt()]) throw GeneralSecurityException("Came before")
        val p = opener.decrypt(NoiseHandshake.nonce(n), b.copyOfRange(4, b.size), ByteArray(0))
        if (n > highest) {
            val by = n - highest
            val moved = BitSet(WINDOW)
            if (by < WINDOW) { var i = seen.nextSetBit(0); while (i in 0 until WINDOW - by.toInt()) { moved.set(i + by.toInt()); i = seen.nextSetBit(i + 1) } }
            seen = moved; highest = n
        }
        seen.set((highest - n).toInt())
        return p
    }
    private companion object { const val WINDOW = 1024 }
}

/**
 * How phones of a family know each other among all those with Bitchat: each adds to what it announces the real name of its user, sealed with the family's key and bound to its own
 * Bitchat key. Copied by someone else, it is worth nothing: they cannot prove to have that key.
 */
object BitFamily {
    private val WHAT = "ready bitchat name 1".toByteArray()
    fun mark(familyKey: String, noise: ByteArray, name: String): ByteArray {
        val k = hmac(familyKey.unhex(), WHAT); val n = name.toByteArray().let { if (it.size <= 180) it else com.example.mesh.fitUtf8(name, 180) }
        // The same name always gives the same bytes, so nobody sees when something changes that did not.
        val nonce = hmac(k, noise, n).copyOf(12)
        return nonce + InsecureNonceChaCha20Poly1305(k).encrypt(nonce, n, noise)
    }
    /** The name, when [mark] was made with this key. */
    fun name(familyKey: String, noise: ByteArray, mark: ByteArray): String? = if (mark.size < 29) null else
        try { InsecureNonceChaCha20Poly1305(hmac(familyKey.unhex(), WHAT)).decrypt(mark.copyOf(12), mark.copyOfRange(12, mark.size), noise).toString(Charsets.UTF_8) } catch (_: GeneralSecurityException) { null }
}
