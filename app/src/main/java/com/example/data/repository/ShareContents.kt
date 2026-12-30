package com.example.data.repository

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.LocalMapStore
import com.example.data.local.MbtilesMeta
import com.example.data.local.OnlineMaps
import com.example.data.local.ReadySeedData
import com.example.data.local.ThemePreferences
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.LibraryItem
import com.example.data.model.PHONE_FILE_ID
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyRecordEntity
import com.example.nearby.ShareFile
import com.example.nearby.shareObjects
import com.example.notifications.ReadyReminderScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.util.UUID

/** The headings under which things are chosen. [personal]: about people, money or what was said; marked so. */
enum class ShareGroup(val label: String, val personal: Boolean = false) {
    SUPPLIES("Supplies"), LISTS("Lists & kits"), SCENARIOS("Scenarios"), POWER("Power & batteries"), VEHICLES("Vehicles"), PLACES("Waypoints & routes"),
    COMMS("Contacts, meeting points & radio"), TASKS("Tasks"), SKILLS("Skills"), CARDS("Reference cards & templates"), MANUALS("Manuals & warranties"),
    LIBRARY("Library"), MAPS("Offline maps"),
    HOUSEHOLD("Household members & medications", true), DOCUMENTS("Documents & cash", true), JOURNAL("Crisis log", true),
    MESSAGES("Messages", true), CHATS("Assistant chats", true), SETTINGS("Settings", true)
}

/** Something that can be given to another phone. [bytes]: about how much there is to send. */
class ShareItem(
    val key: String, val group: ShareGroup, val title: String, val detail: String, val bytes: Long,
    /** What the other phone is told of it, and its files. May make files in the folder it gets. */
    internal val pack: suspend (File) -> Pair<JSONObject, List<ShareFile>>
)

/** Something another phone offers. */
class OfferedItem(val index: Int, val kind: String, val group: ShareGroup, val title: String, val detail: String, val data: JSONObject, val files: List<Pair<String, Long>>) {
    val bytes: Long get() = files.sumOf { it.second }
    /** It takes the place of what is on this phone, instead of being added. */
    val replaces: Boolean get() = kind == ShareContents.PLAN || kind == ShareContents.APP
    /** Large, and of use by itself: got one at a time, after the rest. */
    val big: Boolean get() = kind == ShareContents.LIBRARY || kind == ShareContents.MAP || kind == ShareContents.TILES
}

data class ShareResult(val added: Map<ShareGroup, Int> = emptyMap(), val same: Int = 0, val replaced: List<String> = emptyList(), val problems: List<String> = emptyList()) {
    operator fun plus(o: ShareResult) = ShareResult((added.keys + o.added.keys).associateWith { (added[it] ?: 0) + (o.added[it] ?: 0) }, same + o.same, replaced + o.replaced, problems + o.problems)
}

/**
 * What of this phone can be given to another one ([list]), and adding what another phone gave ([addRecords], [add]). Adding never changes or removes what is there,
 * except for settings, which say so. Never offered: the document vault, logins, passcodes, API keys, the key of the family's messages, and the history.
 */
class ShareContents(
    private val context: Context, private val db: FieldsteadDatabase, private val prefs: ThemePreferences,
    private val repo: FieldsteadRepository, private val maps: LocalMapStore
) {
    private val records get() = db.readyRecordDao()
    private val tiles = File(context.filesDir, "map_tiles")

    suspend fun myName(): String = prefs.getMessaging().name
    suspend fun hasHub(): Boolean = prefs.getServerConfigSnapshot().isConfigured

    // ---------------- Giving ----------------

    suspend fun list(): List<ShareItem> = withContext(Dispatchers.IO) {
        val all = ReadyCollections.ALL_SYNCED.associateWith { c -> records.getAllForCollection(c).filter { !it.isDeleted }.mapNotNull { r -> json(r.payloadJson)?.let { r.recordId to it } } }
        fun of(c: String) = all[c].orEmpty()
        fun title(o: JSONObject) = listOf("name", "title", "label", "text", "callsign", "note", "body", "location").firstNotNullOfOrNull { k -> text(o, k).takeIf { it.isNotEmpty() } }?.take(120) ?: "Without a name"
        val attachments = db.documentAttachmentDao().getAll().groupBy { it.documentId }
        val used = HashSet<String>()

        buildList {
            fun records(group: ShareGroup, collection: String, child: String? = null, link: String = "", detail: (JSONObject, List<JSONObject>) -> String = { _, _ -> "" }) {
                val children = child?.let { c -> of(c).groupBy { it.second.optLong(link) } }.orEmpty()
                of(collection).forEach { (id, o) ->
                    val under = children[id].orEmpty()
                    val rows = listOf(Triple(collection, id, o)) + under.map { Triple(child!!, it.first, it.second) }
                    val files = rows.flatMap { (c, i, r) -> filesOf(c, i, r, attachments) }
                    add(ShareItem("$collection:$id", group, title(o), detail(o, under.map { it.second }), files.sumOf { it.file.length() }) { packRecords(rows, files) })
                }
            }
            fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
            records(ShareGroup.SUPPLIES, ReadyCollections.INVENTORY) { o, _ -> listOf("${number(o.optDouble("qty", 0.0))} ${text(o, "unit")}".trim(), text(o, "location")).filter { it.isNotEmpty() }.joinToString(" · ") }
            records(ShareGroup.LISTS, ReadyCollections.LISTS, ReadyCollections.LIST_ITEMS, "list_id") { _, c -> count(c.size, "item") }
            records(ShareGroup.SCENARIOS, ReadyCollections.SCENARIOS, ReadyCollections.SCENARIO_STEPS, "scenario_id") { _, c -> count(c.size, "step") }
            records(ShareGroup.POWER, ReadyCollections.POWER_STATIONS) { _, _ -> "Power station" }
            records(ShareGroup.POWER, ReadyCollections.GENERATORS) { _, _ -> "Generator" }
            records(ShareGroup.POWER, ReadyCollections.POWER_DEVICES) { _, _ -> "Battery device" }
            records(ShareGroup.POWER, ReadyCollections.POWER_LOADS) { _, _ -> "Appliance" }
            records(ShareGroup.VEHICLES, ReadyCollections.VEHICLES)
            records(ShareGroup.PLACES, ReadyCollections.WAYPOINTS) { _, _ -> "Waypoint" }
            records(ShareGroup.PLACES, ReadyCollections.ROUTES) { _, _ -> "Route" }
            records(ShareGroup.COMMS, ReadyCollections.CONTACTS) { _, _ -> "Contact" }
            records(ShareGroup.COMMS, ReadyCollections.MEETING_POINTS) { _, _ -> "Meeting point" }
            records(ShareGroup.COMMS, ReadyCollections.RADIO_CHANNELS) { _, _ -> "Radio channel" }
            records(ShareGroup.TASKS, ReadyCollections.TASKS)
            records(ShareGroup.SKILLS, ReadyCollections.SKILLS)
            records(ShareGroup.CARDS, ReadyCollections.REFERENCE_CARDS) { _, _ -> "Reference card" }
            records(ShareGroup.CARDS, ReadyCollections.CUSTOM_TEMPLATES) { _, _ -> "Template" }
            records(ShareGroup.MANUALS, ReadyCollections.MANUALS) { _, _ -> "Manual" }
            records(ShareGroup.MANUALS, ReadyCollections.EQUIPMENT_DOCS) { o, _ -> text(o, "kind").ifEmpty { "Receipt or warranty" } }
            records(ShareGroup.HOUSEHOLD, ReadyCollections.MEMBERS, ReadyCollections.MEDICATIONS, "member_id") { _, c -> if (c.isEmpty()) "" else count(c.size, "medication") }
            records(ShareGroup.DOCUMENTS, ReadyCollections.DOCUMENTS) { _, _ -> "Document" }
            records(ShareGroup.DOCUMENTS, ReadyCollections.CASH_STASHES) { _, _ -> "Cash" }
            records(ShareGroup.JOURNAL, ReadyCollections.CRISIS_LOG) { o, _ -> text(o, "at").take(16).replace('T', ' ') }

            repo.library.shareable().forEach { i ->
                val size = if (i.uri.isEmpty()) repo.library.fileOf(i).length() else i.size ?: return@forEach
                used += i.name
                add(ShareItem("library:${i.id}", ShareGroup.LIBRARY, i.title, listOf(i.kind.uppercase(), i.author).filter { it.isNotEmpty() }.joinToString(" · "), size) {
                    val about = JSONObject().put("title", i.title).put("name", i.name).put("author", i.author).put("category", i.category).put("language", i.language)
                        .put("description", i.description).put("source_url", i.sourceUrl)
                    about.put("kind", LIBRARY) to listOf(ShareFile("file", size) { from -> repo.library.read(i, from) })
                })
            }

            maps.list().forEach { m ->
                val f = maps.fileOf(m).takeIf { it.isFile } ?: return@forEach
                add(ShareItem("map:${m.id}", ShareGroup.MAPS, m.name, "Map file", f.length()) { JSONObject().put("kind", MAP).put("name", m.name) to listOf(ShareFile.of("file", f)) })
            }
            val hubMaps = repo.parseHubMaps(db.cachedSnapshotDao().getSnapshot("hub_maps")?.payloadJson)
            tiles.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.forEach { dir ->
                val online = OnlineMaps.ALL.firstOrNull { folder(it.key) == dir.name }
                val hub = dir.name.removePrefix("hub").toLongOrNull()?.takeIf { dir.name.startsWith("hub") }
                if (online == null && hub == null) return@forEach
                var n = 0; var size = 0L
                dir.walkTopDown().filter { it.isFile && it.name.endsWith(".tile") }.forEach { n++; size += it.length() }
                if (n == 0) return@forEach
                val from = hubMaps.firstOrNull { it.id == hub }
                val name = online?.name ?: from?.name ?: "Map of the Hub"
                add(ShareItem("tiles:${dir.name}", ShareGroup.MAPS, name, if (online != null) "The areas saved on this phone · ${count(n, "tile")}" else "The parts seen on this phone · ${count(n, "tile")}", size) { tmp ->
                    if (online != null) JSONObject().put("kind", TILES).put("source", dir.name) to listOf(ShareFile.of("file", packTiles(dir, File(tmp, "${dir.name}.tiles"))))
                    else JSONObject().put("kind", MAP).put("name", "$name (part)") to listOf(ShareFile.of("file", mbtiles(dir, File(tmp, "${dir.name}.mbtiles"), "$name (part)", from)))
                })
            }
            repo.hubFilesDir().listFiles().orEmpty().filter { Regex("map_\\d+\\.pdf").matches(it.name) && it.length() > 0 }.forEach { f ->
                val name = hubMaps.firstOrNull { "map_${it.id}.pdf" == f.name }?.name ?: "Map"
                if ("$name.pdf" !in used) add(ShareItem("pdf:${f.name}", ShareGroup.MAPS, name, "PDF map · goes to the Library", f.length()) {
                    JSONObject().put("kind", LIBRARY).put("title", name).put("name", "$name.pdf").put("category", "Maps") to listOf(ShareFile.of("file", f))
                })
            }

            val said = repo.messenger.store.export()
            val lines = said.shareObjects("messages").groupBy { it.getString("chat") }
            // Channels and contacts of a radio mean nothing without that radio.
            said.shareObjects("chats").filter { it.getString("chat") == FAMILY || it.getString("chat").startsWith("p:") }.forEach { c ->
                val mine = lines[c.getString("chat")].orEmpty()
                if (mine.isEmpty()) return@forEach
                val tags = mine.mapNotNull { m -> m.optJSONObject("file")?.takeIf { it.optLong("have") > 0 }?.getString("tag") }.distinct()
                val files = tags.map { it to repo.messenger.store.file(it) }.filter { it.second.isFile }
                val text = JSONObject().put("chats", JSONArray().put(c)).put("messages", JSONArray(mine)).toString().toByteArray()
                add(ShareItem("messages:${c.getString("chat")}", ShareGroup.MESSAGES, if (c.getString("chat") == FAMILY) "The family" else c.getString("title"), count(mine.size, "message"), text.size + files.sumOf { it.second.length() }) {
                    JSONObject().put("kind", MESSAGES).put("chat", c.getString("chat")) to listOf(ShareFile.of("messages", text)) + files.map { ShareFile.of(it.first, it.second) }
                })
            }

            db.readyAiDao().getAllChats().forEach { chat ->
                add(ShareItem("chat:${chat.id}", ShareGroup.CHATS, chat.title, "", 0) {
                    val text = repo.phoneTransfer.chatJson(chat, db.readyAiDao().getMessagesOnce(chat.id)).put("source", "local").put("hubChatId", JSONObject.NULL).toString().toByteArray()
                    JSONObject().put("kind", CHAT) to listOf(ShareFile.of("chat", text))
                })
            }

            add(ShareItem("plan", ShareGroup.SETTINGS, "Household & plan settings", "Goals, home, stay-or-go plan, emergency numbers, dropdowns", 0) { JSONObject().put("kind", PLAN).put("plan", planSettings()) to emptyList() })
            add(ShareItem("app", ShareGroup.SETTINGS, "App settings", "Look, reminders, menus, saved guides", 0) {
                val guides = JSONArray(db.survivalGuideDao().getMarked().map { JSONObject().put("id", it.id).put("bookmarked", it.isBookmarked).put("reviewed", it.isReviewed) })
                JSONObject().put("kind", APP).put("app", prefs.exportPhoneSettings()).put("guides", guides) to emptyList()
            })
        }
    }

    /** What the other phone gets to see first, and every file by the name it can be asked for. */
    suspend fun offer(items: List<ShareItem>, from: String, app: String, tmp: File, onItem: (String) -> Unit = {}): Pair<JSONObject, List<ShareFile>> = withContext(Dispatchers.IO) {
        val files = mutableListOf<ShareFile>()
        val list = JSONArray()
        items.forEachIndexed { i, item ->
            currentCoroutineContext().ensureActive()
            onItem(item.title)
            val (data, own) = item.pack(tmp)
            list.put(
                JSONObject().put("group", item.group.name).put("title", item.title).put("detail", item.detail).put("data", data)
                    .put("files", JSONArray(own.map { JSONObject().put("name", it.name).put("size", it.size) }))
            )
            own.mapTo(files) { ShareFile("$i/${it.name}", it.size, it.open) }
        }
        JSONObject().put("v", 1).put("from", from).put("app", app).put("items", list) to files
    }

    private class Own(val name: String, val file: File, val about: JSONObject)

    /** Files that belong to a record: its photo, its PDF, its attachments. */
    private fun filesOf(collection: String, id: Long, o: JSONObject, attachments: Map<Long, List<DocumentAttachmentEntity>>): List<Own> = buildList {
        val at = "$collection-$id"
        if (collection in HubPhotos.COLLECTIONS) repo.photos.file(o.optLong("photo_id").takeIf { it != 0L })?.let { add(Own("$at-photo", it, JSONObject().put("is", "photo"))) }
        FILES[collection]?.let { kind ->
            val file = repo.cachedHubFile(kind, (o.optLong("file_id").takeIf { it != 0L } ?: o.optLong(PHONE_FILE_ID).takeIf { it != 0L }))
            if (file != null && file.length() > 0) add(Own("$at-file", file, JSONObject().put("is", "file").put("ext", file.extension)))
        }
        if (collection == ReadyCollections.DOCUMENTS) attachments[id].orEmpty().forEachIndexed { n, a ->
            repo.getDocumentAttachmentFile(a).takeIf { it.isFile }?.let { add(Own("$at-$n", it, JSONObject().put("is", "attachment").put("name", a.displayName).put("mime", a.mimeType).put("ext", it.extension))) }
        }
    }

    private fun packRecords(rows: List<Triple<String, Long, JSONObject>>, files: List<Own>): Pair<JSONObject, List<ShareFile>> =
        JSONObject().put("kind", RECORDS).put("records", JSONArray(rows.map { (c, id, o) ->
            val clean = JSONObject(o.toString()).apply { OWN.forEach { remove(it) } }
            JSONObject().put("c", c).put("id", id).put("d", clean).put("files", JSONArray(files.filter { it.name.startsWith("$c-$id-") }.map { JSONObject(it.about.toString()).put("file", it.name) }))
        })) to files.map { ShareFile.of(it.name, it.file) }

    private suspend fun planSettings(): JSONObject {
        val hub = repo.observePlanSettings().first()
        return repo.householdJson(prefs.getHouseholdSettingsSnapshot()).apply { PLAN_KEYS.forEach { k -> if (hub.has(k) && !hub.isNull(k)) put(k, hub.get(k)) } }
    }

    /** All tiles of a map in one file: zoom, column, row, when it was saved, size, picture. */
    private suspend fun packTiles(dir: File, to: File): File {
        DataOutputStream(to.outputStream().buffered(1 shl 16)).use { out ->
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                currentCoroutineContext().ensureActive()
                val (z, x, y) = place(dir, f) ?: return@forEach
                val b = f.readBytes()
                out.writeInt(z); out.writeInt(x); out.writeInt(y); out.writeLong(f.lastModified()); out.writeInt(b.size); out.write(b)
            }
        }
        return to
    }

    private fun place(dir: File, f: File): Triple<Int, Int, Int>? = Regex("(\\d{1,2})/(\\d{1,9})/(\\d{1,9})\\.tile").matchEntire(f.relativeTo(dir).invariantSeparatorsPath)?.destructured?.let { (z, x, y) -> Triple(z.toInt(), x.toInt(), y.toInt()) }

    /** The saved tiles of a map of the Hub, as a map file that needs no Hub. */
    private suspend fun mbtiles(dir: File, to: File, name: String, map: FieldsteadRepository.HubMap?): File {
        to.delete()
        SQLiteDatabase.openOrCreateDatabase(to, null).use { d ->
            d.execSQL("CREATE TABLE metadata(name TEXT, value TEXT)")
            d.execSQL("CREATE TABLE tiles(zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB)")
            var low = 99; var high = 0
            d.beginTransaction()
            try {
                val add = d.compileStatement("INSERT INTO tiles VALUES(?, ?, ?, ?)")
                dir.walkTopDown().filter { it.isFile && it.length() > 0 }.forEach { f ->
                    currentCoroutineContext().ensureActive()
                    val (z, x, y) = place(dir, f) ?: return@forEach
                    low = minOf(low, z); high = maxOf(high, z)
                    add.bindLong(1, z.toLong()); add.bindLong(2, x.toLong()); add.bindLong(3, MbtilesMeta.tmsRow(z, y).toLong()); add.bindBlob(4, f.readBytes())
                    add.executeInsert()
                }
                val meta = mapOf("name" to name, "minzoom" to "$low", "maxzoom" to "$high", "format" to map?.format, "bounds" to map?.bounds?.joinToString(","), "attribution" to map?.attribution)
                meta.forEach { (k, v) -> if (v != null) d.execSQL("INSERT INTO metadata VALUES(?, ?)", arrayOf(k, v)) }
                d.setTransactionSuccessful()
            } finally { d.endTransaction() }
            d.execSQL("CREATE UNIQUE INDEX tile_index ON tiles(zoom_level, tile_column, tile_row)")
        }
        return to
    }

    // ---------------- Getting ----------------

    /** Reads what another phone offers. What this version does not know is left out. */
    fun read(manifest: JSONObject): List<OfferedItem> {
        if (manifest.optInt("v") != 1) throw IOException("The other phone has a newer version of Ready. Get the app from it first.")
        return manifest.shareObjects("items").mapIndexedNotNull { i, o ->
            val data = o.optJSONObject("data") ?: return@mapIndexedNotNull null
            val kind = data.optString("kind").takeIf { it in KINDS } ?: return@mapIndexedNotNull null
            val group = ShareGroup.entries.firstOrNull { it.name == o.optString("group") } ?: return@mapIndexedNotNull null
            val files = o.shareObjects("files").map { it.getString("name") to it.getLong("size") }
            if (files.any { it.second < 0 || it.first.length > 200 }) return@mapIndexedNotNull null
            OfferedItem(i, kind, group, o.optString("title").take(300), o.optString("detail").take(300), data, files)
        }
    }

    /** The example entries a new install starts with, as long as nobody changed them. None with a Hub. */
    suspend fun examples(): List<ReadyRecordEntity> {
        if (hasHub()) return emptyList()
        val starters = ReadySeedData.starterRecords().associateBy { it.collection to it.recordId }
        val now = ReadyCollections.ALL_SYNCED.flatMap { records.getAllForCollection(it) }.filter { !it.isDeleted }
        val untouched = now.filter { r -> starters[r.collection to r.recordId]?.let { !r.isDirty && same(json(r.payloadJson), json(it.payloadJson), dates = false) } == true }
        // Not those that something of the user's own is in.
        val needed = (now - untouched.toSet()).flatMap { r -> json(r.payloadJson)?.let { RecordLinks.of(r.collection, it) }.orEmpty() }.toSet()
        return untouched.filter { (it.collection to it.recordId) !in needed && RecordLinks.of(it.collection, json(it.payloadJson)!!).none { p -> p in needed } }
    }

    suspend fun removeExamples() = db.withTransaction { examples().forEach { records.deleteByKey(it.collection, it.recordId) } }

    /**
     * Adds plan entries as new ones, all of them or none. One that is the same as an entry of this phone is not added again. [file] gives a file by its item and name.
     */
    suspend fun addRecords(items: List<OfferedItem>, file: (OfferedItem, String) -> File): ShareResult = withContext(Dispatchers.IO) {
        class Row(val item: OfferedItem, val collection: String, val id: Long, val data: JSONObject, val files: List<JSONObject>)
        val rows = items.filter { it.kind == RECORDS }.flatMap { i -> i.data.shareObjects("records").map { Row(i, it.optString("c"), it.optLong("id"), it.optJSONObject("d") ?: JSONObject(), it.shareObjects("files")) } }
            .filter { it.collection in ReadyCollections.ALL_SYNCED }.groupBy { it.collection }
        val ids = HashMap<Pair<String, Long>, Long>()
        val here = HashSet<Long>()
        val new = HashMap<ShareGroup, Int>()
        var same = 0
        val problems = mutableListOf<String>()
        db.withTransaction {
            val attachmentDao = db.documentAttachmentDao()
            for (collection in RecordLinks.ORDER) {
                val mine = rows[collection] ?: continue
                val known = records.getAllForCollection(collection).filter { !it.isDeleted }.mapNotNull { r -> json(r.payloadJson)?.let { r.recordId to it } }.toMutableList()
                for (row in mine) {
                    val o = JSONObject(row.data.toString()).apply { OWN.forEach { remove(it) } }
                    RecordLinks.map(collection, o) { parent, id -> ids[parent to id] }
                    val old = known.firstOrNull { (id, r) -> id !in here && same(r, o) }
                    val first = row.item.data.shareObjects("records").firstOrNull()?.let { it.optString("c") == row.collection && it.optLong("id") == row.id } == true
                    if (old != null) {
                        ids[collection to row.id] = old.first
                        here += old.first
                        if (first) same++
                        continue
                    }
                    val only = JSONObject()
                    row.files.forEach { f ->
                        val from = file(row.item, f.optString("file")).takeIf { it.isFile } ?: return@forEach
                        when (f.optString("is")) {
                            "photo" -> if (collection in HubPhotos.COLLECTIONS) o.put("photo_id", repo.photos.adopt(from))
                            "file" -> FILES[collection]?.let { kind ->
                                var id = -System.currentTimeMillis()
                                while (repo.cachedHubFile(kind, id) != null) id--
                                from.copyTo(repo.hubFileCache(kind, id, extension(f.optString("ext")).ifEmpty { "pdf" }), overwrite = true)
                                only.put(PHONE_FILE_ID, id)
                            }
                        }
                    }
                    val id = repo.createRecordOfflineFirst(collection, o, source = "nearby phone", phoneOnly = only)
                    ids[collection to row.id] = id
                    here += id
                    if (first) new.merge(row.item.group, 1, Int::plus)
                    if (collection == ReadyCollections.DOCUMENTS) row.files.filter { it.optString("is") == "attachment" }.forEach { f ->
                        val from = file(row.item, f.optString("file")).takeIf { it.isFile } ?: return@forEach
                        val name = "doc_${id}_${UUID.randomUUID().toString().take(8)}.${extension(f.optString("ext")).ifEmpty { "bin" }}"
                        from.copyTo(File(repo.docVaultDir(), name))
                        attachmentDao.insert(DocumentAttachmentEntity(documentId = id, displayName = f.optString("name").take(120), mimeType = f.optString("mime").take(100), localFileName = name, sizeBytes = from.length()))
                    }
                }
            }
        }
        repo.manualTexts.start()

        items.filter { it.kind == PLAN }.forEach { i ->
            val plan = JSONObject((i.data.optJSONObject("plan") ?: JSONObject()).toString())
            repo.adoptHousehold(plan)
            RecordLinks.mapSettings(plan) { parent, id -> ids[parent to id] }
            // With a Hub, what the phones keep of the household comes back from there.
            val keys = PLAN_KEYS + if (hasHub()) HUB_HOUSEHOLD else emptySet()
            plan.keys().asSequence().toList().forEach { if (it !in keys || plan.isNull(it)) plan.remove(it) }
            repo.savePlanSettings(plan)
        }
        ShareResult(new, same, items.filter { it.kind == PLAN }.map { it.title }, problems)
    }

    /**
     * Adds anything but plan entries. [myOwn]: both phones are the same person's, so that what they wrote there is theirs here too, and the app is set up alike.
     */
    suspend fun add(item: OfferedItem, sender: String, myOwn: Boolean, file: (String) -> File): ShareResult = withContext(Dispatchers.IO) {
        fun one(added: Boolean) = if (added) ShareResult(mapOf(item.group to 1)) else ShareResult(same = 1)
        try {
            when (item.kind) {
                LIBRARY -> one(repo.library.take(file("file"), LibraryItem.fromJson(JSONObject(item.data.toString()).apply { remove("kind"); remove("size"); put("id", 0) })) != null)
                MAP -> one(maps.take(file("file"), item.data.optString("name").take(200).ifBlank { "Map" }) != null).also { repo.refreshLocalMaps() }
                TILES -> { val source = item.data.optString("source"); if (OnlineMaps.ALL.none { folder(it.key) == source }) throw IOException("That map is not known here"); one(unpackTiles(file("file"), File(tiles, source)) > 0) }
                CHAT -> one(repo.phoneTransfer.addChat(JSONObject(file("chat").readText()).put("source", "local").put("hubChatId", JSONObject.NULL)))
                MESSAGES -> addMessages(item, sender, myOwn, file)
                APP -> {
                    val from = item.data.optJSONObject("app") ?: JSONObject()
                    prefs.importPhoneSettings(if (myOwn) from else prefs.forSomeoneElse(from), canLock = false)
                    item.data.shareObjects("guides").forEach { g ->
                        if (g.optBoolean("bookmarked")) db.survivalGuideDao().updateBookmarked(g.getString("id"), true)
                        if (g.optBoolean("reviewed")) db.survivalGuideDao().updateReviewed(g.getString("id"), true)
                    }
                    prefs.getReminderSettingsSnapshot().let { r -> if (r.enabled) runCatching { ReadyReminderScheduler.syncSchedule(context, r) } }
                    ShareResult(replaced = listOf(item.title))
                }
                else -> ShareResult()
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { ShareResult(problems = listOf("${item.title}: ${e.message ?: "it could not be added"}")) }
    }

    private suspend fun addMessages(item: OfferedItem, sender: String, myOwn: Boolean, file: (String) -> File): ShareResult {
        val o = JSONObject(file("messages").readText())
        val chat = item.data.optString("chat")
        if (chat != FAMILY && !(myOwn && chat.startsWith("p:"))) return ShareResult(problems = listOf("Messages with ${item.title}: only for your own other phone"))
        val me = myName()
        val messages = o.shareObjects("messages").filter { it.optString("chat") == chat }
        if (!myOwn) messages.forEach { m ->
            // Who wrote it stays the same, whoever reads it.
            if (m.optBoolean("mine")) m.put("mine", false).put("from", sender).put("hub", "NO").put("mesh", "NO").put("near", "NO")
            else if (me.isNotEmpty() && m.optString("from") == me) m.put("mine", true)
        }
        val store = repo.messenger.store
        messages.mapNotNull { it.optJSONObject("file")?.optString("tag") }.distinct().filter { t -> item.files.any { it.first == t } }.forEach { tag ->
            val to = runCatching { store.fileForImport(tag) }.getOrNull() ?: return@forEach
            if (!to.isFile) { val part = File(to.path + ".part"); file(tag).copyTo(part, overwrite = true); part.renameTo(to) }
        }
        val n = store.import(JSONObject().put("chats", JSONArray(o.shareObjects("chats").filter { it.optString("chat") == chat })).put("messages", JSONArray(messages)))
        return if (n > 0) ShareResult(mapOf(item.group to n)) else ShareResult(same = 1)
    }

    /** Never replaces a newer tile. How many were new. */
    private suspend fun unpackTiles(from: File, dir: File): Int {
        var n = 0
        DataInputStream(from.inputStream().buffered(1 shl 16)).use { s ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val z = try { s.readInt() } catch (_: EOFException) { break }
                val x = s.readInt(); val y = s.readInt(); val saved = s.readLong(); val size = s.readInt()
                if (z !in 0..24 || x !in 0 until (1 shl z) || y !in 0 until (1 shl z) || size !in 0..MAX_TILE) throw IOException("The map is damaged")
                val b = ByteArray(size).also(s::readFully)
                val to = File(dir, "$z/$x/$y.tile")
                // One without a picture says that the map has none there.
                if (to.isFile && (to.lastModified() >= saved || size == 0)) continue
                to.parentFile?.mkdirs()
                val part = File(to.path + ".part")
                part.writeBytes(b)
                if (!part.renameTo(to)) { part.delete(); throw IOException("This phone could not save the map") }
                to.setLastModified(minOf(saved, System.currentTimeMillis()))
                n++
            }
        }
        return n
    }

    /** Sends what was added to the Hub, when there is one. */
    fun afterwards() = repo.triggerAutoSyncIfOnline()

    companion object {
        const val RECORDS = "records"
        const val LIBRARY = "library"
        const val MAP = "map"
        const val TILES = "tiles"
        const val MESSAGES = "messages"
        const val CHAT = "chat"
        const val PLAN = "plan"
        const val APP = "app"
        private val KINDS = setOf(RECORDS, LIBRARY, MAP, TILES, MESSAGES, CHAT, PLAN, APP)
        private const val FAMILY = "family"
        private const val MAX_TILE = 8 * 1024 * 1024

        /** Records with one file of their own, and what those are called on the phone. */
        private val FILES = mapOf(ReadyCollections.MANUALS to "manual", ReadyCollections.EQUIPMENT_DOCS to "doc")

        /** What of a record means something only on its own phone or Hub. */
        private val OWN = listOf("id", "photo_id", "photo_vault_id", "file_id", PHONE_FILE_ID, "created_at", "updated_at", "createdAt", "updatedAt")

        /** Settings of the plan. Not the Hub's own (its assistant, its theme, its map, the links to Home Assistant). */
        private val PLAN_KEYS = setOf(
            "housing", "monthly_expenses", "generator_l_per_hour", "generator_hours_per_day", "generator_l_per_kwh", "solar_sun_hours",
            "pace_primary", "pace_alternate", "pace_contingency", "pace_emergency", "comms_notes", "emergency_number", "poison_control", "utility_outage_line",
            "water_shutoff", "gas_shutoff", "electric_panel", "go_trigger", "go_decider", "go_phrase", "go_primary_point", "go_backup_point", "go_route_driven", "shelter_room",
            "radio_primary_channel", "radio_backup_channel", "card_contacts_all", "checkins", "home_lat", "home_lon", "magnetic_declination", "official_alerts",
            "choices", "field_defaults"
        )
        private val HUB_HOUSEHOLD = setOf("household_name", "location", "climate", "target_days", "cash_target", "currency", "units")

        private fun folder(key: String) = if (key == "osm") "osm-v2" else key
        private fun json(s: String) = runCatching { JSONObject(s) }.getOrNull()
        private fun text(o: JSONObject, k: String) = if (o.isNull(k)) "" else o.optString(k).trim()
        private fun number(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()
        private fun extension(s: String) = s.lowercase().filter { it.isLetterOrDigit() }.take(8)

        /** Whether two records say the same. A field that is missing is the same as one that is empty, as the Hub fills in those. */
        internal fun same(a: JSONObject?, b: JSONObject?, dates: Boolean = true): Boolean {
            if (a == null || b == null) return false
            fun value(o: JSONObject, k: String): String = when (val v = o.opt(k)) {
                null, JSONObject.NULL, false -> ""
                true -> "1"
                is Number -> v.toDouble().let { if (it == 0.0) "" else it.toString() }
                else -> v.toString().trim().let { t -> if (t == "[]" || t == "{}" || t == "0") "" else t.toDoubleOrNull()?.toString() ?: t }
            }
            return (a.keys().asSequence() + b.keys().asSequence()).filter { it !in OWN }.toSet().all { k ->
                val x = value(a, k); val y = value(b, k)
                x == y || !dates && DATE.containsMatchIn(x) && DATE.containsMatchIn(y)
            }
        }
        private val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}")
    }
}
