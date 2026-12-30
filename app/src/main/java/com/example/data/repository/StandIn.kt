package com.example.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.data.local.FieldsteadDatabase
import com.example.data.model.CachedSnapshotEntity
import com.example.data.model.MutationOp
import com.example.data.model.PendingMutationEntity
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyRecordEntity
import com.example.nearby.StandInMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/** How versions of a record are compared and joined. */
internal object Versions {
    private val NOT = setOf("id", "created_at", "updated_at", "createdAt", "updatedAt", com.example.data.model.PHONE_FILE_ID)
    const val GONE = "-"

    fun text(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is Boolean -> if (v) "1" else ""
        // The Hub answers with false where a phone may have left a field out; 0 is a figure and stays one.
        is Number -> v.toDouble().let { if (it % 1.0 == 0.0 && Math.abs(it) < 1e15) it.toLong().toString() else it.toString() }
        else -> v.toString().trim()
    }
    fun keys(vararg o: JSONObject): Set<String> = o.flatMapTo(LinkedHashSet()) { it.keys().asSequence().toList() }.apply { removeAll(NOT) }
    fun sha(s: String) = sha(s.toByteArray())
    fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    fun hash(o: JSONObject?): String = if (o == null) GONE else
        sha(keys(o).sorted().mapNotNull { k -> text(o.opt(k)).takeIf { it.isNotEmpty() }?.let { "$k=${it.length}:$it" } }.joinToString("\n")).take(24)

    /** Whether the Hub's [hub] says what [mine] does. Fields the Hub does not have do not count, nor what it filled in itself. */
    fun same(mine: JSONObject, hub: JSONObject) = keys(mine).all { k ->
        val h = hub.opt(k)
        !hub.has(k) || text(mine.opt(k)).let { it == text(h) || h is Boolean && !h && (it == "0" || it == "false") }
    }

    /** What to change in [from] to get [to]. */
    fun diff(from: JSONObject, to: JSONObject) = JSONObject().apply { keys(from, to).forEach { k -> if (text(from.opt(k)) != text(to.opt(k))) put(k, to.opt(k) ?: JSONObject.NULL) } }

    /** Both sides' changes since [old]. Second: the fields that both changed, each in its own way; there [mineWins] decides. */
    fun merge(old: JSONObject, mine: JSONObject, theirs: JSONObject, mineWins: Boolean): Pair<JSONObject, List<String>> {
        val out = JSONObject()
        val both = mutableListOf<String>()
        for (k in keys(mine, theirs)) {
            val a = text(old.opt(k)); val m = text(mine.opt(k)); val t = text(theirs.opt(k))
            val useMine = when { m == t -> mine.has(k); t == a -> true; m == a -> false; else -> { both += k; mineWins } }
            out.put(k, (if (useMine) mine.opt(k) else theirs.opt(k)) ?: JSONObject.NULL)
        }
        return out to both
    }

    /** The id by which phones speak of something that the Hub has not numbered yet. */
    fun gid(uid: String): Long = -1L - sha(uid).take(13).toLong(16)
}

/**
 * One phone standing in for a Hub that is away. The phones hand each other the changes that the Hub does not have yet, by way of the one that stands in, so that all
 * show the same plan. Each phone goes on keeping its own list of what to send, so whichever reaches the Hub first brings everything, and nothing depends on one phone.
 *
 * Every change keeps one id on all phones (its batch), so the Hub creates a record once, and a phone can ask the Hub whether a change arrived already. A record without
 * a number of the Hub goes by one made from that id. [Known.seen] has the versions of a record that phones agreed on: like the commits of Git, they tell who changed what since.
 *
 * The phone that asks ([exchange]) does the thinking; the one that stands in ([answer]) says what it has and takes what it is given, unless that changed meanwhile.
 */
internal class StandIn(private val context: Context, private val db: FieldsteadDatabase, private val repo: FieldsteadRepository, private val myName: suspend () -> String) {
    private val records get() = db.readyRecordDao()
    private val queue get() = db.pendingMutationDao()
    private val snapshots get() = db.cachedSnapshotDao()

    // ---------------- What is remembered ----------------

    /** A version that this phone and another agreed on. [j]: null when it was deleted. */
    private class Seen(val u: String, val j: JSONObject?)

    private class Known(o: JSONObject) {
        /** The Hub's clock when it gave the plan that is here. */
        var at = o.optLong("at")
        val seen = LinkedHashMap<String, MutableList<Seen>>()
        /** New records that were shared and then deleted before the Hub had them, with the versions they had. */
        val dropped = LinkedHashMap<String, JSONObject>()
        /** Shared changes that the Hub has: where each went. */
        val sent = LinkedHashMap<String, Pair<String, Long>>()
        val settings = LinkedHashMap<String, Pair<String, Any>>()
        /** The fields the Hub has, by collection. Others stay on the phone they are on, as they do with the Hub. */
        var fields = o.optJSONObject("fields") ?: JSONObject()
        fun has(collection: String, field: String): Boolean = field in HUB_ONLY || fields.optJSONArray(collection)?.let { a -> (0 until a.length()).any { a.getString(it) == field } } != false
        init {
            o.optJSONObject("seen")?.let { s -> s.keys().forEach { k -> val a = s.getJSONArray(k); seen[k] = (0 until a.length()).mapTo(mutableListOf()) { i -> a.getJSONObject(i).let { Seen(it.getString("u"), it.optJSONObject("j")) } } } }
            o.optJSONObject("dropped")?.let { d -> d.keys().forEach { dropped[it] = d.getJSONObject(it) } }
            addSent(o.optJSONObject("sent"))
            o.optJSONObject("settings")?.let { s -> s.keys().forEach { k -> s.getJSONObject(k).let { settings[k] = it.getString("u") to it.get("v") } } }
        }
        fun addSent(o: JSONObject?) { o?.keys()?.forEach { u -> o.optJSONArray(u)?.let { sent[u] = it.getString(0) to it.getLong(1) } } }
        fun sentJson() = JSONObject().apply { sent.forEach { (u, p) -> put(u, JSONArray().put(p.first).put(p.second)) } }
        fun json(): JSONObject {
            while (sent.size > 600) sent.remove(sent.keys.first())
            return JSONObject().put("at", at).put("fields", fields).put("sent", sentJson()).put("dropped", JSONObject(dropped as Map<*, *>))
                .put("seen", JSONObject().apply { seen.forEach { (k, l) -> put(k, JSONArray(l.map { JSONObject().put("u", it.u).put("j", it.j ?: JSONObject.NULL) })) } })
                .put("settings", JSONObject().apply { settings.forEach { (k, p) -> put(k, JSONObject().put("u", p.first).put("v", p.second)) } })
        }
    }

    private var known: Known? = null
    private val lock = Mutex()
    private suspend fun known(): Known = (known ?: Known(json(snapshots.getSnapshot(SNAPSHOT)?.payloadJson)).also { known = it }).also { absorb(it) }
    private suspend fun save() = snapshots.upsert(CachedSnapshotEntity(SNAPSHOT, known().json().toString()))
    private suspend inline fun <T> change(block: (Known) -> T): T = lock.withLock { block(known()).also { save() } }

    /** Another Hub, or none: nothing of this holds any more. */
    suspend fun forget() = lock.withLock { known = null; for (k in listOf(SNAPSHOT, KEY)) if (snapshots.getSnapshot(k) != null) snapshots.upsert(CachedSnapshotEntity(k, "")) }

    /** By which phones of the same Hub know each other. Never shown, logged or exported. */
    suspend fun key(): String? = snapshots.getSnapshot(KEY)?.payloadJson?.takeIf { it.length == 64 }
    suspend fun setKey(key: String) { if (Regex("[0-9a-f]{64}").matches(key) && key != key()) snapshots.upsert(CachedSnapshotEntity(KEY, key)) }

    private fun json(s: String?): JSONObject = runCatching { JSONObject(s ?: "{}") }.getOrDefault(JSONObject())

    // ---------------- The way records are told to others ----------------

    /** What local numbers mean to others, read once for a round. */
    private inner class Names(val k: Known, creates: List<PendingMutationEntity>, val phoneFields: Map<Pair<String, Long>, JSONObject>, val conflicts: Set<Pair<String, Long>>) {
        val uid = creates.associate { (it.collection to it.recordId) to it.batchId }
        private val byGid = creates.associate { (it.collection to Versions.gid(it.batchId)) to it.recordId }
        private val numbered = k.sent.entries.associate { (u, p) -> (p.first to Versions.gid(u)) to p.second }

        fun key(collection: String, id: Long): String? = if (id > 0) "$collection:$id" else uid[collection to id]?.let { "$collection:+$it" }

        /** What the Hub has numbered since goes by that number. */
        fun settle(collection: String, j: JSONObject?): JSONObject? = j?.let { JSONObject(it.toString()) }?.also { o ->
            RecordLinks.map(collection, o) { p, id -> if (id < 0) numbered[p to id] ?: id else id }
            o.optLong("photo_id").takeIf { it < 0 }?.let { id -> k.sent["photo$id"]?.let { o.put("photo_id", it.second) } }
        }

        /** Null when it points at something that others cannot know. */
        fun wire(collection: String, id: Long, payload: String, new: Boolean): JSONObject? {
            val o = json(payload)
            listOf("id", "created_at", "updated_at", com.example.data.model.PHONE_FILE_ID).forEach { o.remove(it) }
            if (!new) phoneFields[collection to id]?.keys()?.forEach { o.remove(it) }
            o.keys().asSequence().toList().forEach { if (!k.has(collection, it)) o.remove(it) }
            var ok = true
            RecordLinks.map(collection, o) { p, i -> if (i > 0) i else uid[p to i]?.let(Versions::gid) ?: run { ok = false; i } }
            if (!ok) return null
            o.optLong("photo_id").takeIf { it < 0 }?.let { p -> o.put("photo_id", photoName(p) ?: JSONObject.NULL) }
            return settle(collection, o)
        }

        /** The other way; null when it points at something that is not here. */
        suspend fun local(collection: String, wire: JSONObject): JSONObject? {
            val o = settle(collection, wire)!!
            val links = RecordLinks.of(collection, o).associateWith { (p, i) -> if (i < 0) byGid[p to i] else i.takeIf { records.getByKey(p, i)?.isDeleted == false } }
            if (links.values.any { it == null }) return null
            RecordLinks.map(collection, o) { p, i -> links[p to i] }
            return o
        }
    }
    private suspend fun names(k: Known) = Names(k, queue.getAllOrdered().filter { it.op == MutationOp.CREATE }, repo.phoneFields(PhoneTransfer.FIELDS), db.syncConflictDao().getAll().map { it.collection to it.recordId }.toSet())

    private val photoNames = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    /** A picture that the Hub does not have goes by its content. */
    private fun photoName(id: Long): Long? = photoNames[id] ?: repo.photos.file(id)?.let { f -> -1L - Versions.sha(f.readBytes()).take(13).toLong(16) }?.also { photoNames[id] = it }
    suspend fun photoSent(jpeg: ByteArray, id: Long) = change { it.sent["photo${-1L - Versions.sha(jpeg).take(13).toLong(16)}"] = "photos" to id }

    /** Something that the Hub does not have. [seen]: the versions phones agreed on, oldest first, with the Hub's own first of all. */
    private class Change(val key: String, val collection: String, val id: Long, val op: String, val u: String, val at: Long, val j: JSONObject?, val seen: List<Pair<String, JSONObject?>>) {
        val h = Versions.hash(j)
        val new get() = ":+" in key
        fun json(shift: Long = 0) = JSONObject().put("k", key).put("c", collection).put("u", u).put("at", at + shift).put("j", j ?: JSONObject.NULL).put("h", h).put("seen", JSONArray(seen.map { it.first }))
    }

    private suspend fun one(m: PendingMutationEntity, n: Names): Change? {
        if (m.collection to m.recordId in n.conflicts) return null
        val rec = records.getByKey(m.collection, m.recordId) ?: return null
        val key = n.key(m.collection, m.recordId) ?: return null
        val new = m.op == MutationOp.CREATE
        val base = if (new) null else n.wire(rec.collection, rec.recordId, rec.basePayloadJson.ifBlank { return null }, false) ?: return null
        val j = if (m.op == MutationOp.DELETE) null else n.wire(rec.collection, rec.recordId, rec.payloadJson, new) ?: return null
        val h = Versions.hash(j)
        if (base != null && h == Versions.hash(base)) return null
        val agreed = n.k.seen[key].orEmpty().map { it.u to n.settle(m.collection, it.j) }
        val u = agreed.lastOrNull { Versions.hash(it.second) == h }?.first ?: m.batchId.takeIf { b -> agreed.none { it.first == b } } ?: UUID.randomUUID().toString()
        return Change(key, m.collection, m.recordId, m.op, u, rec.updatedAtMillis, j, listOfNotNull(base?.let { Versions.hash(it) to it }) + agreed.map { Versions.hash(it.second) to it.second })
    }
    private suspend fun changes(n: Names): Map<String, Change> = queue.getAllOrdered().mapNotNull { one(it, n) }.associateBy { it.key }

    // ---------------- Changing what is here ----------------

    private fun agree(k: Known, key: String, u: String, j: JSONObject?) {
        val l = k.seen.getOrPut(key) { mutableListOf() }
        val h = Versions.hash(j)
        l.removeAll { Versions.hash(it.j) == h }
        l += Seen(u, j)
        while (l.size > 8) l.removeAt(1)
    }

    /** Puts a version here. False when what is here is not what the other side thinks ([expect]; null: nothing to send), or the change cannot be understood yet. */
    private suspend fun apply(k: Known, key: String, collection: String, u: String, at: Long, j: JSONObject?, expect: String?): Boolean = db.withTransaction {
        val n = names(k)
        val uid = key.substringAfter(":+", "").ifEmpty { null }
        val id = if (uid != null) n.uid.entries.firstOrNull { it.value == uid && it.key.first == collection }?.key?.second else key.substringAfter(':').toLongOrNull()
        val m = id?.let { queue.getForRecord(collection, it).lastOrNull() }
        if ((m?.let { one(it, n) })?.h != expect) return@withTransaction false
        if (id != null && collection to id in n.conflicts || collection !in ReadyCollections.ALL_SYNCED) return@withTransaction false
        if (j == null) {
            if (id == null || id < 0 || records.getByKey(collection, id) == null) return@withTransaction false
            if (records.getByKey(collection, id)?.isDeleted == false) repo.deleteRecordOfflineFirst(collection, id, source = SOURCE, sync = false)
            queue.getForRecord(collection, id).lastOrNull()?.let { queue.update(it.copy(batchId = u, createdAtMillis = at)) }
        } else {
            j.optLong("photo_id").takeIf { it < 0 }?.let { p -> if (n.settle(collection, j)!!.optLong("photo_id") == p && repo.photos.file(localPhoto(p)) == null) return@withTransaction false }
            val to = n.local(collection, j) ?: return@withTransaction false
            to.optLong("photo_id").takeIf { it < 0 }?.let { to.put("photo_id", localPhoto(it)) }
            val rec = id?.let { records.getByKey(collection, it) }
            if (uid != null && rec == null) {
                val made = repo.createRecordOfflineFirst(collection, to, source = SOURCE, phoneOnly = JSONObject())
                queue.getForRecord(collection, made).lastOrNull()?.let { queue.update(it.copy(batchId = uid)) }
                records.getByKey(collection, made)?.let { records.upsert(it.copy(updatedAtMillis = at)) }
            } else {
                if (rec == null) return@withTransaction false
                if (rec.isDeleted) { queue.deleteForRecord(collection, rec.recordId); records.upsert(rec.copy(isDeleted = false)) }
                val now = n.wire(collection, rec.recordId, rec.payloadJson, uid != null) ?: return@withTransaction false
                val changed = Versions.diff(now, n.settle(collection, j)!!)
                val patch = JSONObject().apply { changed.keys().forEach { put(it, to.opt(it) ?: JSONObject.NULL) } }
                if (patch.length() > 0 || rec.isDeleted) repo.patchRecordOfflineFirst(collection, rec.recordId, patch, source = SOURCE, sync = false)
                queue.getForRecord(collection, rec.recordId).lastOrNull()?.let { m2 ->
                    // All of it, as what is waiting may have come from several phones.
                    if (m2.op == MutationOp.UPDATE) records.getByKey(collection, rec.recordId)?.let { queue.update(m2.copy(batchId = u, payloadJson = Versions.diff(json(it.basePayloadJson), json(it.payloadJson)).toString())) }
                }
                records.getByKey(collection, rec.recordId)?.let { records.upsert(it.copy(updatedAtMillis = at)) }
            }
        }
        agree(k, key, u, j)
        true
    }
    /** The number on this phone of a picture that goes by its content. */
    private fun localPhoto(name: Long): Long = photoNames.entries.firstOrNull { it.value == name }?.key ?: name

    /** A new record was deleted by someone before the Hub had it. */
    private suspend fun drop(k: Known, uid: String, versions: JSONObject): Boolean = db.withTransaction {
        val m = queue.getAllOrdered().firstOrNull { it.batchId == uid && it.op == MutationOp.CREATE }
        if (m != null) {
            val c = one(m, names(k)) ?: return@withTransaction false
            // Someone changed it since: that counts for more.
            if (!versions.has(c.h)) return@withTransaction false
            repo.deleteRecordOfflineFirst(m.collection, m.recordId, source = SOURCE, sync = false)
        }
        k.dropped[uid] = versions
        true
    }

    /** New records deleted here, not worked through yet: the user does not wait for an exchange to end. */
    private val deleted = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Before a record that the Hub does not have is deleted here: phones that have it too are to be told. */
    suspend fun deleting(collection: String, id: Long) {
        if (id >= 0 || key() == null) return
        queue.getForRecord(collection, id).firstOrNull { it.op == MutationOp.CREATE }?.let { deleted[it.batchId] = collection }
    }
    /** After it. */
    suspend fun noteDeleted() { if (deleted.isNotEmpty()) change { } }
    private suspend fun absorb(k: Known) {
        if (deleted.isEmpty()) return
        val n = names(k)
        for ((uid, collection) in deleted.toMap()) {
            deleted.remove(uid)
            val versions = JSONObject().put("at", System.currentTimeMillis()).put("c", collection)
            (k.seen.remove("$collection:+$uid") ?: continue).forEach { versions.put(Versions.hash(n.settle(collection, it.j)), 1) }
            k.dropped[uid] = versions
        }
    }

    // ---------------- The Hub's own plan, from phone to phone ----------------

    private suspend fun copy(k: Known): JSONObject {
        val n = names(k)
        val rows = JSONObject()
        ReadyCollections.ALL_SYNCED.forEach { c ->
            rows.put(c, JSONArray().apply {
                records.getAllForCollection(c).filter { it.recordId > 0 && it.basePayloadJson.isNotBlank() }.forEach { r ->
                    put(json(r.basePayloadJson).apply { put("id", r.recordId); n.phoneFields[c to r.recordId]?.keys()?.forEach { remove(it) }; keys().asSequence().toList().forEach { if (!k.has(c, it)) remove(it) } })
                }
            })
        }
        val settings = json(snapshots.getSnapshot("settings")?.payloadJson).apply { repo.pendingPlanSettings().keys().forEach { remove(it) } }
        return JSONObject().put("at", k.at).put("fields", k.fields).put("rows", rows).put("settings", settings)
    }

    /** Takes over a newer plan of the Hub than the one here. What this phone changed stays its own, on top of it. */
    private suspend fun takeCopy(k: Known, o: JSONObject) {
        val at = o.getLong("at")
        if (at <= k.at) return
        val rows = o.getJSONObject("rows")
        o.optJSONObject("fields")?.takeIf { it.length() > 0 }?.let { k.fields = it }
        db.withTransaction {
            val now = System.currentTimeMillis()
            // The new records of this phone that another one brought to the Hub.
            for (m in queue.getAllOrdered().filter { it.op == MutationOp.CREATE }) {
                val (c, id) = k.sent[m.batchId] ?: continue
                val row = rows.optJSONArray(c)?.let { a -> (0 until a.length()).map(a::getJSONObject).firstOrNull { it.optLong("id") == id } }
                val rec = records.getByKey(c, m.recordId)
                if (rec == null || row == null) { if (row == null) { records.deleteByKey(c, m.recordId); queue.deleteById(m.id) }; continue }
                val change = one(m, names(k))
                val mine = change?.j?.let { names(k).local(c, it) } ?: json(rec.payloadJson)
                records.deleteByKey(c, m.recordId)
                repo.renumber(c, m.recordId, id)
                queue.deleteById(m.id)
                val first = k.seen.remove("$c:+${m.batchId}")
                val full = FieldsteadRepository.withLocalOnlyFields(row, json(rec.payloadJson))
                val delivered = change == null || first?.any { it.u in k.sent && Versions.hash(names(k).settle(c, it.j)) == change.h } == true
                if (delivered || Versions.same(mine, row)) { records.upsert(ReadyRecordEntity(c, id, full.toString(), now, basePayloadJson = full.toString())); continue }
                first?.let { k.seen["$c:$id"] = it }
                // The version the Hub was given, if it is known; else what was agreed on first.
                val n = names(k)
                val old = first?.lastOrNull { it.u in k.sent }?.j?.let { n.local(c, it) } ?: first?.firstOrNull()?.j?.let { n.local(c, it) } ?: row
                val (joined, _) = Versions.merge(old, mine, row, mineWins = true)
                records.upsert(ReadyRecordEntity(c, id, FieldsteadRepository.withLocalOnlyFields(joined, full).put("id", id).toString(), rec.updatedAtMillis, isDirty = true, basePayloadJson = full.toString()))
                queue.insert(PendingMutationEntity(collection = c, recordId = id, op = MutationOp.UPDATE, payloadJson = Versions.diff(row, joined).toString(), batchId = change.u.takeIf { it != m.batchId } ?: UUID.randomUUID().toString()))
            }
            val n = names(k)
            val waiting = queue.getAllOrdered().associateBy { it.collection to it.recordId }
            for (c in ReadyCollections.ALL_SYNCED) {
                val theirs = rows.optJSONArray(c)?.let { a -> (0 until a.length()).map(a::getJSONObject).associateBy { it.getLong("id") } } ?: continue
                val mine = records.getAllForCollection(c).associateBy { it.recordId }
                mine.values.filter { it.recordId > 0 && it.recordId !in theirs && c to it.recordId !in waiting && c to it.recordId !in n.conflicts && !it.isDirty }.forEach { records.deleteByKey(c, it.recordId) }
                // Deleted here, and that reached the Hub by way of another phone; also what went with it.
                mine.values.filter { it.recordId > 0 && it.recordId !in theirs && c to it.recordId !in n.conflicts && it.isDirty }.forEach { r ->
                    val m = waiting[c to r.recordId]
                    if (if (m == null) r.isDeleted else one(m, n)?.u?.let { it in k.sent } == true) { records.deleteByKey(c, r.recordId); queue.deleteForRecord(c, r.recordId) }
                }
                val put = theirs.mapNotNull { (id, row) ->
                    if (id <= 0) return@mapNotNull null
                    val rec = mine[id]
                    val full = FieldsteadRepository.withLocalOnlyFields(row, rec?.let { json(it.payloadJson) })
                    val clean = ReadyRecordEntity(c, id, full.toString(), now, basePayloadJson = full.toString())
                    if (rec == null) return@mapNotNull clean
                    if (c to id in n.conflicts) return@mapNotNull null
                    val base = json(rec.basePayloadJson)
                    if (base.optString("updated_at") > row.optString("updated_at")) return@mapNotNull null
                    val m = waiting[c to id] ?: return@mapNotNull clean.takeIf { !rec.isDirty }
                    val change = one(m, n) ?: return@mapNotNull null
                    if (change.u in k.sent) { queue.deleteForRecord(c, id); return@mapNotNull clean }
                    if (m.op == MutationOp.DELETE) return@mapNotNull rec.copy(basePayloadJson = full.toString()).takeIf { Versions.same(base, row) }
                    // Where both changed the same, the Hub asks the user later, as it always does.
                    val old = n.k.seen["$c:$id"]?.lastOrNull { it.u in k.sent }?.j?.let { n.local(c, it) } ?: base
                    val (joined, both) = Versions.merge(old, json(rec.payloadJson), full, mineWins = true)
                    if (both.isNotEmpty()) return@mapNotNull null
                    queue.update(m.copy(payloadJson = Versions.diff(full, joined).toString()))
                    rec.copy(payloadJson = joined.put("id", id).toString(), basePayloadJson = full.toString())
                }
                records.upsertAll(put)
            }
        }
        o.optJSONObject("settings")?.let { s ->
            repo.pendingPlanSettings().let { p ->
                // One of these that another phone brought to the Hub.
                p.keys().asSequence().toList().forEach { key -> if (k.settings[key]?.let { it.first in k.sent && it.second.toString() == p.get(key).toString() } == true && s.has(key)) { p.remove(key); k.settings.remove(key) } }
                repo.setPendingPlanSettings(p)
                p.keys().forEach { s.put(it, p.get(it)) }
            }
            // A setting that waits at the other phone is not in it.
            val old = json(snapshots.getSnapshot("settings")?.payloadJson)
            old.keys().forEach { if (!s.has(it)) s.put(it, old.get(it)) }
            repo.keepHubSettings(s)
        }
        k.at = at
    }

    // ---------------- Settings ----------------

    private suspend fun settings(k: Known, n: Names): JSONObject = JSONObject().apply {
        val p = repo.pendingPlanSettings()
        var known = true
        p.keys().asSequence().toList().forEach { key ->
            val o = JSONObject().put(key, p.get(key))
            RecordLinks.mapSettings(o) { c, i -> if (i > 0) i else n.uid[c to i]?.let(Versions::gid) ?: run { known = false; i } }
            if (known) put(key, JSONObject().put("v", o.get(key)).put("u", k.settings[key]?.takeIf { it.second.toString() == o.get(key).toString() }?.first ?: UUID.randomUUID().toString()))
            known = true
        }
    }
    private suspend fun applySetting(k: Known, key: String, u: String, v: Any) {
        val o = JSONObject().put(key, v)
        var ok = true
        val by = queue.getAllOrdered().filter { it.op == MutationOp.CREATE }.associate { (it.collection to Versions.gid(it.batchId)) to it.recordId }
        val sent = k.sent.entries.associate { (s, p) -> (p.first to Versions.gid(s)) to p.second }
        RecordLinks.mapSettings(o) { c, i -> if (i > 0) i else sent[c to i] ?: by[c to i] ?: run { ok = false; i } }
        if (!ok) return
        repo.savePlanSettings(o, sync = false)
        k.settings[key] = u to v
    }

    // ---------------- The phone that stands in ----------------

    /** Changes with anything that another phone may want. */
    private suspend fun rev(k: Known): String {
        val n = names(k)
        return Versions.sha("${k.at}\n" + changes(n).values.sortedBy { it.key }.joinToString("\n") { it.key + it.h + it.u } + "\n" + repo.pendingPlanSettings() + "\n" + k.dropped.keys.sorted() + k.sent.keys.sorted()).take(24)
    }

    private suspend fun hello(k: Known) = JSONObject().put("v", 1).put("now", System.currentTimeMillis()).put("at", k.at).put("rev", rev(k)).put("name", myName())

    suspend fun answer(ask: StandInMessage): StandInMessage = repo.exclusively {
        lock.withLock {
            val k = known()
            val o = ask.json
            val out = when (o.optString("op")) {
                "hello" -> StandInMessage(hello(k))
                "copy" -> StandInMessage(copy(k))
                "take_copy" -> { takeCopy(k, o); StandInMessage(JSONObject()) }
                // Before anything is compared, both must know what the Hub has numbered.
                "sent" -> { val mine = k.sentJson(); k.addSent(o.optJSONObject("sent")); StandInMessage(JSONObject().put("sent", mine)) }
                "pull" -> {
                    val n = names(k)
                    // From here on these are versions that another phone may have: whatever is changed next is a new one.
                    val all = changes(n).values.toList().onEach { agree(k, it.key, it.u, it.j) }
                    val s = settings(k, n).also { s -> s.keys().forEach { key -> s.getJSONObject(key).let { k.settings[key] = it.getString("u") to it.get("v") } } }
                    StandInMessage(JSONObject().put("changes", JSONArray(all.map { it.json() })).put("dropped", JSONObject(k.dropped as Map<*, *>)).put("settings", s))
                }
                "push" -> StandInMessage(JSONObject().put("stale", take(k, o)))
                "lack" -> StandInMessage(JSONObject().put("photos", JSONArray(RecordLinks.ids(o.optJSONArray("photos")).filter { repo.photos.file(localPhoto(it)) == null })))
                "photo" -> { val id = o.getLong("id"); StandInMessage(JSONObject(), repo.photos.file(localPhoto(id))?.readBytes() ?: ByteArray(0)) }
                "put_photo" -> { keepPhoto(o.getLong("id"), ask.data); StandInMessage(JSONObject()) }
                else -> StandInMessage(JSONObject().put("error", "Not known"))
            }
            save()
            out
        }
    }

    private fun keepPhoto(name: Long, jpeg: ByteArray) {
        if (jpeg.size !in 100..MAX_PHOTO || jpeg[0] != 0xFF.toByte() || jpeg[1] != 0xD8.toByte()) return
        // One that the Hub does not have must be what its name says.
        if (name < 0) { if (-1L - Versions.sha(jpeg).take(13).toLong(16) != name) return; photoNames[name] = name }
        repo.photos.keep(name, jpeg)
    }

    private suspend fun take(k: Known, o: JSONObject): JSONArray {
        val stale = JSONArray()
        o.optJSONObject("dropped")?.let { d -> d.keys().forEach { if (it !in k.dropped) drop(k, it, d.getJSONObject(it)) } }
        inOrder(o.getJSONArray("changes")).forEach { c ->
            val key = c.getString("k")
            if (!apply(k, key, c.getString("c"), c.getString("u"), c.getLong("at"), c.optJSONObject("j"), c.optString("expect").ifEmpty { null })) stale.put(key)
            else k.dropped.remove(key.substringAfter(":+", ""))
        }
        o.optJSONObject("settings")?.let { s ->
            val now = settings(k, names(k))
            s.keys().forEach { key -> s.getJSONObject(key).let { if (now.optJSONObject(key)?.opt("v")?.toString().orEmpty() == it.optString("was")) applySetting(k, key, it.getString("u"), it.get("v")) else stale.put("settings:$key") } }
        }
        return stale
    }
    private fun inOrder(a: JSONArray) = (0 until a.length()).map(a::getJSONObject).sortedBy { RecordLinks.ORDER.indexOf(it.getString("c")) }

    // ---------------- The other phones ----------------

    private var last = ""

    /** Brings this phone and the one that stands in to the same plan. Its name. */
    suspend fun exchange(call: suspend (StandInMessage) -> StandInMessage): String = repo.exclusively {
        lock.withLock {
            val k = known()
            suspend fun ask(op: String, o: JSONObject = JSONObject(), data: ByteArray = ByteArray(0)) = call(StandInMessage(o.put("op", op), data)).also { a -> a.json.optString("error").takeIf { it.isNotEmpty() }?.let { throw IOException(it) } }
            val hi = ask("hello", JSONObject().put("name", myName())).json
            val name = hi.optString("name").take(60)
            if (hi.optInt("v") < 1) throw IOException("Not a phone that stands in")
            if (last == hi.getString("rev") + rev(k)) return@withLock name
            val shift = hi.getLong("now") - System.currentTimeMillis()

            k.addSent(ask("sent", JSONObject().put("sent", k.sentJson())).json.optJSONObject("sent"))
            val theirs = hi.getLong("at")
            if (theirs > k.at) takeCopy(k, ask("copy").json) else if (theirs < k.at) ask("take_copy", copy(k))
            save()

            var tries = 0
            do {
                val got = ask("pull").json
                val again = round(k, got, shift, ::ask)
                save()
            } while (again && ++tries < 3)
            // Pictures that the Hub has and this phone not yet.
            for (id in repo.photos.missing().take(40)) ask("photo", JSONObject().put("id", id)).data.takeIf { it.isNotEmpty() }?.let { keepPhoto(id, it) }
            last = ask("hello", JSONObject().put("name", myName())).json.getString("rev") + rev(k)
            name
        }
    }

    /** True when something changed on the other phone meanwhile. */
    private suspend fun round(k: Known, got: JSONObject, shift: Long, ask: suspend (String, JSONObject, ByteArray) -> StandInMessage): Boolean {
        val push = mutableListOf<JSONObject>()
        val drops = got.getJSONObject("dropped")
        drops.keys().asSequence().toList().forEach { if (it !in k.dropped) drop(k, it, drops.getJSONObject(it)) }
        val theirs = inOrder(got.getJSONArray("changes"))
        for (name in theirs.mapNotNull { it.optJSONObject("j")?.optLong("photo_id")?.takeIf { p -> p < 0 } }.distinct()) if (repo.photos.file(localPhoto(name)) == null && "photo$name" !in k.sent)
            keepPhoto(name, ask("photo", JSONObject().put("id", name), ByteArray(0)).data)

        val mine = changes(names(k))
        fun give(c: Change, u: String, j: JSONObject?, at: Long, expect: String?) { push += JSONObject().put("k", c.key).put("c", c.collection).put("u", u).put("at", at + shift).put("j", j ?: JSONObject.NULL).put("expect", expect ?: "") }
        for (t in theirs) {
            val key = t.getString("k"); val c = t.getString("c"); val h = t.getString("h"); val u = t.getString("u"); val at = t.getLong("at") - shift; val j = t.optJSONObject("j")
            val uid = key.substringAfter(":+", "")
            val m = mine[key]
            if (m == null) {
                val gone = k.dropped[uid]
                if (uid in k.sent || u in k.sent || gone != null && gone.has(h)) continue
                // Their change is to a version that this phone does not have: the Hub has to sort it out.
                val base = t.getJSONArray("seen").optString(0)
                if (uid.isEmpty() && records.getByKey(c, key.substringAfter(':').toLong())?.takeIf { !it.isDeleted }?.let { r -> names(k).wire(c, r.recordId, r.basePayloadJson, false) }?.let(Versions::hash) != base) continue
                if (apply(k, key, c, u, at, j, null)) k.dropped.remove(uid)
                continue
            }
            val seen = t.getJSONArray("seen").let { a -> (0 until a.length()).map(a::getString) }
            if (!m.new && m.seen.first().first != seen.firstOrNull()) continue
            if (h == m.h) {
                val same = minOf(u, m.u)
                if (m.seen.none { it.first == h } || same != m.u) { apply(k, key, c, same, m.at, j, m.h) }
                if (h !in seen || same != u) give(m, same, m.j, m.at, h)
                continue
            }
            val old = m.seen.lastOrNull { it.first in seen }
            when {
                old?.first == h -> give(m, m.u, m.j, m.at, h).also { agree(k, key, m.u, m.j) }
                old?.first == m.h -> apply(k, key, c, u, at, j, m.h)
                // Whatever was changed counts for more than that it was deleted.
                m.j == null -> apply(k, key, c, u, at, j, m.h)
                j == null -> give(m, m.u, m.j, m.at, h).also { agree(k, key, m.u, m.j) }
                else -> {
                    val (joined, _) = Versions.merge(old?.second ?: JSONObject(), m.j, j, mineWins = m.at >= at)
                    val v = UUID.randomUUID().toString()
                    if (apply(k, key, c, v, maxOf(m.at, at), joined, m.h)) give(m, v, joined, maxOf(m.at, at), h)
                }
            }
        }
        val there = theirs.map { it.getString("k") }.toSet()
        for (m in changes(names(k)).values) if (m.key in mine && m.key !in there) {
            val gone = drops.optJSONObject(m.key.substringAfter(":+", ""))
            if (gone != null && gone.has(m.h)) continue
            give(m, m.u, m.j, m.at, null)
            agree(k, m.key, m.u, m.j)
        }

        val settings = JSONObject()
        val s = got.getJSONObject("settings"); val my = settings(k, names(k))
        for (key in (s.keys().asSequence() + my.keys().asSequence()).toSet()) {
            val t = s.optJSONObject(key); val m = my.optJSONObject(key)
            val a = k.settings[key]?.second?.toString()
            when {
                m == null -> if (t!!.getString("u") !in k.sent) applySetting(k, key, t.getString("u"), t.get("v"))
                t != null && t.get("v").toString() == m.get("v").toString() -> {
                    val u = minOf(t.getString("u"), m.getString("u"))
                    k.settings[key] = u to m.get("v")
                    if (u != t.getString("u")) settings.put(key, JSONObject().put("u", u).put("v", m.get("v")).put("was", t.get("v").toString()))
                }
                t != null && m.get("v").toString() == a -> applySetting(k, key, t.getString("u"), t.get("v"))
                m.getString("u") in k.sent -> { }
                else -> { settings.put(key, JSONObject().put("u", m.getString("u")).put("v", m.get("v")).put("was", t?.get("v")?.toString() ?: "")); k.settings[key] = m.getString("u") to m.get("v") }
            }
        }

        val dropped = JSONObject(k.dropped.filterKeys { !drops.has(it) } as Map<*, *>)
        if (push.isEmpty() && settings.length() == 0 && dropped.length() == 0) return false
        val photos = push.mapNotNull { it.optJSONObject("j")?.optLong("photo_id")?.takeIf { p -> p < 0 } }.distinct()
        if (photos.isNotEmpty()) for (name in RecordLinks.ids(ask("lack", JSONObject().put("photos", JSONArray(photos)), ByteArray(0)).json.getJSONArray("photos")))
            repo.photos.file(localPhoto(name))?.let { ask("put_photo", JSONObject().put("id", name), it.readBytes()) }
        val stale = ask("push", JSONObject().put("changes", JSONArray(push)).put("settings", settings).put("dropped", dropped), ByteArray(0)).json.getJSONArray("stale")
        // Not agreed on after all.
        for (i in 0 until stale.length()) { val key = stale.getString(i); push.firstOrNull { it.getString("k") == key }?.let { p -> k.seen[key]?.removeAll { it.u == p.getString("u") } } }
        return stale.length() > 0
    }

    // ---------------- The Hub is back ----------------

    /** What came of a change that other phones have too, when the Hub's record is not what this phone expected. */
    sealed interface Verdict {
        /** The Hub had this change already: what it has now is right. */
        data object TakeHub : Verdict
        /** The Hub has an earlier version of it, and perhaps changes of its own. */
        class Joined(val json: JSONObject) : Verdict
        data object Unknown : Verdict
    }

    /** Whether the change is one that other phones have too. */
    suspend fun isShared(m: PendingMutationEntity): Boolean = lock.withLock { known().let { k -> k.seen[names(k).key(m.collection, m.recordId)]?.isNotEmpty() == true } }

    /** The id under which this version goes to the Hub: the same from every phone, and another one for every version. */
    suspend fun batchOf(m: PendingMutationEntity): String = lock.withLock {
        val k = known(); val n = names(k)
        if (m.op == MutationOp.CREATE || k.seen[n.key(m.collection, m.recordId)].isNullOrEmpty()) return m.batchId
        val u = one(m, n)?.u ?: return m.batchId
        if (u != m.batchId) db.withTransaction { queue.getById(m.id)?.let { queue.update(it.copy(batchId = u)) } }
        u
    }

    suspend fun verdict(m: PendingMutationEntity, hub: JSONObject?, onHub: suspend (String) -> Boolean): Verdict {
        val (list, u, n) = lock.withLock { val k = known(); val n = names(k); Triple(k.seen[n.key(m.collection, m.recordId)].orEmpty().toList(), one(m, n), n) }
        if (list.isEmpty() || u == null) return Verdict.Unknown
        suspend fun has(v: String) = v in n.k.sent || onHub(v)
        if (list.any { it.u == u.u } && has(u.u)) { delivered(u.u, m.collection, m.recordId); return Verdict.TakeHub }
        if (hub == null || u.j == null) return Verdict.Unknown
        var old = list.first().takeIf { u.new }
        for (s in list.reversed()) if (has(s.u)) { old = s; break }
        val before = old?.j?.let { n.local(m.collection, it) } ?: return Verdict.Unknown
        val mine = json(records.getByKey(m.collection, m.recordId)?.payloadJson)
        val (joined, both) = Versions.merge(before, mine, hub, mineWins = true)
        return if (both.isEmpty()) Verdict.Joined(joined) else Verdict.Unknown
    }

    /** The Hub has the change [u]. Kept only for those that others may have. */
    suspend fun delivered(u: String, collection: String, id: Long) = change { k -> if (k.seen.values.any { l -> l.any { it.u == u } } || k.settings.values.any { it.first == u }) k.sent[u] = collection to id }
    /** A new record got its number. */
    suspend fun numbered(uid: String, collection: String, id: Long) = change { k -> k.seen.remove("$collection:+$uid")?.let { k.seen["$collection:$id"] = it; k.sent[uid] = collection to id } }

    suspend fun settingBatch(key: String, v: Any): String? = lock.withLock { known().settings[key]?.takeIf { it.second.toString() == v.toString() }?.first }

    /** Records deleted on this phone that another one brought to the Hub before it knew: their collection and version, by the id of the change. */
    suspend fun dropped(): Map<String, JSONObject> = lock.withLock { known().dropped.toMap() }

    /** The plan here is the Hub's as of [at]. */
    suspend fun synced(at: Long) = change { k ->
        if (at > 0) k.at = at
        val waiting = names(k).let { n -> queue.getAllOrdered().mapNotNull { n.key(it.collection, it.recordId) }.toSet() }
        k.seen.keys.retainAll(waiting)
        val p = repo.pendingPlanSettings()
        k.settings.keys.retainAll { p.has(it) }
        k.dropped.values.removeAll { it.optLong("at") < System.currentTimeMillis() - 30L * 86_400_000 }
        last = ""
    }

    /** What the Hub said of itself (`/api/meta`). */
    suspend fun fields(meta: String) = change { k ->
        json(meta).optJSONObject("collections")?.let { all -> k.fields = JSONObject().apply { all.keys().forEach { c -> all.optJSONObject(c)?.optJSONObject("fields")?.let { put(c, JSONArray(it.keys().asSequence().toList())) } } } }
    }

    companion object {
        private val HUB_ONLY = setOf("id", "created_at", "updated_at")
        const val SNAPSHOT = "standin"
        const val KEY = "standin_key"
        const val SOURCE = "nearby"
        private const val MAX_PHOTO = 6 * 1024 * 1024
    }
}
