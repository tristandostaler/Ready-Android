package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.withTransaction
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.LocalMap
import com.example.data.local.LocalMapStore
import com.example.data.local.MessageStore
import com.example.data.local.PhoneDataFile
import com.example.data.local.ThemePreferences
import com.example.data.model.AiChatEntity
import com.example.data.model.AiMessageEntity
import com.example.data.model.CachedSnapshotEntity
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.RecordHistoryEntity
import com.example.notifications.ReadyReminderScheduler
import com.example.security.ReadyBiometricLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** What "Export phone data" would save, and what has to reach the Hub first. */
data class PhoneDataSummary(
    val maps: Int,
    val tiles: Int,
    val attachments: Int,
    val chats: Int,
    val bytes: Long,
    val library: Int,
    val hubConnected: Boolean,
    /** Changes the Hub does not have yet; they are not in the file. */
    val unsynced: Int
)

data class PhoneTransferResult(val maps: Int, val tiles: Int, val attachments: Int, val chats: Int, val bytes: Long, val skipped: List<String>, val library: Int = 0)

/**
 * Moves what only this phone has to another install of the app: map files, saved map tiles, attachments, assistant
 * chats, messages, change history, settings, and the fields the Hub does not keep. Plan records are left out: they come back
 * from the Hub. So are logins, passcodes, API keys and the key of the family's radio channel.
 *
 * Importing only adds: it can be run again after a failure, or on a phone that already has data.
 */
class PhoneTransfer(
    private val context: Context,
    private val db: FieldsteadDatabase,
    private val prefs: ThemePreferences,
    private val localMaps: LocalMapStore,
    private val library: PhoneLibrary,
    private val messages: MessageStore
) {
    private val files: File = context.filesDir
    private val tilesDir = File(files, "map_tiles")
    private val docsDir = File(files, "doc_vault")
    private val hubFilesDir = File(files, "hub_files")
    private val mapsDir = File(files, "local_maps")
    private val roadColors get() = context.getSharedPreferences("road_colors", Context.MODE_PRIVATE)

    private class Source(val name: String, val file: File)

    private fun sources(maps: List<LocalMap>, attachments: List<DocumentAttachmentEntity>): List<Source> = buildList {
        maps.forEach { add(Source("local_maps/${it.file}", File(mapsDir, it.file))) }
        attachments.forEach { add(Source("doc_vault/${it.localFileName}", File(docsDir, it.localFileName))) }
        // Library files no site and no Hub has; the others are listed, and download again.
        library.forTransfer().filter(library::onlyHere).forEach { add(Source("library/${it.file}", library.fileOf(it))) }
        hubFilesDir.listFiles().orEmpty().forEach { add(Source("hub_files/${it.name}", it)) }
        messages.filesForTransfer().forEach { add(Source("messages/${it.name}", it)) }
        // Tiles under "osm" come from old builds and are thrown away by the map; "osm-v2" are the good ones.
        tilesDir.listFiles().orEmpty().filter { it.name != "osm" }.forEach { source ->
            source.walkTopDown().filter { it.isFile }.forEach { add(Source("map_tiles/${it.relativeTo(tilesDir).invariantSeparatorsPath}", it)) }
        }
    }.filter { allowed(it.name) && it.file.isFile }

    suspend fun summary(): PhoneDataSummary = withContext(Dispatchers.IO) {
        val attachments = db.documentAttachmentDao().getAll()
        val src = sources(localMaps.list(), attachments)
        val pendingSettings = snapshot("settings_pending").length()
        PhoneDataSummary(
            maps = src.count { isMap(it.name) },
            tiles = src.count { it.name.startsWith("map_tiles/") },
            attachments = src.count { it.name.startsWith("doc_vault/") },
            chats = db.readyAiDao().getAllChats().size,
            bytes = src.sumOf { it.file.length() },
            library = src.count { it.name.startsWith("library/") },
            hubConnected = prefs.getServerConfigSnapshot().isConfigured,
            unsynced = db.pendingMutationDao().getAllOrdered().size + db.syncConflictDao().getAll().size + pendingSettings
        )
    }

    /** Writes the file, then reads it back from where it was saved, so a file reported as saved is known to open. */
    suspend fun export(to: Uri, password: String, onProgress: (String, Float) -> Unit): PhoneTransferResult = withContext(Dispatchers.IO) {
        val alive = coroutineContext
        try {
            // "wt" empties a file that is being replaced; not every storage app knows it.
            val out = runCatching { context.contentResolver.openOutputStream(to, "wt") }.getOrNull()
                ?: context.contentResolver.openOutputStream(to, "w") ?: throw IOException("Could not write to that place")
            val (written, result) = out.buffered(1 shl 16).use { write(it, password, { alive.ensureActive() }, onProgress) }
            var read = 0L
            val total = result.bytes.coerceAtLeast(1)
            val checked = (context.contentResolver.openInputStream(to) ?: throw IOException("Could not read the file back")).use { input ->
                PhoneDataFile.read(input, password) { e ->
                    alive.ensureActive()
                    drain(e.content) { alive.ensureActive(); read += it; onProgress("Checking the file", (read.toFloat() / total).coerceAtMost(1f)) }
                }
            }
            if (checked != written) throw IOException("The saved file is not complete. Try again.")
            result
        } catch (e: Throwable) {
            // Never leave a file behind that looks like a good one.
            withContext(NonCancellable) { runCatching { DocumentsContract.deleteDocument(context.contentResolver, to) } }
            throw e
        }
    }

    internal suspend fun write(out: OutputStream, password: String, alive: () -> Unit, onProgress: (String, Float) -> Unit): Pair<Int, PhoneTransferResult> {
        val skipped = mutableListOf<String>()
        val attachments = db.documentAttachmentDao().getAll().filter {
            File(docsDir, it.localFileName).isFile.also { ok -> if (!ok) skipped += "attachment \"${it.displayName}\" (its file is missing)" }
        }
        val maps = localMaps.list().filter {
            File(mapsDir, it.file).isFile.also { ok -> if (!ok) skipped += "map \"${it.name}\" (its file is missing)" }
        }
        val src = sources(maps, attachments)
        val total = src.sumOf { it.file.length() }

        val w = PhoneDataFile.Writer(out, password)
        w.entry("data.json", JSONObject().apply {
            put("bytes", total)
            put("maps", JSONArray(maps.map { it.toJson() }))
            put("attachments", JSONArray(attachments.map { a ->
                JSONObject().put("documentId", a.documentId).put("displayName", a.displayName).put("mimeType", a.mimeType)
                    .put("localFileName", a.localFileName).put("sizeBytes", a.sizeBytes).put("createdAtMillis", a.createdAtMillis)
            }))
            put("library", JSONArray(library.forTransfer().map { it.toJson() }))
            put("settings", prefs.exportPhoneSettings())
            put("roadColors", JSONObject(roadColors.all.filterValues { it is String }))
            put("guides", JSONArray(db.survivalGuideDao().getMarked().map { g ->
                JSONObject().put("id", g.id).put("bookmarked", g.isBookmarked).put("reviewed", g.isReviewed)
            }))
            put("history", JSONArray(db.recordHistoryDao().getRecent().map { h ->
                JSONObject().put("collection", h.collection).put("recordId", h.recordId).put("recordTitle", h.recordTitle).put("op", h.op)
                    .put("source", h.source).put("previousJson", h.previousJson).put("afterJson", h.afterJson)
                    .put("createdAtMillis", h.createdAtMillis).put("reverted", h.reverted)
            }))
            put("fields", phoneOnlyFields())
            put("messages", messages.export())
        }.toString().toByteArray())

        var chats = 0
        db.readyAiDao().getAllChats().forEach { chat ->
            alive()
            // A chat with very large photos may not fit in one database read; don't lose the maps over it.
            runCatching { db.readyAiDao().getMessagesOnce(chat.id) }.onSuccess { messages ->
                w.entry("chats/${chat.id}.json", chatJson(chat, messages).toString().toByteArray())
                chats++
            }.onFailure { skipped += "chat \"${chat.title}\"" }
        }

        var done = 0L
        src.forEach { s ->
            alive()
            val modified = s.file.lastModified()
            if (s.name.startsWith("map_tiles/")) {
                // A tile can be replaced by a fresher one at any time: read it whole.
                val bytes = s.file.readBytes()
                w.entry(s.name, bytes, modified)
                done += bytes.size
                onProgress("Saving", (done.toFloat() / total.coerceAtLeast(1)).coerceAtMost(1f))
            } else s.file.inputStream().use { input ->
                w.entry(s.name, input, input.channel.size(), modified) { n ->
                    alive()
                    done += n
                    onProgress("Saving", (done.toFloat() / total.coerceAtLeast(1)).coerceAtMost(1f))
                }
            }
        }
        w.finish()
        return w.entries to result(src.map { it.name }, chats, done, skipped)
    }

    suspend fun import(from: Uri, password: String, onProgress: (String, Float) -> Unit): PhoneTransferResult = withContext(Dispatchers.IO) {
        val alive = coroutineContext
        (context.contentResolver.openInputStream(from) ?: throw IOException("Could not read that file")).buffered(1 shl 16)
            .use { read(it, password, { alive.ensureActive() }, onProgress) }
    }

    internal suspend fun read(from: InputStream, password: String, alive: () -> Unit, onProgress: (String, Float) -> Unit): PhoneTransferResult {
        var data: JSONObject? = null
        var total = 1L
        var done = 0L
        var chats = 0
        val names = mutableListOf<String>()
        PhoneDataFile.read(from, password) { e ->
            alive()
            when {
                e.name == "data.json" -> {
                    data = JSONObject(String(e.bytes())).also { total = it.optLong("bytes").coerceAtLeast(1) }
                    if (files.usableSpace in 1 until total) {
                        throw IOException("Not enough free space: this needs ${total / 1_000_000} MB, and ${files.usableSpace / 1_000_000} MB are free.")
                    }
                }
                data == null -> throw PhoneDataFile.BadFile("The file is damaged or incomplete.")
                e.name.startsWith("chats/") -> { runBlocking { addChat(JSONObject(String(e.bytes()))) }; chats++ }
                allowed(e.name) -> {
                    saveFile(e) { n -> alive(); done += n; onProgress("Importing", (done.toFloat() / total).coerceAtMost(1f)) }
                    names += e.name
                }
            }
        }
        // The whole file was read and is genuine: now list the files that were copied, and add the rest.
        apply(data ?: throw PhoneDataFile.BadFile("The file is damaged or incomplete."))
        return result(names, chats, done, emptyList())
    }

    private fun saveFile(e: PhoneDataFile.Entry, onBytes: (Int) -> Unit) {
        val dest = when {
            e.name.startsWith("library/") -> File(library.dir, e.name.removePrefix("library/"))
            e.name.startsWith("messages/") -> messages.fileForImport(e.name.removePrefix("messages/"))
            else -> File(files, e.name)
        }
        // Never replace a newer tile, or a file that is already here.
        val keep = dest.isFile && if (e.name.startsWith("map_tiles/")) dest.lastModified() >= e.modified else dest.length() == e.length
        if (keep) { drain(e.content, onBytes); return }
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        try {
            part.outputStream().use { out ->
                val b = ByteArray(1 shl 16)
                while (true) { val n = e.content.read(b, 0, b.size); if (n < 0) break; out.write(b, 0, n); onBytes(n) }
            }
            if (!part.renameTo(dest)) throw IOException("Could not save ${e.name}")
        } finally {
            part.delete()
        }
        if (e.modified > 0) dest.setLastModified(e.modified)
    }

    private suspend fun apply(data: JSONObject) {
        localMaps.adopt(data.objects("maps").map(LocalMap::fromJson).filter { allowed("local_maps/${it.file}") })

        library.adopt(data.objects("library").map { com.example.data.model.LibraryItem.fromJson(it) })

        val attachmentDao = db.documentAttachmentDao()
        val have = attachmentDao.getAll().map { it.localFileName }.toSet()
        db.withTransaction {
            data.objects("attachments").forEach { a ->
                val file = a.getString("localFileName")
                if (file !in have && allowed("doc_vault/$file")) attachmentDao.insert(
                    DocumentAttachmentEntity(
                        documentId = a.getLong("documentId"), displayName = a.getString("displayName"), mimeType = a.getString("mimeType"),
                        localFileName = file, sizeBytes = a.getLong("sizeBytes"), createdAtMillis = a.getLong("createdAtMillis")
                    )
                )
            }
            val known = db.recordHistoryDao().getRecent().map { Triple(it.collection, it.recordId, it.createdAtMillis) }.toSet()
            // Oldest first, so entries of the same moment keep their order.
            data.objects("history").reversed().forEach { h ->
                val entry = RecordHistoryEntity(
                    collection = h.getString("collection"), recordId = h.getLong("recordId"), recordTitle = h.getString("recordTitle"),
                    op = h.getString("op"), source = h.getString("source"), previousJson = h.getString("previousJson"),
                    afterJson = h.getString("afterJson"), createdAtMillis = h.getLong("createdAtMillis"), reverted = h.getBoolean("reverted")
                )
                if (Triple(entry.collection, entry.recordId, entry.createdAtMillis) !in known) db.recordHistoryDao().insert(entry)
            }
            data.objects("guides").forEach { g ->
                if (g.getBoolean("bookmarked")) db.survivalGuideDao().updateBookmarked(g.getString("id"), true)
                if (g.getBoolean("reviewed")) db.survivalGuideDao().updateReviewed(g.getString("id"), true)
            }
            // Joined to the plan's records when the Hub sends them.
            db.cachedSnapshotDao().upsert(CachedSnapshotEntity(FIELDS_IMPORTED, (data.optJSONObject("fields") ?: JSONObject()).toString()))
        }

        data.optJSONObject("messages")?.let(messages::import)

        data.optJSONObject("roadColors")?.let { c ->
            roadColors.edit().apply { c.keys().forEach { putString(it, c.getString(it)) } }.apply()
        }
        prefs.importPhoneSettings(data.optJSONObject("settings") ?: JSONObject(), canLock = ReadyBiometricLock.isDeviceAuthenticationAvailable(context))
        val reminders = prefs.getReminderSettingsSnapshot()
        if (reminders.enabled) runCatching { ReadyReminderScheduler.syncSchedule(context, reminders) }
    }

    internal fun chatJson(chat: AiChatEntity, messages: List<AiMessageEntity>) = JSONObject()
        .put("title", chat.title).put("source", chat.source).put("hubChatId", chat.hubChatId ?: JSONObject.NULL)
        .put("updatedAtMillis", chat.updatedAtMillis)
        .put("messages", JSONArray(messages.map { m ->
            JSONObject().put("role", m.role).put("content", m.content).put("reasoning", m.reasoning).put("toolsJson", m.toolsJson)
                .put("batchId", m.batchId ?: JSONObject.NULL).put("createdAtMillis", m.createdAtMillis).put("attachmentsJson", m.attachmentsJson)
        }))

    /** False when it is here already. */
    internal suspend fun addChat(c: JSONObject): Boolean {
        val dao = db.readyAiDao()
        val chat = AiChatEntity(
            title = c.getString("title"), source = c.getString("source"),
            hubChatId = if (c.isNull("hubChatId")) null else c.getLong("hubChatId"), updatedAtMillis = c.getLong("updatedAtMillis")
        )
        return db.withTransaction {
            if (dao.getAllChats().any { it.title == chat.title && it.updatedAtMillis == chat.updatedAtMillis }) return@withTransaction false
            val id = dao.insertChat(chat)
            c.objects("messages").forEach { m ->
                dao.insertMessage(
                    AiMessageEntity(
                        chatId = id, role = m.getString("role"), content = m.getString("content"), reasoning = m.getString("reasoning"),
                        toolsJson = m.getString("toolsJson"), batchId = if (m.isNull("batchId")) null else m.getString("batchId"),
                        createdAtMillis = m.getLong("createdAtMillis"), attachmentsJson = m.getString("attachmentsJson")
                    )
                )
            }
            true
        }
    }

    private suspend fun snapshot(key: String): JSONObject =
        runCatching { JSONObject(db.cachedSnapshotDao().getSnapshot(key)?.payloadJson ?: "{}") }.getOrDefault(JSONObject())

    /** The fields the last sync found the Hub does not keep ({collection: {id: {field: value}}}), with their current values. */
    private suspend fun phoneOnlyFields(): JSONObject {
        val out = snapshot(FIELDS)
        out.keys().forEach { col ->
            val rows = out.getJSONObject(col)
            rows.keys().forEach { id ->
                val now = db.readyRecordDao().getByKey(col, id.toLong())?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() }
                val fields = rows.getJSONObject(id)
                if (now != null) fields.keys().asSequence().toList().forEach { k -> if (now.has(k)) fields.put(k, now.get(k)) }
            }
        }
        // Imported and not synced since: still waiting for their records.
        val waiting = snapshot(FIELDS_IMPORTED)
        waiting.keys().forEach { col ->
            val rows = out.optJSONObject(col) ?: JSONObject().also { out.put(col, it) }
            waiting.getJSONObject(col).let { w -> w.keys().forEach { rows.put(it, w.get(it)) } }
        }
        return out
    }

    private fun drain(from: InputStream, onBytes: (Int) -> Unit) {
        val b = ByteArray(1 shl 16)
        while (true) { val n = from.read(b, 0, b.size); if (n < 0) break; onBytes(n) }
    }

    private fun isMap(name: String) = name.startsWith("local_maps/") || name.startsWith("hub_files/map_")

    private fun result(names: List<String>, chats: Int, bytes: Long, skipped: List<String>) = PhoneTransferResult(
        maps = names.count(::isMap), tiles = names.count { it.startsWith("map_tiles/") },
        attachments = names.count { it.startsWith("doc_vault/") }, chats = chats, bytes = bytes, skipped = skipped, library = names.count { it.startsWith("library/") }
    )

    companion object {
        /** Snapshots of the fields only this phone keeps: as of the last sync, and imported but not synced yet. */
        const val FIELDS = "phone_fields"
        const val FIELDS_IMPORTED = "phone_fields_imported"

        // The only places a file may be read from or written to. Of the Hub's files, only map PDFs: manuals and
        // receipts download again.
        private val PLACES = listOf(
            Regex("map_tiles/[A-Za-z0-9-]+/\\d+/\\d+/\\d+\\.tile"), Regex("local_maps/\\d+\\.mbtiles"),
            Regex("doc_vault/[A-Za-z0-9_-]+\\.[A-Za-z0-9]+"), Regex("library/\\d+\\.[a-z0-9]{1,5}"), Regex("hub_files/map_\\d+\\.pdf"),
            // Photos no Hub has yet; the others download again.
            Regex("hub_files/photo_-\\d+\\.jpg"),
            // The same for manuals and receipts that came from another phone.
            Regex("hub_files/(manual|doc)_-\\d+\\.[A-Za-z0-9]{1,8}"),
            // Pictures and files in messages.
            Regex("messages/[0-9a-f]{8}")
        )

        internal fun allowed(name: String) = PLACES.any { it.matches(name) }

        private fun JSONObject.objects(key: String): List<JSONObject> =
            optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
    }
}
