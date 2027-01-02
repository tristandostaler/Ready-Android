package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.mesh.RadioPreset
import com.example.mesh.RadioPresets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** How far a message is on one of its ways. */
/** ONCE: it went out by the handheld radio on FRS or GMRS, where nobody confirms by itself. The database has their numbers: add new ones at the end. */
enum class Sent { NO, WAITING, SENT, CONFIRMED, FAILED, ONCE }

data class MessageFile(val name: String, val mime: String, val size: Long, val tag: String, val hubId: String?, /** Bytes on this phone; 0 when it is not here. */ val have: Long)

data class ChatMessage(
    val id: Long, val chat: String, val uid: String, val mine: Boolean, val from: String, val time: Long, val text: String, val file: MessageFile?,
    val hub: Sent, val mesh: Sent, val route: String, val viaMesh: Boolean, val error: String,
    /** By nearby phones: SENT once another phone carries it. [nearId]: the parcel it travels in. */
    val near: Sent = Sent.NO, val viaNear: Boolean = false, val nearId: String? = null,
    /** By Bitchat: to the family, SENT once one of its phones confirmed it, CONFIRMED when all that are known did. [bitId]: who sent it and its number there, when they wait for a sign that it was read. */
    val bit: Sent = Sent.NO, val viaBit: Boolean = false, val bitId: String? = null,
    /** By a handheld radio with a packet modem: SENT while nobody confirmed it yet. */
    val packet: Sent = Sent.NO, val viaPacket: Boolean = false
)

data class ChatInfo(val chat: String, val title: String, val last: ChatMessage?, val unread: Int, val compress: Boolean)

/**
 * Messages, on this phone only. A database of its own, kept where Android's cloud backup does not look: what a family writes and the key of its channel stay
 * on its phones and its Hub.
 */
class MessageStore(context: Context, val dir: File = File(context.noBackupFilesDir, "messages")) {
    private val filesDir = File(dir, "files").apply { mkdirs() }

    private val helper = object : SQLiteOpenHelper(context, File(dir, "messages.db").path, null, 5) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, chat TEXT NOT NULL, uid TEXT NOT NULL, mine INTEGER NOT NULL, name TEXT NOT NULL, time INTEGER NOT NULL, " +
                    "text TEXT NOT NULL, file_name TEXT, file_mime TEXT, file_size INTEGER, file_tag TEXT, file_hub TEXT, have INTEGER NOT NULL DEFAULT 0, " +
                    "hub INTEGER NOT NULL, mesh INTEGER NOT NULL, route TEXT NOT NULL, via_mesh INTEGER NOT NULL, error TEXT NOT NULL DEFAULT '', $NEAR, $READS, $BIT, $PACKET, UNIQUE(chat, uid, mine))"
            )
            db.execSQL("CREATE INDEX messages_time ON messages(chat, time)")
            db.execSQL("CREATE TABLE chats(chat TEXT PRIMARY KEY, title TEXT NOT NULL, read_id INTEGER NOT NULL DEFAULT 0, compress INTEGER NOT NULL DEFAULT 1)")
            db.execSQL("CREATE TABLE kv(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL(BIT_GOT)
        }
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {
            if (from < 2) NEAR.split(", ").forEach { db.execSQL("ALTER TABLE messages ADD COLUMN $it") }
            if (from < 3) {
                READS.split(", ").forEach { db.execSQL("ALTER TABLE messages ADD COLUMN $it") }
                // Where exactly these are on the Hub is not known, but not after the last one seen.
                db.execSQL("UPDATE messages SET hub_rev = COALESCE((SELECT CAST(value AS INTEGER) FROM kv WHERE key = 'rev'), 0) WHERE hub = ${Sent.CONFIRMED.ordinal} AND (chat = 'family' OR chat LIKE 'p:%')")
            }
            if (from < 4) { BIT.split(", ").forEach { db.execSQL("ALTER TABLE messages ADD COLUMN $it") }; db.execSQL(BIT_GOT) }
            if (from < 5) PACKET.split(", ").forEach { db.execSQL("ALTER TABLE messages ADD COLUMN $it") }
        }
    }
    private val db get() = helper.writableDatabase

    private val _changes = MutableStateFlow(0L)
    /** Grows with every change. */
    val changes: StateFlow<Long> = _changes
    private fun changed() { synchronized(_changes) { _changes.value++ } }

    // ---- small values ----

    /** Parts of the list of conversations that the user closed. */
    fun folded(): Set<String> = get("folded").orEmpty().split(',').filter { it.isNotEmpty() }.toSet()
    fun setFolded(part: String, closed: Boolean) { set("folded", (if (closed) folded() + part else folded() - part).joinToString(",")) }

    operator fun get(key: String): String? = db.rawQuery("SELECT value FROM kv WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
    operator fun set(key: String, value: String?) {
        if (value == null) db.delete("kv", "key = ?", arrayOf(key))
        else db.insertWithOnConflict("kv", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)
        changed()
    }

    // ---- messages ----

    fun find(chat: String, uid: String, mine: Boolean) = query("chat = ? AND uid = ? AND mine = ?", chat, uid, if (mine) "1" else "0").firstOrNull()
    fun byId(id: Long) = query("id = ?", "$id").firstOrNull()
    fun list(chat: String, limit: Int): List<ChatMessage> = query("chat = ?", chat, order = "time DESC, id DESC LIMIT $limit").reversed()
    fun waitingForHub() = query("hub = ${Sent.WAITING.ordinal}", order = "time, id")
    fun waitingForMesh() = query("mesh = ${Sent.WAITING.ordinal}", order = "time, id")
    /** Messages that no parcel was made for yet: those of this phone, and what the family said since [since] by other ways. */
    fun toPack(since: Long) = query(
        "near_id IS NULL AND (near = ${Sent.WAITING.ordinal} OR (near = ${Sent.NO.ordinal} AND chat = 'family' AND time > ? AND route NOT IN ('HUB', 'MESH', 'BITCHAT', 'PACKET'))) AND (file_tag IS NULL OR have > 0)", "$since", order = "time, id"
    )
    /** Messages of this phone for the handheld radio that are not confirmed. [failed]: also those given up, or that went out once. */
    fun packetsOut(failed: Boolean = false) = query("mine = 1 AND packet IN (${Sent.WAITING.ordinal}, ${Sent.SENT.ordinal}${if (failed) ", ${Sent.FAILED.ordinal}, ${Sent.ONCE.ordinal}" else ""})", order = "time, id")
    fun waitingForNear() = query("near = ${Sent.WAITING.ordinal}")
    fun waitingForBit() = query("bit = ${Sent.WAITING.ordinal} AND mine = 1", order = "time, id")
    /** What this phone said to the family by Bitchat after [since]: whoever comes now gets it too. */
    fun saidByBit(since: Long) = query("bit IN (${Sent.SENT.ordinal}, ${Sent.CONFIRMED.ordinal}) AND mine = 1 AND chat = 'family' AND time > ?", "$since", order = "time, id")
    /** Messages not read yet whose senders wait for a sign. */
    fun unreadByBit(chat: String): List<String> = query("chat = ? AND mine = 0 AND bit_id IS NOT NULL AND id > COALESCE((SELECT read_id FROM chats WHERE chat = messages.chat), 0)", chat).mapNotNull { it.bitId }
    /** Who confirmed which part of message [id]. */
    fun bitGot(id: Long): Set<Pair<String, Int>> = db.rawQuery("SELECT fp, part FROM bit_got WHERE id = ?", arrayOf("$id")).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) } }
    fun addBitGot(id: Long, fingerprint: String, part: Int) { db.execSQL("INSERT OR IGNORE INTO bit_got(id, fp, part) VALUES(?, ?, ?)", arrayOf<Any>(id, fingerprint, part)) }
    fun byTag(tag: String) = query("file_tag = ?", tag)
    /** What the family said after [time] and is whole on this phone. */
    fun familySince(time: Long) = query("chat = 'family' AND time > ? AND (file_tag IS NULL OR have > 0)", "$time")
    /** Messages of this phone to [chat] that only failed because the other radio was silent. */
    fun unconfirmed(chat: String, error: String, since: Long) = query("chat = ? AND mine = 1 AND mesh = ${Sent.FAILED.ordinal} AND error = ? AND time > ?", chat, error, "$since", order = "time, id")
    /** Whether a piece of the family's file or long text [id] brings nothing new. */
    fun hasOfFamily(id: String) = byTag(id).any { it.file!!.have > 0 } || query("chat = 'family' AND file_tag IS NULL AND substr(uid, 1, 8) = ?", id).isNotEmpty()

    private fun query(where: String, vararg args: String, order: String = "id"): List<ChatMessage> =
        db.rawQuery("SELECT * FROM messages WHERE $where ORDER BY $order", args).use { c -> buildList { while (c.moveToNext()) add(read(c)) } }

    private fun read(c: Cursor): ChatMessage {
        fun s(n: String) = c.getString(c.getColumnIndexOrThrow(n))
        fun l(n: String) = c.getLong(c.getColumnIndexOrThrow(n))
        val file = s("file_name")?.let { MessageFile(it, s("file_mime").orEmpty(), l("file_size"), s("file_tag").orEmpty(), s("file_hub"), l("have")) }
        return ChatMessage(
            l("id"), s("chat"), s("uid"), l("mine") == 1L, s("name"), l("time"), s("text"), file,
            Sent.entries[l("hub").toInt()], Sent.entries[l("mesh").toInt()], s("route"), l("via_mesh") == 1L, s("error"),
            Sent.entries[l("near").toInt()], l("via_near") == 1L, s("near_id"),
            Sent.entries[l("bit").toInt()], l("via_bit") == 1L, s("bit_id"),
            Sent.entries[l("packet").toInt()], l("via_packet") == 1L
        )
    }

    /** Adds [m] (its id is ignored) and gives its id, or null when it is here already. */
    fun add(m: ChatMessage, title: String): Long? {
        ensureChat(m.chat, title)
        val id = db.insertWithOnConflict("messages", null, ContentValues().apply {
            put("chat", m.chat); put("uid", m.uid); put("mine", if (m.mine) 1 else 0); put("name", m.from); put("time", m.time); put("text", m.text)
            m.file?.let { put("file_name", it.name); put("file_mime", it.mime); put("file_size", it.size); put("file_tag", it.tag); put("file_hub", it.hubId); put("have", it.have) }
            put("hub", m.hub.ordinal); put("mesh", m.mesh.ordinal); put("route", m.route); put("via_mesh", if (m.viaMesh) 1 else 0); put("error", m.error)
            put("near", m.near.ordinal); put("via_near", if (m.viaNear) 1 else 0); put("near_id", m.nearId)
            put("packet", m.packet.ordinal); put("via_packet", if (m.viaPacket) 1 else 0)
            put("bit", m.bit.ordinal); put("via_bit", if (m.viaBit) 1 else 0); put("bit_id", m.bitId)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        // Other channels of the radio can be busy: the latest are enough.
        if (id > 0 && m.chat.startsWith("c:") && id % 50 == 0L) db.execSQL("DELETE FROM messages WHERE chat = ? AND id NOT IN (SELECT id FROM messages WHERE chat = ? ORDER BY id DESC LIMIT 500)", arrayOf(m.chat, m.chat))
        if (id > 0 && m.chat == PUBLIC && (m.file != null || id % 50 == 0L)) trimPublic()
        if (id > 0) changed()
        return id.takeIf { it > 0 }
    }

    /** Strangers fill it: the latest messages are enough, and fewer of their files. */
    private fun trimPublic() {
        val all = query("chat = ?", PUBLIC, order = "id DESC")
        (all.drop(500) + all.filter { it.file != null }.drop(30)).distinctBy { it.id }.forEach(::delete)
    }

    private fun update(id: Long, values: ContentValues) { db.update("messages", values, "id = ?", arrayOf("$id")); changed() }
    fun setHub(id: Long, s: Sent, error: String = "") = update(id, ContentValues().apply { put("hub", s.ordinal); put("error", error) })
    fun setMesh(id: Long, s: Sent, error: String = "") = update(id, ContentValues().apply { put("mesh", s.ordinal); put("error", error) })
    fun setBit(id: Long, s: Sent, error: String = "") = update(id, ContentValues().apply { put("bit", s.ordinal); if (error.isNotEmpty()) put("error", error) })
    fun setNear(id: Long, s: Sent, error: String = "") = update(id, ContentValues().apply { put("near", s.ordinal); if (error.isNotEmpty()) put("error", error) })
    fun setPacket(id: Long, s: Sent, error: String = "") = update(id, ContentValues().apply { put("packet", s.ordinal); put("error", error) })
    /** Another way for a message of this phone. What has gone out already stays as it is; what waits or failed goes on by the chosen ways only. In one step, as it may be going out right now. */
    fun setRoute(id: Long, route: String, hub: Boolean, mesh: Boolean, near: Boolean, bit: Boolean, packet: Boolean) {
        fun way(column: String, on: Boolean) = "$column = CASE WHEN $column IN (${Sent.SENT.ordinal}, ${Sent.CONFIRMED.ordinal}, ${Sent.ONCE.ordinal}) THEN $column ELSE ${(if (on) Sent.WAITING else Sent.NO).ordinal} END"
        db.execSQL(
            "UPDATE messages SET route = ?, error = '', ${way("hub", hub)}, ${way("mesh", mesh)}, ${way("near", near)}, ${way("bit", bit)}, ${way("packet", packet)}, near_id = CASE WHEN near IN (${Sent.SENT.ordinal}, ${Sent.CONFIRMED.ordinal}) THEN near_id END WHERE id = ?",
            arrayOf<Any>(route, id)
        )
        changed()
    }
    fun setParcel(id: Long, parcel: String?) = update(id, ContentValues().apply { put("near_id", parcel) })
    /** Another phone carries these parcels now. */
    fun nearTaken(parcels: List<String>) {
        var n = 0
        for (some in parcels.chunked(500)) n += db.compileStatement("UPDATE messages SET near = ${Sent.SENT.ordinal} WHERE near = ${Sent.WAITING.ordinal} AND near_id IN (${some.joinToString { "'${it.also { id -> require(PARCEL.matches(id)) }}'" }})").executeUpdateDelete()
        if (n > 0) changed()
    }
    /** The family's key changed: what is still of use is packed again. */
    fun forgetParcels() { db.execSQL("UPDATE messages SET near_id = NULL WHERE near != ${Sent.CONFIRMED.ordinal}"); changed() }
    /** Nearby phones were turned off. */
    fun forgetNear() {
        db.execSQL("UPDATE messages SET near = CASE WHEN hub = ${Sent.NO.ordinal} AND mesh = ${Sent.NO.ordinal} AND bit = ${Sent.NO.ordinal} THEN ${Sent.FAILED.ordinal} ELSE ${Sent.NO.ordinal} END WHERE near = ${Sent.WAITING.ordinal}")
        changed()
    }
    /** Bitchat was turned off. */
    fun forgetBit() {
        db.execSQL("UPDATE messages SET bit = CASE WHEN hub = ${Sent.NO.ordinal} AND mesh = ${Sent.NO.ordinal} AND near = ${Sent.NO.ordinal} THEN ${Sent.FAILED.ordinal} ELSE ${Sent.NO.ordinal} END WHERE bit = ${Sent.WAITING.ordinal}")
        changed()
    }
    /** The handheld radio was removed. */
    fun forgetPacket() {
        db.execSQL("UPDATE messages SET packet = ${Sent.FAILED.ordinal}, error = 'The handheld radio was removed.' WHERE mine = 1 AND packet IN (${Sent.WAITING.ordinal}, ${Sent.SENT.ordinal})")
        changed()
    }
    fun setFile(id: Long, name: String, mime: String, size: Long, hubId: String?, have: Long) =
        update(id, ContentValues().apply { put("file_name", name); put("file_mime", mime); put("file_size", size); put("file_hub", hubId); put("have", have) })

    fun delete(m: ChatMessage) {
        db.delete("messages", "id = ?", arrayOf("${m.id}"))
        db.delete("bit_got", "id = ?", arrayOf("${m.id}"))
        m.file?.let { if (byTag(it.tag).isEmpty()) { file(it.tag).delete(); smallFile(it.tag).delete() } }
        changed()
    }

    /** The Hub is gone: nothing waits for it any more. */
    fun forgetHub() {
        db.execSQL("UPDATE messages SET mesh = ${Sent.FAILED.ordinal} WHERE hub = ${Sent.WAITING.ordinal} AND mesh = ${Sent.NO.ordinal} AND near = ${Sent.NO.ordinal} AND bit = ${Sent.NO.ordinal} AND packet = ${Sent.NO.ordinal} AND mine = 1")
        db.execSQL("UPDATE messages SET hub = ${Sent.NO.ordinal} WHERE hub = ${Sent.WAITING.ordinal}")
        // Another Hub counts for itself.
        db.execSQL("UPDATE messages SET hub_rev = 0")
        changed()
    }

    // ---- files ----

    fun file(tag: String) = File(filesDir, safe(tag))
    /** The small copy made for the radio. */
    fun smallFile(tag: String) = File(filesDir, safe(tag) + ".small")
    private fun safe(tag: String) = tag.also { require(TAG.matches(it)) { "Not the tag of a file" } }

    // ---- chats ----

    fun ensureChat(chat: String, title: String) {
        db.insertWithOnConflict("chats", null, ContentValues().apply { put("chat", chat); put("title", title) }, SQLiteDatabase.CONFLICT_IGNORE)
    }
    fun compress(chat: String) = db.rawQuery("SELECT compress FROM chats WHERE chat = ?", arrayOf(chat)).use { !it.moveToFirst() || it.getInt(0) == 1 }
    fun setCompress(chat: String, title: String, on: Boolean) {
        ensureChat(chat, title)
        db.update("chats", ContentValues().apply { put("compress", if (on) 1 else 0) }, "chat = ?", arrayOf(chat))
        changed()
    }
    fun markRead(chat: String) {
        val n = db.compileStatement("UPDATE chats SET read_id = (SELECT MAX(id) FROM messages WHERE chat = chats.chat) WHERE chat = ? AND read_id < (SELECT MAX(id) FROM messages WHERE chat = chats.chat)")
            .apply { bindString(1, chat) }.executeUpdateDelete()
        if (n > 0) changed()
    }
    fun markAllRead() {
        db.execSQL("UPDATE chats SET read_id = COALESCE((SELECT MAX(id) FROM messages WHERE chat = chats.chat), 0)")
        changed()
    }

    // ---- what was read, the same on all devices of a person ----

    /** Which one a message is on the Hub: they count up. */
    fun setHubRev(chat: String, uid: String, mine: Boolean, rev: Long) {
        db.execSQL("UPDATE messages SET hub_rev = ? WHERE chat = ? AND uid = ? AND mine = ?", arrayOf<Any>(rev, chat, uid, if (mine) 1 else 0))
    }
    /** Another device of this person read [chat] up to [rev]. Whether that was news. */
    fun readOnHub(chat: String, rev: Long): Boolean {
        val n = db.compileStatement("UPDATE messages SET seen = 1 WHERE chat = ? AND mine = 0 AND seen = 0 AND hub_rev BETWEEN 1 AND ? AND id > (SELECT read_id FROM chats WHERE chat = messages.chat)")
            .apply { bindString(1, chat); bindLong(2, rev) }.executeUpdateDelete()
        if (n > 0) changed()
        return n > 0
    }
    fun isUnread(id: Long) = db.rawQuery("SELECT 1 FROM messages m JOIN chats c ON c.chat = m.chat WHERE m.id = ? AND m.mine = 0 AND m.seen = 0 AND m.id > c.read_id", arrayOf("$id")).use { it.moveToFirst() }
    /** How far each conversation of the Hub was read here: everything up to there, so not past one that is unread. */
    fun readUpTo(): Map<String, Long> = db.rawQuery(
        "SELECT m.chat, MAX(m.hub_rev) FROM messages m WHERE m.hub_rev > 0 AND (m.chat = 'family' OR m.chat LIKE 'p:%') AND m.hub_rev < COALESCE(" +
            "(SELECT MIN(u.hub_rev) FROM messages u JOIN chats c ON c.chat = u.chat WHERE u.chat = m.chat AND u.mine = 0 AND u.seen = 0 AND u.id > c.read_id AND u.hub_rev > 0), ${Long.MAX_VALUE}) GROUP BY m.chat", null
    ).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) } }

    fun chats(): List<ChatInfo> {
        val last = query("id IN (SELECT (SELECT id FROM messages m WHERE m.chat = c.chat AND $SAID ORDER BY time DESC, id DESC LIMIT 1) FROM chats c)").associateBy { it.chat }
        return db.rawQuery("SELECT chat, title, compress, (SELECT COUNT(*) FROM messages m WHERE m.chat = c.chat AND m.mine = 0 AND m.seen = 0 AND m.id > c.read_id AND $SAID) FROM chats c", null).use { c ->
            buildList { while (c.moveToNext()) add(ChatInfo(c.getString(0), c.getString(1), last[c.getString(0)], c.getInt(3), c.getInt(2) == 1)) }
        }
    }

    /** A conversation with all that is in it. */
    fun deleteChat(chat: String) {
        query("chat = ?", chat).forEach(::delete)
        db.delete("chats", "chat = ?", arrayOf(chat))
        changed()
    }

    /** The messages of [from] are those of [to]: the family's list says whose radio it is. */
    fun merge(from: String, to: String, title: String) {
        if (db.rawQuery("SELECT 1 FROM chats WHERE chat = ?", arrayOf(from)).use { !it.moveToFirst() }) return
        ensureChat(to, title)
        // How far each was read is a number of its own: joined, that goes by message.
        for (chat in listOf(from, to)) db.execSQL("UPDATE messages SET seen = 1 WHERE chat = ? AND mine = 0 AND id <= (SELECT read_id FROM chats WHERE chat = messages.chat)", arrayOf(chat))
        db.execSQL("UPDATE chats SET read_id = 0 WHERE chat = ?", arrayOf(to))
        db.execSQL("UPDATE OR IGNORE messages SET chat = ?, name = CASE mine WHEN 0 THEN ? ELSE name END WHERE chat = ?", arrayOf(to, title, from))
        db.delete("messages", "chat = ?", arrayOf(from))
        db.delete("chats", "chat = ?", arrayOf(from))
        changed()
    }

    // ---- moving to another phone ----

    /** Every message, without the channel key and what is still to be sent. */
    fun export(): JSONObject = JSONObject()
        .put("chats", JSONArray(chats().map { JSONObject().put("chat", it.chat).put("title", it.title).put("compress", it.compress) }))
        .put("radio_presets", RadioPresets.write(radioPresets()))
        .put("folded", JSONArray(folded()))
        .put("messages", JSONArray(query("1").map { m ->
            JSONObject().put("chat", m.chat).put("uid", m.uid).put("mine", m.mine).put("from", m.from).put("time", m.time).put("text", m.text).put("via_mesh", m.viaMesh)
                .put("hub", done(m.hub).name).put("mesh", done(m.mesh).name).put("near", done(m.near).name).put("via_near", m.viaNear).put("bit", done(m.bit).name).put("via_bit", m.viaBit)
                .put("packet", done(m.packet).name).put("via_packet", m.viaPacket)
                .apply { m.file?.let { put("file", JSONObject().put("name", it.name).put("mime", it.mime).put("size", it.size).put("tag", it.tag).put("have", it.have)) } }
        }))
    private fun done(s: Sent) = if (s == Sent.WAITING) Sent.FAILED else s

    /** Radio settings that the user saved, by name. */
    fun radioPresets(): List<RadioPreset> = runCatching { RadioPresets.read(JSONArray(get("radio_presets") ?: "[]")) }.getOrDefault(emptyList())
    fun saveRadioPreset(p: RadioPreset) { set("radio_presets", RadioPresets.write((radioPresets().filter { it.name != p.name } + p).sortedBy { it.name.lowercase() }).toString()) }
    fun deleteRadioPreset(name: String) { set("radio_presets", RadioPresets.write(radioPresets().filter { it.name != name }).toString()) }

    fun filesForTransfer(): List<File> = filesDir.listFiles().orEmpty().filter { TAG.matches(it.name) }
    fun fileForImport(name: String): File = file(name)

    /** Adds what is not here yet. All of it counts as read. Gives how many were new. */
    fun import(o: JSONObject): Int {
        o.optJSONArray("radio_presets")?.let { a -> runCatching { RadioPresets.read(a) }.getOrNull()?.filter { p -> radioPresets().none { it.name == p.name } }?.forEach(::saveRadioPreset) }
        o.optJSONArray("folded")?.let { a -> for (i in 0 until a.length()) setFolded(a.getString(i), true) }
        val waiting = chats().filter { it.unread > 0 }.mapTo(HashSet()) { it.chat }
        var new = 0
        fun list(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }
        val titles = list(o.optJSONArray("chats")).associate { c ->
            if (!c.optBoolean("compress", true)) setCompress(c.getString("chat"), c.getString("title"), false)
            c.getString("chat") to c.getString("title")
        }
        db.beginTransaction()
        try {
            for (m in list(o.optJSONArray("messages"))) {
                val f = m.optJSONObject("file")?.takeIf { TAG.matches(it.getString("tag")) }?.let {
                    MessageFile(it.getString("name"), it.getString("mime"), it.getLong("size"), it.getString("tag"), null, file(it.getString("tag")).length())
                }
                add(
                    ChatMessage(
                        0, m.getString("chat"), m.getString("uid"), m.getBoolean("mine"), m.getString("from"), m.getLong("time"), m.getString("text"), f,
                        Sent.valueOf(m.getString("hub")), Sent.valueOf(m.getString("mesh")), "", m.getBoolean("via_mesh"), "",
                        Sent.valueOf(m.optString("near", "NO")), m.optBoolean("via_near"),
                        bit = Sent.valueOf(m.optString("bit", "NO")), viaBit = m.optBoolean("via_bit"),
                        packet = Sent.valueOf(m.optString("packet", "NO")), viaPacket = m.optBoolean("via_packet")
                    ), titles[m.getString("chat")] ?: m.getString("from")
                )?.let { new++ }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        // A conversation with something unread stays so.
        titles.keys.filter { it !in waiting }.forEach(::markRead)
        return new
    }

    fun close() = helper.close()

    companion object {
        val TAG = Regex("[0-9a-f]{8}")
        private val PARCEL = Regex("[0-9a-f]{32}")
        /** Not a reaction (`RichMessages`): those are neither unread nor the last word of a conversation. */
        private const val SAID = "(m.file_tag IS NOT NULL OR m.text NOT GLOB 'r:[0-9a-f][0-9a-f][0-9a-f][0-9a-f]:[0-9a-f][0-9a-f]')"
        private const val NEAR = "near INTEGER NOT NULL DEFAULT 0, via_near INTEGER NOT NULL DEFAULT 0, near_id TEXT"
        private const val PACKET = "packet INTEGER NOT NULL DEFAULT 0, via_packet INTEGER NOT NULL DEFAULT 0"
        private const val BIT = "bit INTEGER NOT NULL DEFAULT 0, via_bit INTEGER NOT NULL DEFAULT 0, bit_id TEXT"
        private const val BIT_GOT = "CREATE TABLE bit_got(id INTEGER NOT NULL, fp TEXT NOT NULL, part INTEGER NOT NULL, PRIMARY KEY(id, fp, part))"
        private const val PUBLIC = com.example.data.repository.Chats.PUBLIC
        /** [seen]: read on another device. What was read here is in `chats.read_id`. */
        private const val READS = "hub_rev INTEGER NOT NULL DEFAULT 0, seen INTEGER NOT NULL DEFAULT 0"
    }
}
