package com.example.data.repository

import android.graphics.Bitmap
import androidx.room.withTransaction
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ReadyPhotos
import com.example.data.model.ReadyCollections
import com.example.data.remote.ReadyApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A photo chosen in an editor; [id] is null to remove the one there was. No [PhotoChange] at all means "leave it". */
data class PhotoChange(val id: Long?)

/**
 * Photos of supplies and household members: `photo_id` in their record, and one file per photo on the phone.
 *
 * On the Hub an id always means the same picture. A photo added here gets a negative id until a sync has uploaded it,
 * and every record that mentions it is then given the Hub's id. A negative id is never sent to the Hub.
 */
class HubPhotos(private val dir: File, private val db: FieldsteadDatabase) {
    interface Hub {
        /** Uploads a JPEG and returns its id. */
        suspend fun upload(jpeg: ByteArray): Long
        suspend fun download(id: Long, dest: File)
    }

    /** Goes up when photo files arrive or change name, so that pictures on screen look again. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    /** Changes when the same id can be another picture. */
    @Volatile var generation = 0
        private set

    /** Ids given by the Hub since the app started, for an editor or a write that still holds the old one. */
    private val uploaded = ConcurrentHashMap<Long, Long>()
    private val goneFromHub: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val downloading = Mutex()

    fun resolve(id: Long?): Long? = id?.let { uploaded[it] ?: it }

    private fun path(id: Long) = File(dir, "photo_$id.jpg")

    /** The picture, or null when it is not on this phone (yet). */
    fun file(id: Long?): File? = resolve(id)?.let(::path)?.takeIf { it.isFile }

    private fun stored(): Map<Long, File> = dir.listFiles().orEmpty()
        .mapNotNull { f -> Regex("photo_(-?\\d+)\\.jpg").matchEntire(f.name)?.let { it.groupValues[1].toLong() to f } }.toMap()

    /** Keeps [bitmap] on the phone and returns its id for the record's `photo_id`. */
    suspend fun add(bitmap: Bitmap): Long = withContext(Dispatchers.IO) {
        val jpeg = ReadyPhotos.toJpeg(bitmap, MAX_DIM)
        var id = -System.currentTimeMillis()
        while (path(id).exists()) id--
        val part = File(dir, "photo_$id.part")
        part.writeBytes(jpeg)
        check(part.renameTo(path(id))) { "This phone could not save the photo." }
        id
    }

    /** Keeps the JPEG [file], from another phone, under an id of this phone. */
    fun adopt(file: File): Long {
        var id = -System.currentTimeMillis()
        while (path(id).exists()) id--
        val part = File(dir, "photo_$id.part")
        file.copyTo(part, overwrite = true)
        check(part.renameTo(path(id))) { "This phone could not save the photo." }
        _version.update { it + 1 }
        return id
    }

    /** Keeps a picture from another phone of this Hub: under the Hub's id, or one made from its content. */
    fun keep(id: Long, jpeg: ByteArray) {
        if (path(id).isFile) return
        val part = File(dir, "photo_$id.part")
        part.writeBytes(jpeg)
        if (part.renameTo(path(id))) _version.update { it + 1 }
    }

    /** Pictures in use that the Hub has and this phone not. */
    suspend fun missing(): List<Long> = withContext(Dispatchers.IO) { ids(recordTexts()).filter { it > 0 && !path(it).isFile } }

    private suspend fun recordTexts(): List<String> =
        COLLECTIONS.flatMap { db.readyRecordDao().getAllForCollection(it) }.map { it.payloadJson }

    private suspend fun queuedTexts(): List<String> =
        db.pendingMutationDao().getAllOrdered().map { it.payloadJson } + db.syncConflictDao().getAll().flatMap { listOf(it.localJson, it.hubJson) }

    private fun ids(texts: List<String>): Set<Long> =
        texts.flatMapTo(HashSet()) { t -> PHOTO_ID.findAll(t).mapNotNull { it.groupValues[1].toLongOrNull() } }

    /**
     * Uploads the photos that saved records use and the Hub does not have. Returns false when the Hub is too old to keep
     * photos. A photo the Hub refuses is left for the next sync; a lost connection is thrown.
     * [link] queues `photo_id` for a record that was already synced without it.
     */
    suspend fun upload(hub: Hub, onSent: suspend (jpeg: ByteArray, id: Long) -> Unit = { _, _ -> }, link: suspend (collection: String, recordId: Long, photoId: Long) -> Unit): Boolean = withContext(Dispatchers.IO) {
        for (id in ids(recordTexts() + queuedTexts()).filter { it < 0 }.sortedDescending()) {
            val file = path(id)
            val realId = uploaded[id] ?: if (!file.isFile) {
                // The picture is lost (its record came from a backup): nothing can be shown or sent.
                rewrite(id, null)
                continue
            } else try {
                hub.upload(file.readBytes()).also { check(it > 0) { "The Hub did not keep the photo." } }
            } catch (e: ReadyApiException) {
                when {
                    e.statusCode == 404 -> return@withContext false
                    e.isNetworkError || e.statusCode == 401 || e.statusCode == 403 -> throw e
                    else -> continue
                }
            }
            if (file.isFile) file.copyTo(path(realId), overwrite = true)
            uploaded[id] = realId
            if (file.isFile) onSent(file.readBytes(), realId)
            rewrite(id, realId)
            file.delete()
            _version.update { it + 1 }

            val waiting = db.pendingMutationDao().getAllOrdered().filter { realId in ids(listOf(it.payloadJson)) }.map { it.collection to it.recordId }.toSet()
            COLLECTIONS.forEach { col ->
                db.readyRecordDao().getAllForCollection(col)
                    .filter { !it.isDeleted && realId in ids(listOf(it.payloadJson)) && (col to it.recordId) !in waiting }
                    .forEach { link(col, it.recordId, realId) }
            }
        }
        true
    }

    /** Everywhere on the phone that says [from] says [to] from now on. The id is unique, so replacing text is safe. */
    private suspend fun rewrite(from: Long, to: Long?) = db.withTransaction {
        val old = "\"photo_id\":$from"
        val new = "\"photo_id\":${to ?: "null"}"
        db.readyRecordDao().replaceText(old, new)
        db.pendingMutationDao().replaceText(old, new)
        db.syncConflictDao().replaceText(old, new)
        db.recordHistoryDao().replaceText(old, new)
    }

    /** Gets the photos in use that are not on the phone, so they show offline, and drops those nothing uses. */
    suspend fun refresh(hub: Hub) = withContext(Dispatchers.IO) {
        if (!downloading.tryLock()) return@withContext
        try {
            prune()
            for (id in ids(recordTexts()).filter { it > 0 && it !in goneFromHub && !path(it).isFile }) {
                if (dir.usableSpace < SPACE_TO_LEAVE) break
                try {
                    hub.download(id, path(id))
                    _version.update { it + 1 }
                } catch (e: ReadyApiException) {
                    if (e.statusCode == 404) goneFromHub.add(id) else break
                }
            }
        } finally {
            downloading.unlock()
        }
    }

    private suspend fun prune() {
        val history = db.recordHistoryDao().getRecent().flatMap { listOf(it.previousJson, it.afterJson) }
        val used = ids(recordTexts() + queuedTexts() + history)
        stored().forEach { (id, file) ->
            // A new photo is not in a record until its editor is saved.
            val open = id < 0 && System.currentTimeMillis() - file.lastModified() < 24 * 3_600_000L
            if (id !in used && !open) file.delete()
        }
    }

    /** Before the first sync with another Hub, where the same ids are other pictures. */
    fun forgetHubCopies() {
        stored().filterKeys { it > 0 }.values.forEach { it.delete() }
        goneFromHub.clear()
        uploaded.clear()
        generation++
        _version.update { it + 1 }
    }

    fun deleteAll() {
        stored().values.forEach { it.delete() }
        generation++
        _version.update { it + 1 }
    }

    companion object {
        val COLLECTIONS = listOf(ReadyCollections.INVENTORY, ReadyCollections.MEMBERS)
        private const val MAX_DIM = 1600
        private val PHOTO_ID = Regex("\"photo_id\":(-?\\d+)")

        /** Whether [payload] mentions a photo that is not on the Hub. */
        fun hasUnsent(payload: String): Boolean = PHOTO_ID.findAll(payload).any { it.groupValues[1].startsWith("-") }

        /** Fields only the user may set, taken out of what an assistant writes. */
        fun stripFrom(fields: JSONObject) {
            fields.remove("photo_id")
            fields.remove("photo_vault_id")
        }
    }
}
