package com.example.data.local

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom

/** A file of the Hub's document vault, as the Hub lists it or as it was when its copy was saved. */
data class VaultFile(
    val id: Long,
    val name: String,
    val mime: String,
    val path: String,
    val size: Long,
    val documentIds: List<Long>,
    val createdAt: String,
    val updatedAt: String,
    /** A copy is on this phone. */
    val saved: Boolean = false,
    /** The Hub has a newer version than the copy. */
    val outdated: Boolean = false,
    /** Listed by the Hub, as far as this phone knows. */
    val onHub: Boolean = true
) {
    /** The id alone is not enough: a vault that is erased and set up again starts over at 1. */
    val key: String get() = "$id-${createdAt.filter(Char::isLetterOrDigit)}"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("mime", mime).put("path", path).put("size", size)
        .put("document_ids", JSONArray(documentIds)).put("created_at", createdAt).put("updated_at", updatedAt)

    companion object {
        fun fromJson(o: JSONObject): VaultFile {
            fun text(k: String) = if (o.isNull(k)) "" else o.optString(k)
            val docs = o.optJSONArray("document_ids")
            return VaultFile(
                id = o.getLong("id"), name = text("name").ifBlank { "File" }, mime = text("mime"), path = text("path"),
                size = o.optLong("size"), documentIds = (0 until (docs?.length() ?: 0)).map { docs!!.getLong(it) },
                createdAt = text("created_at"), updatedAt = text("updated_at")
            )
        }
    }
}

/**
 * Vault files kept on the phone. Each is a [PhoneDataFile] encrypted with one random key; that key is itself in a
 * [PhoneDataFile] (`key`) encrypted with the vault password, and never leaves memory otherwise. The list of names is
 * encrypted too. Someone who has these files still needs the vault password.
 */
class VaultFiles(private val dir: File) {
    private val keyFile = File(dir, "key")
    private val indexFile = File(dir, "index")
    private fun fileOf(f: VaultFile) = File(dir, "${f.key}.file")

    /** How many copies there are; needs no password. */
    fun count(): Int = dir.list().orEmpty().count { it.endsWith(".file") }

    /** The key, when [password] is the one these copies were saved with; null when it is not. */
    fun unlock(password: String): String? {
        if (!keyFile.isFile) return null
        var key: String? = null
        return try {
            keyFile.inputStream().use { PhoneDataFile.read(it, password) { e -> key = String(e.bytes(1024)) } }
            key
        } catch (e: PhoneDataFile.BadFile) {
            null
        }
    }

    /** Protects [key] with [password]: a new key for an empty store, or the same one after the password changed. */
    fun protect(password: String, key: String = newKey()): String {
        replace(keyFile) { out -> PhoneDataFile.Writer(out, password).apply { entry("key", key.toByteArray()); finish() } }
        return key
    }

    @Synchronized
    fun list(key: String): List<VaultFile> {
        if (!indexFile.isFile) return emptyList()
        var files = emptyList<VaultFile>()
        try {
            indexFile.inputStream().use {
                PhoneDataFile.read(it, key) { e ->
                    val a = JSONArray(String(e.bytes()))
                    files = (0 until a.length()).map { i -> VaultFile.fromJson(a.getJSONObject(i)).copy(saved = true) }
                }
            }
        } catch (e: PhoneDataFile.BadFile) {
            // A damaged list must not keep the Hub's files closed too.
            return emptyList()
        }
        return files.filter { fileOf(it).isFile }
    }

    /** Encrypts [content] as it arrives; the previous copy stays until the new one is complete. */
    fun save(key: String, f: VaultFile, content: InputStream, onBytes: (Int) -> Unit = {}) {
        replace(fileOf(f)) { out ->
            PhoneDataFile.Writer(out, key, KEY_ROUNDS).apply {
                entry("content", content, f.size, onBytes = onBytes)
                if (content.read() != -1) throw IOException("${f.name} changed while it was being saved. Try again.")
                finish()
            }
        }
        writeIndex(key) { files -> files.filter { it.key != f.key } + f }
    }

    /** Gives the decrypted content to [use]. Only once this returns is the whole file known to be genuine. */
    fun open(key: String, f: VaultFile, use: (InputStream) -> Unit) {
        fileOf(f).inputStream().use { PhoneDataFile.read(it, key) { e -> use(e.content) } }
    }

    fun remove(key: String, f: VaultFile) {
        fileOf(f).delete()
        writeIndex(key) { files -> files.filter { it.key != f.key } }
    }

    fun removeAll() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }

    @Synchronized
    private fun writeIndex(key: String, change: (List<VaultFile>) -> List<VaultFile>) {
        val files = change(list(key))
        replace(indexFile) { out ->
            PhoneDataFile.Writer(out, key, KEY_ROUNDS).apply {
                entry("index", JSONArray(files.map { it.toJson() }).toString().toByteArray())
                finish()
            }
        }
    }

    private fun replace(dest: File, write: (java.io.OutputStream) -> Unit) {
        dir.mkdirs()
        val part = File(dir, dest.name + ".part")
        try {
            part.outputStream().buffered(1 shl 16).use(write)
            if (!part.renameTo(dest)) throw IOException("Could not save to this phone's storage")
        } finally {
            part.delete()
        }
    }

    private companion object {
        /** The key is random and 256 bits long, so stretching it adds nothing; this is the format's minimum. */
        const val KEY_ROUNDS = 10_000

        fun newKey(): String = Base64.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes), Base64.NO_WRAP)
    }
}
