package com.example.data.local

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The file "Export phone data" writes (.ready-phone): named entries, encrypted with a password. Everything is
 * streamed, so maps of several gigabytes never have to fit in memory.
 *
 * Header: magic, version, PBKDF2 rounds, salt, nonce prefix. Then AES-256-GCM chunks of [CHUNK] bytes, each with the
 * header as associated data and a nonce made of the prefix, the chunk's number and whether it is the last one: a chunk
 * that is changed, moved or missing, and a file cut short, all fail to open.
 * Inside: entries (1, name, modified time, length, bytes), then 0 and the number of entries.
 */
object PhoneDataFile {
    private val MAGIC = "RDYPHONE".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 1
    private const val ROUNDS = 600_000
    private const val CHUNK = 256 * 1024
    private const val TAG = 16
    private const val SALT = 16
    private const val PREFIX = 7
    const val MIN_PASSWORD = 8

    class BadFile(message: String) : IOException(message)

    fun isPhoneDataFile(firstBytes: ByteArray): Boolean =
        firstBytes.size >= MAGIC.size && firstBytes.copyOf(MAGIC.size).contentEquals(MAGIC)

    private fun cipher(password: String, header: ByteArray, mode: Int): (Int, Boolean, ByteArray, Int) -> ByteArray {
        val b = ByteBuffer.wrap(header, MAGIC.size + 1, header.size - MAGIC.size - 1)
        val rounds = b.int
        val salt = ByteArray(SALT).also { b.get(it) }
        val prefix = ByteArray(PREFIX).also { b.get(it) }
        if (rounds !in 10_000..5_000_000) throw BadFile("This file is damaged.")
        val spec = PBEKeySpec(password.toCharArray(), salt, rounds, 256)
        val key = try {
            SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        return { number, last, bytes, length ->
            val nonce = ByteBuffer.allocate(12).put(prefix).putInt(number).put(if (last) 1 else 0).array()
            c.init(mode, key, GCMParameterSpec(TAG * 8, nonce))
            c.updateAAD(header)
            c.doFinal(bytes, 0, length)
        }
    }

    class Writer(private val out: OutputStream, password: String, rounds: Int = ROUNDS) {
        private val header: ByteArray
        private val seal: (Int, Boolean, ByteArray, Int) -> ByteArray
        private val buf = ByteArray(CHUNK)
        private var used = 0
        private var chunk = 0
        var entries = 0
            private set

        init {
            require(password.length >= MIN_PASSWORD) { "The password needs at least $MIN_PASSWORD characters" }
            val rnd = SecureRandom()
            header = ByteBuffer.allocate(MAGIC.size + 1 + 4 + SALT + PREFIX).put(MAGIC).put(VERSION.toByte()).putInt(rounds)
                .put(ByteArray(SALT).also(rnd::nextBytes)).put(ByteArray(PREFIX).also(rnd::nextBytes)).array()
            seal = cipher(password, header, Cipher.ENCRYPT_MODE)
            out.write(header)
        }

        private val data = DataOutputStream(object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                var at = off
                var left = len
                while (left > 0) {
                    if (used == CHUNK) flushChunk(last = false)
                    val n = minOf(left, CHUNK - used)
                    System.arraycopy(b, at, buf, used, n)
                    used += n; at += n; left -= n
                }
            }
        })

        private fun flushChunk(last: Boolean) {
            out.write(seal(chunk++, last, buf, used))
            used = 0
        }

        fun entry(name: String, bytes: ByteArray, modified: Long = 0L) =
            entry(name, ByteArrayInputStream(bytes), bytes.size.toLong(), modified)

        /** [length] bytes of [from]; fails when it holds fewer. */
        fun entry(name: String, from: InputStream, length: Long, modified: Long = 0L, onBytes: (Int) -> Unit = {}) {
            data.writeByte(1)
            data.writeUTF(name)
            data.writeLong(modified)
            data.writeLong(length)
            val b = ByteArray(1 shl 16)
            var left = length
            while (left > 0) {
                val n = from.read(b, 0, minOf(left, b.size.toLong()).toInt())
                if (n < 0) throw IOException("$name changed while it was being saved. Try again.")
                data.write(b, 0, n)
                left -= n
                onBytes(n)
            }
            entries++
        }

        /** Writes the end of the file. Without it the file does not open. */
        fun finish() {
            data.writeByte(0)
            data.writeInt(entries)
            flushChunk(last = true)
            out.flush()
        }
    }

    class Entry(val name: String, val modified: Long, val length: Long, val content: InputStream) {
        fun bytes(max: Int = 256 * 1024 * 1024): ByteArray {
            if (length > max) throw BadFile("This file is damaged.")
            return ByteArray(length.toInt()).also { DataInputStream(content).readFully(it) }
        }
    }

    /** Reads every entry in order, then checks that the file is complete. Returns the number of entries. */
    fun read(from: InputStream, password: String, onEntry: (Entry) -> Unit): Int {
        val header = ByteArray(MAGIC.size + 1 + 4 + SALT + PREFIX)
        if (fill(from, header) < header.size || !isPhoneDataFile(header)) throw BadFile("This is not a Ready phone data file.")
        if (header[MAGIC.size].toInt() != VERSION) throw BadFile("This file was made by a newer version of Ready. Update the app first.")
        val open = cipher(password, header, Cipher.DECRYPT_MODE)

        val plain = object : InputStream() {
            private var sealed = ByteArray(CHUNK + TAG)
            private var next = ByteArray(CHUNK + TAG)
            private var nextLength = fill(from, next)
            private var chunk = 0
            private var buf = ByteArray(0)
            private var at = 0

            private fun more(): Boolean {
                while (at == buf.size) {
                    if (nextLength == 0) return false
                    val s = next; next = sealed; sealed = s
                    val length = nextLength
                    nextLength = if (length == s.size) fill(from, next) else 0
                    buf = try {
                        open(chunk, nextLength == 0, s, length)
                    } catch (e: GeneralSecurityException) {
                        throw BadFile(if (chunk == 0) "Wrong password, or the file is damaged." else "The file is damaged or incomplete.")
                    }
                    at = 0
                    chunk++
                }
                return true
            }

            override fun read(): Int = if (more()) buf[at++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!more()) return -1
                val n = minOf(len, buf.size - at)
                System.arraycopy(buf, at, b, off, n)
                at += n
                return n
            }
        }

        val data = DataInputStream(plain)
        var count = 0
        while (data.readByte().toInt() == 1) {
            val name = data.readUTF()
            val modified = data.readLong()
            val length = data.readLong()
            var left = length
            val content = object : InputStream() {
                override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 0xFF }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left <= 0L) return -1
                    val n = plain.read(b, off, minOf(len.toLong(), left).toInt())
                    if (n < 0) throw BadFile("The file is damaged or incomplete.")
                    left -= n
                    return n
                }
            }
            onEntry(Entry(name, modified, length, content))
            val rest = ByteArray(1 shl 16)
            while (content.read(rest, 0, rest.size) >= 0) Unit
            count++
        }
        if (data.readInt() != count || plain.read() != -1) throw BadFile("The file is damaged or incomplete.")
        return count
    }

    private fun fill(from: InputStream, b: ByteArray): Int {
        var n = 0
        while (n < b.size) {
            val r = from.read(b, n, b.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }
}
