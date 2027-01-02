package com.example.data.repository

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import com.example.data.local.ChatInfo
import com.example.data.local.ChatMessage
import com.example.data.local.MessageFile
import com.example.data.local.MessageStore
import com.example.data.local.MessagingSettings
import com.example.data.local.ReadyPhotos
import com.example.data.local.Sent
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import com.example.mesh.Mcmp
import com.example.mesh.McmpMessage
import com.example.mesh.McmpV3
import com.example.mesh.MeshAppData
import com.example.mesh.MeshContact
import com.example.mesh.MeshFile
import com.example.mesh.MeshFileReader
import com.example.mesh.MeshFiles
import com.example.mesh.MeshFormatException
import com.example.mesh.MeshIncoming
import com.example.mesh.MeshLink
import com.example.mesh.MeshProtocol
import com.example.mesh.MeshRefused
import com.example.mesh.MeshSession
import com.example.mesh.RadioAddress
import com.example.mesh.RadioPreset
import com.example.mesh.RadioPresets
import com.example.mesh.RadioTuning
import com.example.mesh.hex
import com.example.mesh.unhex
import com.example.nearby.NearBody
import com.example.packet.Aprs
import com.example.nearby.Parcel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.SecureRandom
import java.util.TreeSet

/** Someone in the family. [seen]: when the Hub last heard from them, 0 when never. [radio]: the public key of their radio. [call]: their call sign, once a handheld radio heard them. */
data class Person(val name: String, val seen: Long, val radio: String?, val radioName: String?, val call: String? = null)

data class RadioState(
    val status: Status = Status.OFF, val name: String = "", val model: String = "", val key: String = "", val battery: Int? = null,
    val error: String = "", val contacts: List<MeshContact> = emptyList(), val tuning: RadioTuning? = null
) {
    enum class Status { OFF, CONNECTING, ON, LOST }
}

data class HubMessaging(val reachable: Boolean = false, val error: String = "")

/**
 * Messages between the people of the family, and positions over the radio. Each message goes by the Hub, by a MeshCore radio, from phone to phone ([nearby]), by [bitchat], or by several of them, or by a handheld radio ([HandheldMessages]) when that is chosen; what arrives more than once
 * is one message, by its uid. Everything waits in [store] until it can go. A phone that has both passes on to the Hub what the family says over the radio.
 *
 * The Hub's side is `server/messages.mjs`.
 */
class Messenger internal constructor(
    context: Context,
    private val scope: CoroutineScope,
    private val api: ReadyApiClient,
    private val hub: HubVault.Hub,
    private val prefs: Choices,
    private val link: (RadioAddress) -> MeshLink,
    private val onNew: (chat: String, title: String, message: ChatMessage) -> Unit = { _, _, _ -> },
    /** A conversation was read on another device. */
    private val onRead: (chat: String) -> Unit = {},
    /** Between the pieces of a file in the channel, to leave room for others. */
    private val pieceEvery: Long = 4000L,
    /** Without news of a file, ask for its missing pieces. */
    private val askAfter: Long = 20_000L, private val relayAfter: LongRange = 5_000L..40_000L,
    /** Someone not heard for this long over the radio may have been out of range. */
    private val silence: Long = MeshRules.AWAY_S * 1000,
    /** See [BitchatMessages]. */
    bitAgain: Long = 30_000L,
    val store: MessageStore = MessageStore(context.applicationContext),
    handheldLink: (address: String) -> MeshLink = { throw IOException("No handheld radio") }, handheldPace: HandheldMessages.Pace = HandheldMessages.Pace()
) {
    /** What the user chose, kept in the app's preferences. */
    interface Choices {
        val settings: Flow<MessagingSettings>
        suspend fun get(): MessagingSettings
        suspend fun hasHub(): Boolean
        suspend fun setRadio(address: String, name: String)
    }

    private val app = context.applicationContext
    private val mcmp get() = Mcmp.get(app)

    val settings: Flow<MessagingSettings> = prefs.settings
    val chats: Flow<List<ChatInfo>> = store.changes.map { store.chats() }.flowOn(Dispatchers.IO)
    /** Parts of the list of conversations that the user closed. */
    val folded: Flow<Set<String>> = store.changes.map { store.folded() }.flowOn(Dispatchers.IO)
    suspend fun fold(part: String, closed: Boolean) = withContext(Dispatchers.IO) { store.setFolded(part, closed) }
    val people: Flow<List<Person>> = store.changes.map { everyone() }.flowOn(Dispatchers.IO)
    fun messages(chat: String, limit: Int = 500): Flow<List<ChatMessage>> = store.changes.map { store.list(chat, limit) }.flowOn(Dispatchers.IO)

    /** A conversation as it is shown: its messages, and the reactions to each. */
    fun conversation(chat: String, limit: Int = 500): Flow<Conversation> = store.changes.map { sort(chat, store.list(chat, limit)) }.flowOn(Dispatchers.IO)
    private fun sort(chat: String, all: List<ChatMessage>): Conversation {
        // Another MeshCore app knows a person by the name of their radio.
        val radios = directory().mapNotNull { p -> p.radioName?.let { MessageIds.personKey(p.name) to it } }.toMap()
        val own = store["self_name"]
        val mine = all.filter { it.mine }.mapTo(HashSet()) { it.from }
        return RichMessages.withReactions(all, Chats.direct(chat)) { name -> listOfNotNull(radios[MessageIds.personKey(name)], own.takeIf { name in mine }).filter { it != name } }
    }
    /** The message that [reaction] is about, when it is here. */
    fun reactedTo(reaction: ChatMessage): ChatMessage? {
        val c = sort(reaction.chat, store.list(reaction.chat, 500))
        val id = c.reactions.entries.find { (_, all) -> all.any { it.message.uid == reaction.uid } }?.key
        return c.messages.find { it.id == id }
    }

    private val _radio = MutableStateFlow(RadioState())
    val radio: StateFlow<RadioState> = _radio
    private val _hubState = MutableStateFlow(HubMessaging())
    val hubState: StateFlow<HubMessaging> = _hubState
    private val _progress = MutableStateFlow<Map<String, Pair<Int, Int>>>(emptyMap())
    /** Files on their way over the radio, by tag: pieces done and all. */
    val progress: StateFlow<Map<String, Pair<Int, Int>>> = _progress
    /** The conversation on screen: nothing needs to be announced for it. */
    @Volatile var open: String? = null
    /** Called when the radio has something to do, so that a phone that sleeps can finish it. */
    @Volatile var onBusy: () -> Unit = {}

    // ---------------- who is who ----------------

    private fun directory(): List<Person> = runCatching {
        val a = JSONArray(store["people"] ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Person(it.getString("name"), it.optLong("seen"), it.optString("radio").ifEmpty { null }, it.optString("radio_name").ifEmpty { null }) } }
    }.getOrDefault(emptyList())

    /** Also those only met by nearby phones, Bitchat or a handheld radio. */
    private fun everyone(): List<Person> {
        val calls = handheld.people()
        val all = directory()
        return (all + (near.names() + bitchat.names() + calls.map { it.first }).distinctBy(MessageIds::personKey).filter { n -> all.none { MessageIds.personKey(it.name) == MessageIds.personKey(n) } }.map { Person(it, 0, null, null) })
            .map { p -> calls.find { MessageIds.personKey(it.first) == MessageIds.personKey(p.name) }?.let { p.copy(call = it.second) } ?: p }
    }

    private fun saveDirectory(all: List<Person>) {
        val json = JSONArray(all.map { JSONObject().put("name", it.name).put("seen", it.seen).put("radio", it.radio.orEmpty()).put("radio_name", it.radioName.orEmpty()) }).toString()
        if (json != store["people"]) { store["people"] = json; knowPeople = true; meshWake.trySend(Unit) }
        for (p in all) p.radio?.let { store.merge(Chats.radio(it), Chats.person(p.name), p.name) }
    }

    private fun personWithRadio(key: String) = directory().find { it.radio == key }
    private fun personWithRadioName(name: String) = directory().find { it.radioName == name }

    /** Who a conversation is with. */
    fun titleOf(chat: String): String = when {
        chat == Chats.FAMILY -> "Family"
        chat == Chats.PUBLIC -> BitchatMessages.PUBLIC_TITLE
        chat.startsWith("p:") -> everyone().find { Chats.person(it.name) == chat }?.name
        chat.startsWith("m:") -> _radio.value.contacts.find { it.key == chat.drop(2) }?.name
        else -> null
    } ?: store.chats().find { it.chat == chat }?.title ?: chat.drop(2)

    // ---------------- the family's channel ----------------

    /** 32 hex digits. Whoever has it can read the family channel: never shown in a log or put in an export. */
    @Synchronized fun channelKey(): String = store["channel"] ?: ByteArray(16).also(SecureRandom()::nextBytes).hex().also { store["channel"] = it }
    val channelFromHub get() = store["channel_hub"] == "1"

    /** The key another phone shows. Not used while the Hub gives one. */
    fun typeChannelKey(typed: String): Boolean {
        val key = typed.lowercase().filterNot { it.isWhitespace() || it == '-' }
        if (!Regex("[0-9a-f]{32}").matches(key)) return false
        takeChannel(key)
        return true
    }

    private fun takeChannel(key: String) {
        if (!Regex("[0-9a-f]{32}").matches(key) || key == store["channel"]) return
        store["channel"]?.let { store["channel_old"] = it }
        store["channel"] = key
        near.keyChanged()
        bitchat.wake()
        joinChannel = true
        meshWake.trySend(Unit)
    }

    // ---------------- writing ----------------

    /** Every message of this phone has its own second: over the radio, the time tells them apart. */
    private fun newTime(): Long = synchronized(this) {
        maxOf(System.currentTimeMillis() / 1000, (store["last_time"]?.toLongOrNull() ?: 0) + 1).also { store["last_time"] = "$it" }
    }

    private suspend fun hasHub() = prefs.hasHub()

    private suspend fun put(chat: String, text: String, file: MessageFile?, route: Route) {
        val s = prefs.get().chosen
        val w = waysOf(chat, file, route, s)
        val time = newTime()
        store.add(
            ChatMessage(
                0, chat, MessageIds.uid(s.name, chat != Chats.FAMILY, time, file?.let { "file:${it.tag}" } ?: text), true, s.name, time, text, file,
                hub = if (w.hub) Sent.WAITING else Sent.NO, mesh = if (w.mesh) Sent.WAITING else Sent.NO, route = route.name, viaMesh = false, error = "", near = if (w.near) Sent.WAITING else Sent.NO, bit = if (w.bit) Sent.WAITING else Sent.NO,
                packet = if (w.packet) Sent.WAITING else Sent.NO
            ), titleOf(chat)
        )
        kick()
    }

    private class Ways(val hub: Boolean, val mesh: Boolean, val near: Boolean, val bit: Boolean, val packet: Boolean = false)
    /** What [route] means now. While family sharing is off, what goes by radio or nearby phones waits for it: [s] is what was chosen. */
    private suspend fun waysOf(chat: String, file: MessageFile?, route: Route, s: MessagingSettings): Ways {
        // By no other way as well: what the others get, they can also pass on.
        if (route == Route.PACKET || chat.startsWith(Chats.APRS)) return Ways(hub = false, mesh = false, near = false, bit = false, packet = true)
        if (Chats.onBitchat(chat)) return Ways(hub = false, mesh = false, near = false, bit = true)
        val byHub = Chats.onHub(chat) && route != Route.MESH && route != Route.NEARBY && route != Route.BITCHAT && hasHub()
        val byNear = nearFor(chat, route, s)
        val byBit = bitFor(chat, route, s) && (file == null || route == Route.BITCHAT || bitchat.carries(file))
        // Without the Hub, Auto also uses the radio. What only the radio cannot carry goes by nearby phones.
        val others = byNear || byBit
        val byMesh = (route == Route.MESH || route == Route.BOTH && (s.radio.isNotEmpty() || !byHub && !others) || !byHub && route != Route.NEARBY && route != Route.BITCHAT && (s.radio.isNotEmpty() || !others)) &&
            (file == null || !others || runCatching { small(file) }.isSuccess)
        return Ways(byHub, byMesh, byNear, byBit)
    }

    /**
     * Sends a message of this phone by another way than before. It stays the same message, so nobody has it twice. Where it waits or failed, it is taken back; what is out already stays out.
     */
    suspend fun sendBy(m: ChatMessage, route: Route): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(m.mine)
            if (route == Route.PACKET && m.file != null) throw IOException(HandheldMessages.NO_FILES)
            val s = prefs.get().chosen
            val w = waysOf(m.chat, m.file, route, s)
            if (m.file != null && w.mesh && !w.hub && !w.near && !w.bit) small(m.file) // says at once when it is too large
            if (m.file != null && route == Route.BITCHAT && !bitchat.carries(m.file)) throw IOException(BitchatMessages.TOO_LARGE)
            near.reroute(m.id) { store.setRoute(m.id, route.name, w.hub, w.mesh, w.near, w.bit, w.packet) }
            if (store.byId(m.id)?.mesh == Sent.NO) { files.remove(m.id); paused.remove(m.id) }
            tries.remove(m.id)
            kick()
        }.onFailure { if (it is CancellationException) throw it }
    }
    /** It did not work by radio. No matter when another way was chosen in the meantime. */
    private fun meshFailed(m: ChatMessage, error: String) {
        val now = store.byId(m.id) ?: return
        if (now.route in setOf(Route.HUB.name, Route.NEARBY.name, Route.BITCHAT.name, Route.PACKET.name)) { if (now.mesh != Sent.NO) store.setMesh(m.id, Sent.NO) } else store.setMesh(m.id, Sent.FAILED, error)
    }

    private fun nearFor(chat: String, route: Route, s: MessagingSettings) =
        Chats.onHub(chat) && (route == Route.NEARBY || route != Route.HUB && route != Route.MESH && route != Route.BITCHAT && route != Route.PACKET && (s.near || s.radio.isNotEmpty() && viaOthers(chat)))
    /** By itself only when it can reach someone: Bitchat has nobody else to carry it. */
    private fun bitFor(chat: String, route: Route, s: MessagingSettings) =
        Chats.onHub(chat) && (route == Route.BITCHAT || s.bitchat && (route == Route.BOTH || route == Route.AUTO) && bitchat.knows(chat))
    /** Someone without a radio that this phone knows of, but with a phone that can be written to: another radio near them brings it. */
    private fun viaOthers(chat: String) = chat != Chats.FAMILY && keyOf(chat) == null && near.names().any { Chats.person(it) == chat }

    suspend fun sendText(chat: String, text: String, route: Route, place: SharedPlace? = null) = withContext(Dispatchers.IO) {
        val at = place?.let(RichMessages::placeText)
        if (at != null && (Chats.onHub(chat) || Chats.onBitchat(chat))) { put(chat, listOf(text.trim().take(3800), at).filter { it.isNotEmpty() }.joinToString("\n"), null, route); return@withContext }
        if (chat.startsWith(Chats.APRS)) {
            // Other programs show the coordinates as they are.
            val all = listOfNotNull(Aprs.clean(text).trim().ifEmpty { null }, place?.let { p -> listOf(Aprs.clean(p.label).trim(), String.format(java.util.Locale.US, "%.5f, %.5f", p.lat, p.lon)).filter { it.isNotEmpty() }.joinToString(" ") }).joinToString(" ")
            for (p in MeshRules.split(all, Aprs.MAX_TEXT)) put(chat, p, null, Route.PACKET)
            return@withContext
        }
        // Other MeshCore apps cannot put a long text back together: it goes as several messages.
        val parts = if (Chats.onHub(chat) || Chats.onBitchat(chat)) listOf(text.trim().take(4000)) else MeshRules.split(text, 120)
        for (p in parts) if (p.isNotEmpty()) put(chat, p, null, route)
        // Those apps only know a place that is alone in its message.
        if (at != null) put(chat, at, null, route)
    }

    /** Between two people, only what the other one wrote. [emoji]: null to take the reaction back. */
    suspend fun react(m: ChatMessage, emoji: String?, route: Route) = withContext(Dispatchers.IO) { put(m.chat, RichMessages.reactionText(m, emoji, Chats.direct(m.chat)), null, route) }

    suspend fun sendFile(chat: String, uri: Uri, route: Route): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (route == Route.PACKET || chat.startsWith(Chats.APRS)) throw IOException(HandheldMessages.NO_FILES)
            val r = app.contentResolver
            val tag = ByteArray(4).also(SecureRandom()::nextBytes).hex()
            var name = r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
            // Some apps do not say what kind of file it is.
            var mime = r.getType(uri)?.takeIf { it != "application/octet-stream" }
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
            val picture = if (mime.startsWith("image/")) ReadyPhotos.load(r, uri, 1600) else null
            val bytes = if (picture != null) {
                name = name.substringBeforeLast('.') + ".jpg"; mime = "image/jpeg"
                ReadyPhotos.toJpeg(picture, 1600)
            } else readAtMost(r, uri, MAX_FILE)
            if (bytes.isEmpty()) throw IOException("That file is empty")
            store.file(tag).writeBytes(bytes)
            val f = MessageFile(name.take(120), mime, bytes.size.toLong(), tag, null, bytes.size.toLong())
            val byBit = Chats.onBitchat(chat) || route == Route.BITCHAT
            if (byBit && !bitchat.carries(f)) { store.file(tag).delete(); throw IOException(BitchatMessages.TOO_LARGE) }
            if (!byBit && !nearFor(chat, route, prefs.get().chosen) && !(bitFor(chat, route, prefs.get().chosen) && bitchat.carries(f)) && (route == Route.MESH || !Chats.onHub(chat) || !hasHub())) small(f) // says at once when it is too large
            put(chat, "", f, route)
        }.onFailure { if (it is CancellationException) throw it }
    }

    private fun readAtMost(r: ContentResolver, uri: Uri, max: Int): ByteArray = (r.openInputStream(uri) ?: throw IOException("Could not read that file")).use { input ->
        val out = ByteArrayOutputStream()
        val b = ByteArray(1 shl 16)
        while (true) { val n = input.read(b); if (n < 0) break; out.write(b, 0, n); if (out.size() > max) throw IOException("A file can be at most ${max / 1024 / 1024} MB") }
        out.toByteArray()
    }

    /** What goes over the radio: a small picture, or the file itself when it is small enough. The type and the bytes. */
    private fun small(f: MessageFile): Pair<String, ByteArray> {
        val saved = store.smallFile(f.tag)
        val source = store.file(f.tag)
        if (!f.mime.startsWith("image/")) return (f.mime to source.readBytes()).also { (mime, b) ->
            if (b.size > 200_000 || MeshFiles.pack(mcmp, mime, b).second.size > MeshFiles.MAX_BYTES) throw IOException("Too large for MeshCore, which can carry about 23 KB. It can go through the Hub.")
        }
        if (saved.isFile) return "image/webp" to saved.readBytes()
        val picture = BitmapFactory.decodeFile(source.path) ?: throw IOException("This picture cannot be read")
        return "image/webp" to shrink(picture).also { saved.writeBytes(it) }
    }

    /** Again, by the ways that have not worked. */
    suspend fun retry(m: ChatMessage) = withContext(Dispatchers.IO) {
        if (m.hub == Sent.FAILED) store.setHub(m.id, Sent.WAITING)
        if (m.mesh == Sent.FAILED) store.setMesh(m.id, Sent.WAITING)
        if (m.packet == Sent.FAILED || m.packet == Sent.ONCE && Sent.FAILED !in listOf(m.hub, m.mesh, m.near, m.bit)) store.setPacket(m.id, Sent.WAITING)
        if (m.near == Sent.FAILED) { store.setParcel(m.id, null); store.setNear(m.id, Sent.WAITING) }
        if (m.bit == Sent.FAILED) store.setBit(m.id, Sent.WAITING)
        kick()
    }

    /** From this phone only. */
    suspend fun delete(m: ChatMessage) = withContext(Dispatchers.IO) {
        // Else other radios would bring it back.
        if (m.chat == Chats.FAMILY) store["air_deleted"] = (deleted() + listOfNotNull(m.uid.take(8), m.file?.tag).map { it to m.time }).takeLast(200).joinToString("\n") { "${it.first} ${it.second}" }
        files.remove(m.id); paused.remove(m.id); store.delete(m) }
    suspend fun markRead(chat: String) = withContext(Dispatchers.IO) { val told = store.unreadByBit(chat); store.markRead(chat); bitchat.read(told); if (Chats.onHub(chat) && hubReads != null) hubWake.trySend(Unit) }
    suspend fun setCompress(chat: String, on: Boolean) = withContext(Dispatchers.IO) { store.setCompress(chat, titleOf(chat), on) }

    // ---------------- the Hub ----------------

    private val hubWake = Channel<Unit>(Channel.CONFLATED)
    private val meshWake = Channel<Unit>(Channel.CONFLATED)
    private val hubLock = Mutex()
    /** What the Hub was last told about this device. */
    @Volatile private var registered = ""
    /** How far this person read each conversation, as the Hub last said. Null while that is not known, and with a Hub before 1.72, which does not keep it. */
    @Volatile private var hubReads: Map<String, Long>? = null

    /** Something may be ready to go. */
    fun kick() { hubWake.trySend(Unit); meshWake.trySend(Unit); near.kick(); bitchat.wake(); handheld.kick() }

    private suspend fun ask(path: String, method: String = "GET", body: JSONObject? = null): JSONObject = hub.call { c ->
        api.request(c, hub::saveCookie, "/api$path", method, body = body?.toString()?.toRequestBody("application/json".toMediaType())) { JSONObject(it.body?.string().orEmpty().ifBlank { "{}" }) }
    }

    private suspend fun register(s: MessagingSettings) {
        val key = store["self_key"].orEmpty().takeIf { s.chosen.radio.isNotEmpty() }.orEmpty()
        val what = listOf(s.name, key, store["self_name"], s.deviceId).joinToString("|")
        if (what == registered) return
        val body = JSONObject().put("name", s.name).put("channel_key", channelKey())
        if (key.isNotEmpty()) body.put("mesh_key", key).put("mesh_name", store["self_name"].orEmpty())
        take(ask("/messages/devices/${s.deviceId}", "PUT", body))
        registered = what
    }

    private fun take(answer: JSONObject) {
        answer.optJSONObject("channel")?.optString("key")?.let { takeChannel(it); if (!channelFromHub) store["channel_hub"] = "1" }
        val rows = answer.optJSONArray("people") ?: return
        val now = System.currentTimeMillis()
        val known = directory()
        val fromHub = (0 until rows.length()).map { rows.getJSONObject(it) }.map { p ->
            val name = p.getString("name")
            val old = known.find { MessageIds.personKey(it.name) == MessageIds.personKey(name) }
            fun s(k: String) = if (p.isNull(k)) null else p.optString(k).ifEmpty { null }
            // To the minute, so that the list is not written again at every look.
            Person(name, (now - p.optLong("ago") * 1000) / 60_000 * 60_000, s("radio") ?: old?.radio, s("radio_name") ?: old?.radioName)
        }
        saveDirectory(fromHub + known.filter { k -> k.radio != null && fromHub.none { MessageIds.personKey(it.name) == MessageIds.personKey(k.name) } })
    }

    private suspend fun failed(e: Exception): Boolean {
        val api = e as? ReadyApiException
        val down = api == null || api.isNetworkError || api.statusCode !in 400..499 || api.statusCode in setOf(401, 403, 404, 429)
        if (down) _hubState.value = HubMessaging(
            false, when {
                !hasHub() -> ""
                api?.statusCode == 404 -> "Update your Hub to version 1.67 or later to send messages through it."
                api?.statusCode == 401 || api?.statusCode == 403 -> "Your Hub wants you to sign in again (Settings → Server)."
                else -> "Your Hub is out of reach."
            }
        )
        return down
    }

    /** Takes what is new on the Hub. */
    suspend fun refresh(): Result<Unit> = withContext(Dispatchers.IO) {
        val s = prefs.get()
        if (!s.ready || !hasHub()) return@withContext Result.success(Unit)
        try {
            hubLock.withLock {
                val first = store["rev"] == null
                val arrived = mutableListOf<() -> Unit>()
                try {
                    do {
                        register(s)
                        val r = try { ask("/messages?device=${s.deviceId}&after=${store["rev"] ?: "0"}") } catch (e: ReadyApiException) {
                            // The Hub was reset: it does not know this phone any more.
                            if (e.statusCode != 409) throw e
                            registered = ""; register(s)
                            ask("/messages?device=${s.deviceId}&after=${store["rev"] ?: "0"}")
                        }
                        take(r)
                        val rows = r.getJSONArray("messages")
                        for (i in 0 until rows.length()) fromHub(rows.getJSONObject(i), s)?.let { if (!first) arrived += it }
                        if (rows.length() > 0) near.kick()
                        if (store["rev"] != r.optString("rev")) store["rev"] = r.optString("rev")
                        if (!r.optBoolean("more")) hubReads = r.optJSONObject("reads")?.let { o -> o.keys().asSequence().associateWith { o.optLong(it) } }
                    } while (r.optBoolean("more"))
                    // On a new phone, unread is what the other devices of this person have not read. Without any that tell, nothing is news.
                    if (first && hubReads.isNullOrEmpty()) store.markAllRead()
                    hubReads?.forEach { (chat, rev) -> if (store.readOnHub(chat, rev) && store.chats().find { it.chat == chat }?.unread == 0) onRead(chat) }
                } finally {
                    // After what was read elsewhere is known. Also when the rest did not come: these are not told again.
                    arrived.forEach { it() }
                }
                tellRead(s)
                if (!_hubState.value.reachable) { _hubState.value = HubMessaging(true); kick() }
            }
            Result.success(Unit)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { failed(e); Result.failure(e) }
    }

    /** Whether an event of the Hub's stream is about this person: others also read messages. */
    suspend fun concerns(event: String): Boolean =
        runCatching { JSONObject(event).optString("reader") }.getOrDefault("").let { it.isEmpty() || it == MessageIds.personKey(prefs.get().name) }

    /** Tells the Hub what was read here, for the other devices of this person. */
    private suspend fun tellRead(s: MessagingSettings) {
        val known = hubReads ?: return
        val news = store.readUpTo().filter { (chat, rev) -> rev > (known[chat] ?: 0) }
        if (news.isEmpty()) return
        try {
            ask("/messages/read", "POST", JSONObject().put("device", s.deviceId).put("reads", JSONObject(news)))
            hubReads = known + news
        } catch (e: ReadyApiException) { if (e.isNetworkError) throw e } // A no is not worth more: it is told again with the next messages.
    }

    /** Gives how to announce it, when it is new and from someone else. */
    private fun fromHub(m: JSONObject, s: MessagingSettings): (() -> Unit)? {
        val from = m.getString("from")
        val to = if (m.isNull("to")) null else m.getString("to")
        val mine = MessageIds.personKey(from) == MessageIds.personKey(s.name)
        val chat = if (to == null) Chats.FAMILY else Chats.person(if (mine) to else from)
        val uid = m.getString("uid")
        val f = m.optJSONObject("file")
        val old = store.find(chat, uid, mine)
        if (old == null) {
            val tag = f?.optString("tag").orEmpty()
            if (f != null && !MessageStore.TAG.matches(tag)) return null
            val new = ChatMessage(
                0, chat, uid, mine, from, m.getLong("time"), m.optString("text"),
                f?.let { MessageFile(it.getString("name"), it.getString("mime"), it.getLong("size"), tag, it.getString("id"), 0) },
                Sent.CONFIRMED, Sent.NO, "", m.optString("via") == "mesh", ""
            )
            val id = store.add(new, if (chat == Chats.FAMILY) "Family" else if (mine) to!! else from) ?: return null
            store.setHubRev(chat, uid, mine, m.getLong("rev"))
            if (f != null && f.getLong("size") <= EAGER) scope.launch { fetch(id) }
            if (!mine) return { if (store.isUnread(id)) onNew(chat, titleOf(chat), new.copy(id = id)) }
        } else {
            store.setHubRev(chat, uid, mine, m.getLong("rev"))
            if (old.hub != Sent.CONFIRMED) store.setHub(old.id, Sent.CONFIRMED)
            // The Hub has a better copy than the one that came over the radio.
            if (f != null && old.file != null && !mine && f.getLong("size") > old.file.have) {
                store.setFile(old.id, f.getString("name"), f.getString("mime"), f.getLong("size"), f.getString("id"), old.file.have)
                if (f.getLong("size") <= EAGER) scope.launch { fetch(old.id) }
            }
        }
        return null
    }

    private val fetching = Mutex()
    /** Has the Hub's copy of a file on this phone. */
    suspend fun fetch(id: Long): Result<Unit> = withContext(Dispatchers.IO) {
        fetching.withLock {
            runCatching {
                val m = store.byId(id) ?: return@runCatching
                val f = m.file ?: return@runCatching
                val from = f.hubId ?: return@runCatching
                if (f.have >= f.size) return@runCatching
                hub.call { c -> api.downloadFile(c, hub::saveCookie, "/api/messages/files/$from", store.file(f.tag)) }
                store.setFile(id, f.name, f.mime, f.size, from, store.file(f.tag).length())
                near.kick()
            }.onFailure { if (it is CancellationException) throw it }
        }
    }

    private suspend fun sendToHub() {
        val s = prefs.get()
        if (!s.ready || !hasHub()) return
        // Also without a message: the radio's key may be news.
        val waiting = store.waitingForHub()
        try {
            register(s)
            for (m in waiting) {
                // Another way may have been chosen since.
                fun waits() = store.byId(m.id)?.hub == Sent.WAITING
                if (!waits()) continue
                if (m.file != null && !store.file(m.file.tag).isFile) { store.setHub(m.id, Sent.FAILED, "The file is no longer on this phone"); continue }
                try {
                    post(m, s)
                } catch (e: ReadyApiException) {
                    if (e.statusCode == 409) { registered = ""; register(s); post(m, s) }
                    else if (failed(e)) throw e
                    else { if (waits()) store.setHub(m.id, Sent.FAILED, e.message.orEmpty()); continue }
                }
                store.setHub(m.id, Sent.CONFIRMED)
                if (m.mine && radioOn() && away(m.chat) && store.byId(m.id)?.let { it.route == Route.AUTO.name && it.mesh == Sent.NO } == true) store.setMesh(m.id, Sent.WAITING)
            }
            for (p in toRelay.values.toList()) {
                val path = "/people/mesh-${MessageIds.hash(MessageIds.personKey(p.name))}"
                if (p.at == 0L) ask(path, "DELETE")
                else ask(path, "PUT", JSONObject().put("name", p.name).put("lat", p.lat).put("lon", p.lon).put("age", ((System.currentTimeMillis() - p.at) / 1000).coerceAtLeast(0)).apply { p.acc?.let { put("acc", it) } })
                toRelay.remove(MessageIds.personKey(p.name), p)
            }
            tellRead(s)
            _hubState.value = HubMessaging(true)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // An answer that says no to a position will say so again.
            if (!failed(e)) toRelay.clear()
            // The radio takes over what may go that way.
            if (radioOn()) for (m in store.waitingForHub()) if (m.mine && m.route == Route.AUTO.name && m.mesh == Sent.NO && onAir(m.chat)) store.setMesh(m.id, Sent.WAITING)
        }
        meshWake.trySend(Unit)
    }

    private suspend fun post(m: ChatMessage, s: MessagingSettings) {
        val body = JSONObject().put("device", s.deviceId).put("time", m.time).put("text", m.text)
        if (m.chat != Chats.FAMILY) body.put("to", titleOf(m.chat))
        if (!m.mine) body.put("from", m.from).put("via", if (m.viaNear) "nearby" else if (m.viaBit) "bitchat" else if (m.viaPacket) "handheld" else "mesh")
        m.file?.let { f ->
            val bytes = store.file(f.tag).readBytes()
            val up = hub.call { c -> api.uploadFile(c, hub::saveCookie, "/api/messages/files?name=${java.net.URLEncoder.encode(f.name, "UTF-8").replace("+", "%20")}", bytes, f.mime, f.name) }
            body.put("file", up.getString("id")).put("file_tag", f.tag)
        }
        ask("/messages", "POST", body)
    }

    private fun away(chat: String): Boolean {
        val now = System.currentTimeMillis()
        val me = _radio.value.key
        return MeshRules.someoneAway(directory().filter { it.radio != null && it.radio != me && (chat == Chats.FAMILY || Chats.person(it.name) == chat) }.map { if (it.seen == 0L) MeshRules.AWAY_S else (now - it.seen) / 1000 })
    }
    private fun onAir(chat: String) = chat == Chats.FAMILY || keyOf(chat) != null
    private fun keyOf(chat: String): String? = if (chat.startsWith("m:")) chat.drop(2) else directory().find { Chats.person(it.name) == chat }?.radio

    /** Lets go of the Hub: called when it is disconnected. */
    suspend fun forgetHub(tell: Boolean) = withContext(Dispatchers.IO) {
        val s = prefs.get()
        if (tell && s.deviceId.isNotEmpty()) withTimeoutOrNull(4000) { runCatching { ask("/messages/devices/${s.deviceId}", "DELETE") } }
        store["rev"] = null
        store["channel_hub"] = null
        registered = ""
        hubReads = null
        store.forgetHub()
        saveDirectory(directory().map { it.copy(seen = 0) }.filter { it.radio != null })
        _hubState.value = HubMessaging()
    }

    // ---------------- the radio ----------------

    @Volatile private var session: MeshSession? = null
    @Volatile private var slot = 0
    @Volatile private var joinChannel = false
    private fun radioOn() = session != null

    /** Stays connected to the chosen radio, for as long as there is one. */
    suspend fun runRadio(retryMillis: Long = 5000L) = withContext(Dispatchers.IO) {
        var wait = retryMillis
        try {
            while (true) {
                val s = prefs.get()
                val address = RadioAddress.parse(s.radio) ?: break
                _radio.value = RadioState(RadioState.Status.CONNECTING, name = s.radioName, error = _radio.value.error)
                val started = System.currentTimeMillis()
                val error = try { stay(address); "" } catch (e: CancellationException) { throw e } catch (e: SecurityException) {
                    "Android does not let Ready use Bluetooth. Allow \"Nearby devices\"."
                } catch (e: Exception) { e.message ?: "The connection was lost" } finally { session = null; _progress.value = emptyMap() }
                _radio.value = RadioState(RadioState.Status.LOST, name = _radio.value.name, error = error)
                wait = if (System.currentTimeMillis() - started > 60_000) retryMillis else (wait * 2).coerceAtMost(120_000)
                withTimeoutOrNull(wait) { reconnect.receive() }?.let { wait = retryMillis }
            }
        } finally { session = null; _radio.value = RadioState() }
    }

    private val reconnect = Channel<Unit>(Channel.CONFLATED)
    fun reconnectNow() { reconnect.trySend(Unit) }

    private suspend fun stay(address: RadioAddress) {
        lateinit var s: MeshSession
        val reader = MeshFileReader { mcmp }
        s = MeshSession(link(address)) { m -> receive(s, m, reader) }
        coroutineScope {
            val run = launch {
                s.run {
                    val name = prefs.get().name
                    store["self_key"] = s.self.key; store["self_name"] = s.self.name
                    prefs.setRadio(address.toString(), s.self.name)
                    joinChannel = false; knowPeople = true
                    val problem = join(s)
                    session = s
                    _radio.value = RadioState(RadioState.Status.ON, s.self.name, s.device.model, s.self.key, s.battery.value, error = problem, contacts = s.contacts.value.values.toList(), tuning = s.tuning)
                    if (name.isNotBlank()) hello(always = false)
                    kick()
                    launch { s.contacts.collect { c -> _radio.value = _radio.value.copy(contacts = c.values.toList()) } }
                    launch { s.battery.collect { b -> _radio.value = _radio.value.copy(battery = b) } }
                    launch { roll.connected(); near.carryAll(); sendOverRadio(s, reader) }
                }
            }
            run.join()
        }
    }

    /** Puts the family channel in the radio. What went wrong, or nothing: everything else still works then. */
    private suspend fun join(s: MeshSession): String = try {
        slot = s.channel(CHANNEL_NAME, channelKey().unhex(), store["channel_old"]?.unhex()); ""
    } catch (e: IOException) { slot = -1; e.message.orEmpty() }

    // What waits for the air besides the messages in the store.
    @Volatile private var helloDue = false
    @Volatile private var helloAt = 0L
    @Volatile private var helloSoon = 0L
    @Volatile private var knowPeople = false

    private fun helloKey(key: String, radioName: String) = "$key/${channelKey().hashCode()}/${radioName.hashCode()}"

    /** Tells the family which radio is this person's. Not more than twice a day by itself. */
    private fun hello(always: Boolean) {
        val said = store["hello"]?.split("|")
        val what = helloKey(_radio.value.key, _radio.value.name)
        if (!always && said?.firstOrNull() == what && System.currentTimeMillis() - (said.getOrNull(1)?.toLongOrNull() ?: 0) < 12 * 3600_000L) return
        helloDue = true
        meshWake.trySend(Unit)
    }

    /** Has other radios know this one, for whoever is not in the family channel yet. */
    suspend fun announce(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { (session ?: throw IOException("The radio is not connected")).advertise(); hello(always = true) }.onFailure { if (it is CancellationException) throw it }
    }

    val radioPresets: Flow<List<RadioPreset>> = store.changes.map { store.radioPresets() }.distinctUntilChanged().flowOn(Dispatchers.IO)
    suspend fun saveRadioPreset(p: RadioPreset) = withContext(Dispatchers.IO) { store.saveRadioPreset(p) }
    suspend fun deleteRadioPreset(name: String) = withContext(Dispatchers.IO) { store.deleteRadioPreset(name) }

    /** Changes the radio's settings. Those it had are kept as a preset when they are not one yet, as the way back. */
    suspend fun tune(t: RadioTuning): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val s = session ?: throw IOException("The radio is not connected")
            val before = s.tuning
            s.tune(t)
            if (before != t && (RadioPresets.OFF_GRID + store.radioPresets()).none { it.tuning == before && it.name != BEFORE }) store.saveRadioPreset(RadioPreset(BEFORE, before))
            _radio.value = _radio.value.copy(tuning = s.tuning)
            // Others are within reach now.
            roll.connected()
            hello(always = true)
        }.onFailure { if (it is CancellationException) throw it }
    }

    private class OutFile(val pieces: List<ByteArray>, val left: TreeSet<Int>, val total: Int)
    private val files = java.util.concurrent.ConcurrentHashMap<Long, OutFile>()

    private suspend fun sendOverRadio(s: MeshSession, reader: MeshFileReader) {
        var pieceAt = 0L
        while (true) {
            if (joinChannel) { joinChannel = false; _radio.value = _radio.value.copy(error = join(s)); hello(always = true) }
            // A radio drops direct messages from radios it does not know.
            if (knowPeople) { knowPeople = false; for (p in directory()) if (p.radio != null && p.radio != s.self.key) runCatchingRadio { s.addPerson(p.radio, p.name) } }
            if (helloDue) {
                helloDue = false
                val name = prefs.get().name
                if (name.isNotBlank()) {
                    toFamily(s, MeshFiles.hello(name, s.self.key, s.self.name))
                    helloAt = System.currentTimeMillis()
                    store["hello"] = "${helloKey(s.self.key, s.self.name)}|$helloAt"
                }
            }
            if (helloSoon != 0L && System.currentTimeMillis() >= helloSoon) { helloSoon = 0; hello(always = true); continue }
            if (store["pos_stop"] != null) { toFamily(s, MeshFiles.stopped(store["pos_stop"]?.takeIf { it != "1" } ?: prefs.get().name)); store["pos_stop"] = null }
            positionDue?.let { due ->
                positionDue = null
                sendFamilyText(s, due, System.currentTimeMillis() / 1000)
                store["pos_sent"] = "1"
            }
            if (slot >= 0) {
                air.stopped()?.let { name -> toFamily(s, MeshFiles.stopped(name)) }
                val byHub = hasHub() && _hubState.value.reachable && !away(Chats.FAMILY)
                if (roll.isDue(alone = !byHub)) { sayWhatIsHere(s); continue }
                air.next()?.let { r ->
                    // The Hub reaches everyone, as for this phone's own.
                    val m = r.uid?.let { store.find(Chats.FAMILY, it, false) }
                    if (!byHub || r.again || r.uid != null && m?.hub != Sent.CONFIRMED) {
                        // Too long for one packet: in pieces.
                        if (sendFamilyText(s, r.text, r.time, r.from) == false && m != null) air.load(AirRelay.Load(AirRelay.Kind.FILE, m.uid, m.uid.take(8), r.text.length, m.time, m.from, message = m.id, again = r.again))
                        else air.sent(r)
                    }
                }
            }
            val waiting = store.waitingForMesh()
            if (waiting.isNotEmpty()) onBusy()
            val text = waiting.firstOrNull { it.file == null && files[it.id] == null }
            if (text != null) { sendMessage(s, text); continue }

            if (slot >= 0 && waiting.isEmpty() && loads.values.none { it.left.isNotEmpty() } && files.values.none { it.left.isNotEmpty() }) takeLoad(s)
            // Pieces that were asked for again come from files sent before.
            val next = waiting.firstOrNull()?.also { prepare(s, it) } ?: files.entries.firstOrNull { it.value.left.isNotEmpty() }?.let { store.byId(it.key) }
            val pause = pieceEvery - (System.currentTimeMillis() - pieceAt)
            val load = loads.values.filter { it.left.isNotEmpty() }.minByOrNull { it.left.size }
            // The shorter first.
            if (load != null && pause <= 0 && load.left.size <= (next?.let { files[it.id]?.left?.size } ?: Int.MAX_VALUE)) {
                toFamily(s, load.pieces[load.left.first()])
                load.left.remove(load.left.first())
                pieceAt = System.currentTimeMillis()
                continue
            }
            if (next != null && files[next.id]?.left?.isNotEmpty() == true && (pause <= 0 || !toChannel(next.chat))) {
                sendPiece(s, next)
                pieceAt = System.currentTimeMillis()
                continue
            }
            for ((from, request) in reader.toAsk(System.currentTimeMillis(), askAfter + (0..askAfter / 2).random())) {
                if (from == Chats.FAMILY || from == MeshFileReader.PARCELS) toFamily(s, request) else runCatchingRadio { s.sendDirect(from, MeshFiles.text(request), newTime()) }
            }
            showProgress(reader)
            val idle = if (helloSoon == 0L) 5000L else (helloSoon - System.currentTimeMillis()).coerceIn(50, 5000)
            withTimeoutOrNull(if (next != null || load != null) pause.coerceIn(50, 5000) else roll.wait(air.wait(idle))) { meshWake.receive() }
        }
    }

    /** Parcels on the air or lately there, by the id of their pieces. */
    private val loads = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, OutFile>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OutFile>?) = size > 8
    })

    /** Cuts the next thing that is to be passed on, unless it is not needed any more. */
    private suspend fun takeLoad(s: MeshSession) {
        val l = air.dueLoad() ?: return
        val wait = delayOf(l)
        if (wait == null) { air.drop(l); return }
        if (wait > 0) { air.later(l, wait); return }
        try {
            val pieces = if (l.kind == AirRelay.Kind.FILE) {
                val m = store.byId(l.message) ?: throw IOException("Deleted")
                MeshFiles.cut(mcmp, meshFile(m, m.from), roomInFamily(s)).also { files[m.id] = OutFile(it, TreeSet(it.indices.toList()), it.size) }
            } else MeshFiles.cutParcel(l.piece, near.nearby.parcels.file(l.key).readBytes(), roomInFamily(s)).also { loads[l.piece] = OutFile(it, TreeSet(it.indices.toList()), it.size) }
            onBusy()
            air.sent(l)
        } catch (e: IllegalArgumentException) { air.drop(l) } catch (e: IOException) { air.drop(l) }
    }

    /** 0 to send it now, null for never, or in how many milliseconds to look again. */
    private suspend fun delayOf(l: AirRelay.Load): Long? {
        val now = System.currentTimeMillis()
        val hub = hasHub() && _hubState.value.reachable
        val seen = directory().associate { MessageIds.personKey(it.name) to it.seen }
        fun seen(name: String?) = name?.let { seen[MessageIds.personKey(it)] } ?: 0
        fun lately(name: String?) = now - seen(name) < MeshRules.AWAY_S * 1000
        return when (l.kind) {
            AirRelay.Kind.FILE -> if (!l.again && hub && !away(Chats.FAMILY) && store.byId(l.message)?.hub == Sent.CONFIRMED) null else 0
            AirRelay.Kind.GOT -> 0
            AirRelay.Kind.HELLO -> if (!near.isLastHello(l.phone, l.key) || air.helloSaid(l.phone, l.from)) null else if (hub && !away(Chats.FAMILY) && lately(l.from)) 10 * 60_000L else 0
            AirRelay.Kind.BOX -> {
                val names = l.to.map { near.nameOf(it) }
                val mine = near.isThis(l.phone)
                when {
                    // They have it, or will have it at once, without the radio.
                    near.nearby.peers.value.any { it.dev in l.to } || names.any { n -> n != null && now - (metNear[MessageIds.personKey(n)] ?: 0) < 10 * 60_000L } -> null
                    !hub || !names.all(::lately) -> 0
                    // The Hub heard from its writer since, and so has it. The times are to the minute.
                    mine || seen(l.from) + 59_000 >= l.time * 1000 -> null
                    lately(l.from) && now < (l.time + 180) * 1000 -> 60_000L
                    else -> 0
                }
            }
        }
    }
    /** Who confirmed something by nearby phones, and when: they are within reach of those. */
    private val metNear = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val forNear: NearbyMessages.Air = object : NearbyMessages.Air {
        override val on get() = radioOn()
        override suspend fun without(m: ChatMessage) = m.route == Route.NEARBY.name || prefs.get().chosen.radio.isNotEmpty() && keyOf(m.chat) != null
        override fun small(f: MessageFile) = runCatching { this@Messenger.small(f) }.getOrNull()
        override fun withdraw(id: String) { air.heard(id); loads.remove(id.take(8)) }
        override fun met(name: String) { metNear[MessageIds.personKey(name)] = System.currentTimeMillis() }
        override suspend fun carry(p: NearbyMessages.Carried) {
            if (!radioOn() || p.size > MeshFiles.MAX_BYTES) return
            air.load(loadOf(p) ?: return)
            meshWake.trySend(Unit)
        }
    }
    /** Null when it is not for the radio. */
    private fun loadOf(p: NearbyMessages.Carried, again: Boolean = false): AirRelay.Load? {
            val b = p.body
            val piece = p.id.take(8)
            return (when (b) {
                is NearBody.Hello -> if (air.helloSaid(b.dev, b.name)) null else AirRelay.Load(AirRelay.Kind.HELLO, p.id, piece, p.size, p.created, b.name, b.dev)
                is NearBody.Box -> if (!b.radio || b.to.all(near::isThis)) null else AirRelay.Load(AirRelay.Kind.BOX, p.id, piece, p.size, p.created, b.name, b.dev, b.to, again = again)
                is NearBody.Got -> if (!air.hadBox(near.phonesOf(b.by))) null else AirRelay.Load(AirRelay.Kind.GOT, p.id, piece, p.size, p.created, b.by, again = again)
                else -> null
            })
    }

    // ---------------- what was missed ----------------

    private val roll = RollCall(relayAfter, silence)
    private fun deleted() = store["air_deleted"]?.split("\n").orEmpty().mapNotNull { l -> l.split(" ").takeIf { it.size == 2 }?.let { (id, t) -> t.toLongOrNull()?.let { id to it } } }
    private fun sealedSince(time: Long) = near.carried(time).filter { it.body is NearBody.Got || it.body is NearBody.Box && it.body.radio }

    /** Says which messages of the last day are here. Whoever has more sends it: [compare]. */
    private suspend fun sayWhatIsHere(s: MeshSession) {
        roll.said()
        val name = prefs.get().name
        if (name.isBlank()) return
        val since = System.currentTimeMillis() / 1000 - AirRelay.FRESH_S
        val all = store.familySince(since).map { it.uid.take(8) to it.time } + deleted().filter { it.second > since } + sealedSince(since).map { it.id.take(8) to it.created }
        toFamily(s, MeshFiles.have(name, since, all.sortedByDescending { it.second }, roomInFamily(s)))
    }

    /** When each was last sent because someone lacked it. */
    private val answered = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun compare(p: MeshFiles.Packet.Have) {
        val theirs = p.ids.toSet()
        val from = maxOf(p.since - 60, System.currentTimeMillis() / 1000 - 2 * AirRelay.FRESH_S)
        val messages = store.familySince(from)
        val parcels = sealedSince(from)
        val here = messages.map { it.uid.take(8) } + parcels.map { it.id.take(8) } + deleted().map { it.first }
        val now = System.currentTimeMillis()
        // Their day may have started a little later than this list was made.
        val since = maxOf(p.since, now / 1000 - AirRelay.FRESH_S + 600)
        answered.values.removeAll { now - it > silence / 10 }
        var n = 0
        fun first(id: String) = answered.putIfAbsent(id, now) == null
        for (m in messages) {
            // Only what went by radio, or was to: not what someone sent through the Hub alone.
            if (m.uid.take(8) in theirs || m.time <= since || if (m.mine) m.mesh != Sent.SENT else !m.viaMesh && !m.viaNear && !m.viaBit && !m.viaPacket) continue
            n++
            if (!first(m.uid)) continue
            if (m.file == null) air.message(m.uid, m.from, m.text, m.time, again = true, after = n * pieceEvery)
            else air.load(AirRelay.Load(AirRelay.Kind.FILE, m.uid, m.file.tag, minOf(m.file.have, 5000).toInt(), m.time, m.from, message = m.id, again = true))
        }
        for (c in parcels) {
            if (c.id.take(8) in theirs || c.created <= since) continue
            val b = c.body
            // Its receiver confirmed something since, so has this one too.
            if (b is NearBody.Box && b.to.map(near::nameOf).let { to -> parcels.any { g -> g.body is NearBody.Got && g.created >= c.created && to.any { it != null && MessageIds.personKey(it) == MessageIds.personKey(g.body.by) } } }) continue
            val l = loadOf(c, again = true) ?: continue
            n++
            if (first(c.id)) air.load(l)
        }
        when {
            theirs.any { it !in here } -> { roll.heard(p.name); roll.lacking() }
            n > 0 -> roll.heard(p.name)
            else -> roll.same(p.name)
        }
        heardIn(Chats.person(p.name))
        meshWake.trySend(Unit)
    }

    private fun heardFrom(name: String) { if (name.isNotBlank()) { roll.heard(name); heardIn(Chats.person(name)) } }
    /** Tries and the last one, by message. */
    private val tries = java.util.concurrent.ConcurrentHashMap<Long, Pair<Int, Long>>()
    /** Their radio is within range: what it did not confirm goes again. Each time after a longer wait, as it may have been someone who passed on their words. */
    private fun heardIn(chat: String) {
        val now = System.currentTimeMillis()
        for (m in store.unconfirmed(chat, UNCONFIRMED, now / 1000 - AirRelay.FRESH_S)) {
            val (n, last) = tries[m.id] ?: (0 to 0L)
            if (now - last < n * silence / 3) continue
            tries[m.id] = n + 1 to now
            store.setMesh(m.id, Sent.WAITING)
            meshWake.trySend(Unit)
        }
    }

    private suspend fun <T> runCatchingRadio(f: suspend () -> T): T? = try { f() } catch (e: MeshRefused) { null }
    private fun toChannel(chat: String) = chat == Chats.FAMILY || chat.startsWith("c:")

    private fun slotOf(s: MeshSession, chat: String): Int? =
        if (chat == Chats.FAMILY) slot.takeIf { it >= 0 } else s.channels.find { it.key.hex() == chat.drop(2) }?.index

    /** The most bytes of text that fit in a channel, where the radio puts its own name in front. */
    private fun channelRoom(s: MeshSession) = MeshProtocol.MAX_TEXT - s.self.name.toByteArray().size - 2

    /** Something for Ready only, in the family channel. */
    private suspend fun toFamily(s: MeshSession, data: ByteArray, to: Int = slot) {
        if (to < 0) return
        if (s.takesData) try { s.sendChannelData(to, MeshAppData.READY, data); return } catch (e: MeshRefused) { if (s.takesData) return }
        val t = MeshFiles.text(data)
        if (t.length <= channelRoom(s)) runCatchingRadio { s.sendChannelText(to, t, newTime()) }
    }

    /** False when it does not fit in one message. */
    private suspend fun sendChannelMessage(s: MeshSession, to: Int, text: String, time: Long, of: String? = null): Boolean {
        val name = of ?: prefs.get().name
        if (s.takesData) {
            val e = MeshAppData.envelope(name, MeshAppData.MCMP3, McmpV3.body(mcmp, McmpMessage(text, time)))
            if (e.size <= MeshProtocol.MAX_CHANNEL_DATA) try { s.sendChannelData(to, MeshAppData.MCO, e); return true } catch (e: MeshRefused) { if (s.takesData) throw e }
        }
        val t = McmpV3.text(mcmp, McmpMessage(text, time, name.takeIf { it != s.self.name }))
        if (t.toByteArray().size > channelRoom(s)) return false
        s.sendChannelText(to, t, time)
        return true
    }

    private suspend fun sendFamilyText(s: MeshSession, text: String, time: Long, of: String? = null): Boolean? = if (slot >= 0) runCatchingRadio { sendChannelMessage(s, slot, text, time, of) } else null

    private suspend fun sendMessage(s: MeshSession, m: ChatMessage) {
        // The Hub delivered it while the radio was away.
        if (m.route == Route.AUTO.name && (m.hub == Sent.CONFIRMED && !away(m.chat) || m.near == Sent.CONFIRMED || m.bit == Sent.CONFIRMED && Chats.direct(m.chat))) { store.setMesh(m.id, Sent.NO); return }
        // Other MeshCore apps only see a reaction that is not compressed.
        val pack = store.compress(m.chat) && (Chats.onHub(m.chat) || !RichMessages.isReaction(m))
        val plain = m.text.toByteArray().size
        try {
            if (toChannel(m.chat)) {
                val to = slotOf(s, m.chat) ?: run { meshFailed(m, NO_CHANNEL); return }
                val done = if (pack) sendChannelMessage(s, to, m.text, m.time) || (m.chat != Chats.FAMILY && plain <= channelRoom(s)).also { if (it) s.sendChannelText(to, m.text, m.time) }
                else (plain <= channelRoom(s)).also { if (it) s.sendChannelText(to, m.text, m.time) }
                if (done) { store.setMesh(m.id, Sent.SENT); return }
            } else {
                val key = keyOf(m.chat)
                if (key == null) { noRadio(m); return }
                s.addPerson(key, titleOf(m.chat))
                val packed = McmpV3.text(mcmp, McmpMessage(m.text, m.time))
                val t = if (pack && packed.toByteArray().size <= MeshProtocol.MAX_TEXT) packed else m.text.takeIf { (!pack || !Chats.onHub(m.chat)) && plain <= MeshProtocol.MAX_TEXT }
                if (t != null) {
                    val ok = s.sendDirect(key, t, m.time) { store.setMesh(m.id, Sent.SENT) }
                    if (ok) store.setMesh(m.id, Sent.CONFIRMED) else meshFailed(m, UNCONFIRMED)
                    return
                }
            }
            if (!Chats.onHub(m.chat)) { meshFailed(m, "Too long for MeshCore"); return }
            prepare(s, m)
        } catch (e: MeshRefused) { meshFailed(m, e.message.orEmpty()) }
    }

    /** They have no radio of their own. What nearby phones carry reaches them by another one ([takeLoad]). */
    private fun noRadio(m: ChatMessage) { if (m.near != Sent.NO || m.bit != Sent.NO) store.setMesh(m.id, Sent.NO) else meshFailed(m, "${titleOf(m.chat)} has no MeshCore radio that this phone knows.") }

    private fun roomInFamily(s: MeshSession) = if (s.takesData) MeshProtocol.MAX_CHANNEL_DATA else MeshFiles.textRoom(channelRoom(s))
    private fun meshFile(m: ChatMessage, name: String) = if (m.file == null) MeshFile(m.uid.take(8), m.time, name, "", MeshFiles.LONG_TEXT, m.text.toByteArray())
        else small(m.file).let { (mime, bytes) -> MeshFile(m.file.tag, m.time, name, if (mime == "image/webp") m.file.name.substringBeforeLast('.') + ".webp" else m.file.name, mime, bytes) }

    /** Cuts a file, or a text too long for one message, into pieces. */
    private suspend fun prepare(s: MeshSession, m: ChatMessage) {
        if (files[m.id]?.left?.isNotEmpty() == true || store.byId(m.id)?.mesh != Sent.WAITING) return
        paused.remove(m.id)?.let { files[m.id] = it; return }
        if (m.route == Route.AUTO.name && m.hub == Sent.CONFIRMED && !away(m.chat)) { store.setMesh(m.id, Sent.NO); return }
        if (!toChannel(m.chat) && keyOf(m.chat) == null) { noRadio(m); return }
        try {
            val pieces = MeshFiles.cut(mcmp, meshFile(m, prefs.get().name), if (toChannel(m.chat)) roomInFamily(s) else MeshFiles.TEXT_ROOM)
            files[m.id] = OutFile(pieces, TreeSet(pieces.indices.toList()), pieces.size)
        } catch (e: IllegalArgumentException) { meshFailed(m, "Too large for MeshCore") } catch (e: IOException) { meshFailed(m, e.message.orEmpty()) }
    }

    private suspend fun sendPiece(s: MeshSession, m: ChatMessage) {
        val f = files[m.id] ?: return
        val i = f.left.first()
        if (toChannel(m.chat)) {
            val to = slotOf(s, m.chat)
            if (to == null) { meshFailed(m, NO_CHANNEL); files.remove(m.id); return }
            toFamily(s, f.pieces[i], to)
            f.left.remove(i)
            // Kept for a while, for whoever missed a piece.
            if (f.left.isEmpty()) { if (m.mine) store.setMesh(m.id, Sent.SENT); while (files.size > 8) files.remove(files.keys.min()) }
        } else {
            val key = keyOf(m.chat)
            if (key == null) { noRadio(m); files.remove(m.id); return }
            val ok = try { s.addPerson(key, titleOf(m.chat)); s.sendDirect(key, MeshFiles.text(f.pieces[i]), newTime()) } catch (e: MeshRefused) { meshFailed(m, e.message.orEmpty()); files.remove(m.id); return }
            if (ok) { f.left.remove(i); if (f.left.isEmpty()) { store.setMesh(m.id, Sent.CONFIRMED); files.remove(m.id) } }
            // What was confirmed is not sent again at the next try, as long as the app runs.
            else { meshFailed(m, UNCONFIRMED); paused[m.id] = f; files.remove(m.id) }
        }
        showProgress(null)
    }
    private val paused = java.util.concurrent.ConcurrentHashMap<Long, OutFile>()

    @Volatile private var arriving: Map<String, Pair<Int, Int>> = emptyMap()
    private fun showProgress(reader: MeshFileReader?) {
        if (reader != null) arriving = reader.progress()
        _progress.value = arriving + files.mapNotNull { (id, f) -> if (f.left.isEmpty()) null else store.byId(id)?.takeIf { it.mine }?.let { (it.file?.tag ?: it.uid.take(8)) to (f.total - f.left.size to f.total) } }
    }

    // ---------------- what the radio hears ----------------

    private suspend fun receive(s: MeshSession, m: MeshIncoming, reader: MeshFileReader) {
        onBusy()
        when (m) {
            is MeshIncoming.Channel -> {
                val chat = chatOfSlot(s, m.index)
                if (chat == Chats.FAMILY && m.text.startsWith(MeshFiles.TEXT_PREFIX)) { packet(s, chat, null, m.text, reader); return }
                val packed = McmpV3.fromText(mcmp, m.text, m.time)
                val from = packed?.sender ?: personWithRadioName(m.sender)?.name ?: m.sender
                heard(chat, s.channels.find { it.index == m.index }?.name.orEmpty(), from, packed?.text ?: m.text, packed?.time ?: m.time)
            }
            is MeshIncoming.Data -> {
                val chat = chatOfSlot(s, m.index)
                if (m.type == MeshAppData.READY) { if (chat == Chats.FAMILY) packet(s, chat, m.data, null, reader); return }
                if (m.type != MeshAppData.MCO) return
                val e = try { MeshAppData.open(m.data) } catch (_: MeshFormatException) { return }
                val read = if (e.subtype == MeshAppData.MCMP3) try { McmpV3.read(mcmp, e.body) } catch (_: MeshFormatException) { null } else null
                heard(chat, s.channels.find { it.index == m.index }?.name.orEmpty(), read?.sender ?: e.sender, read?.text ?: "[Something this version of Ready cannot read]", read?.time ?: (System.currentTimeMillis() / 1000))
            }
            is MeshIncoming.Direct -> {
                val key = s.contacts.value.keys.find { it.startsWith(m.from) } ?: directory().mapNotNull { it.radio }.find { it.startsWith(m.from) }
                val person = key?.let(::personWithRadio)
                val chat = if (person != null) Chats.person(person.name) else Chats.radio(key ?: m.from)
                val name = person?.name ?: key?.let { s.contacts.value[it]?.name } ?: "Radio ${m.from.take(8)}"
                heardIn(chat)
                if (m.text.startsWith(MeshFiles.TEXT_PREFIX)) { if (key != null) packet(s, chat, null, m.text, reader, key, name); return }
                val packed = McmpV3.fromText(mcmp, m.text, m.time)
                keep(chat, name, name, packed?.text ?: m.text, packed?.time ?: m.time)
            }
        }
    }

    private fun chatOfSlot(s: MeshSession, index: Int): String {
        val key = s.channels.find { it.index == index }?.key?.hex()
        return if (index == slot || key == store["channel"] || key == store["channel_old"]) Chats.FAMILY else Chats.channel(key ?: "$index")
    }

    private suspend fun heard(chat: String, channel: String, from: String, text: String, time: Long) {
        if (chat == Chats.FAMILY) heardFrom(from)
        if (chat == Chats.FAMILY) MeshPlace.parse(text)?.takeIf { it.position }?.let { p ->
            if (from.isNotBlank()) setPosition(from, HeardPosition(from, p.lat, p.lon, p.acc, minOf(time * 1000, System.currentTimeMillis())).also { h -> air.heard(h); if (passesOn(from)) near.passOn(h, p.forHub, fromHub = false) }, p.forHub)
            return
        }
        keep(chat, if (chat == Chats.FAMILY) "Family" else channel.ifEmpty { "Channel" }, from.ifBlank { "?" }, text, time)
    }

    /** [parcel]: from a nearby phone, in this one. [bit]: over Bitchat. [packet]: by the handheld radio. Without any, the radio heard it. */
    private suspend fun keep(chat: String, title: String, from: String, text: String, time: Long, file: MessageFile? = null, parcel: String? = null, bit: Boolean = false, uid: String? = null, bitId: String? = null, packet: Boolean = false) {
        val mine = !Chats.onBitchat(chat) && MessageIds.personKey(from) == MessageIds.personKey(prefs.get().name)
        // The time is part of what tells messages apart, here and on the Hub: a clock that is ahead keeps its own, unless it is all wrong.
        val at = minOf(time, System.currentTimeMillis() / 1000 + 86_400)
        val radio = parcel == null && !bit && !packet
        val m = ChatMessage(
            0, chat, uid ?: MessageIds.uid(from, chat != Chats.FAMILY, time, file?.let { "file:${it.tag}" } ?: text.trim()), mine, from, at, text.trim(), file,
            hub = if (chat == Chats.FAMILY && hasHub()) Sent.WAITING else Sent.NO, mesh = if (radio) Sent.CONFIRMED else Sent.NO, route = "", viaMesh = radio, error = "",
            near = if (parcel == null) Sent.NO else Sent.CONFIRMED, viaNear = parcel != null, nearId = parcel, bit = if (bit) Sent.CONFIRMED else Sent.NO, viaBit = bit, bitId = bitId,
            packet = if (packet) Sent.CONFIRMED else Sent.NO, viaPacket = packet
        )
        // Another radio said it: this one need not.
        if (radio) air.heard(m.uid)
        if (parcel == null && chat == Chats.FAMILY && deleted().any { it.first == m.uid.take(8) }) return
        val id = store.add(m, title) ?: return
        if (radio && chat == Chats.FAMILY) roll.arrived(time * 1000)
        if (!radio && chat == Chats.FAMILY && !mine && radioOn()) {
            if (file == null) air.message(m.uid, from, m.text, time)
            // A picture goes as a small copy.
            else air.load(AirRelay.Load(AirRelay.Kind.FILE, m.uid, file.tag, minOf(file.size, 5000).toInt(), time, from, message = id))
            meshWake.trySend(Unit)
        }
        // What strangers say to everyone can be a lot, and is not about the family.
        if (!mine && !Chats.crowd(chat)) onNew(chat, titleOf(chat), m.copy(id = id))
        if (m.hub == Sent.WAITING) hubWake.trySend(Unit)
        if (parcel == null) near.kick()
    }

    private suspend fun packet(s: MeshSession, chat: String, data: ByteArray?, text: String?, reader: MeshFileReader, key: String? = null, name: String = "") {
        val now = System.currentTimeMillis()
        val from = key ?: Chats.FAMILY
        val p = try { MeshFiles.read(data ?: com.example.mesh.Base91.decode(text!!.removePrefix(MeshFiles.TEXT_PREFIX))) } catch (_: MeshFormatException) { return }
        when (p) {
            is MeshFiles.Packet.Piece -> {
                if (p.parcel) {
                    if (chat != Chats.FAMILY) return
                    if (near.has(p.id)) { if (p.index == p.total - 1) air.done(p.id) else air.hearing(p.id, false); return }
                    reader.addParcel(p, now) { Parcel.id(it).startsWith(p.id) }?.let { fromAir(p.id, it) }
                    return
                }
                if (chat == Chats.FAMILY) { air.hearing(p.id, p.index == p.total - 1); if (store.hasOfFamily(p.id) || deleted().any { it.first == p.id }) return }
                val f = reader.add(from, p, now)
                showProgress(reader)
                if (f != null) arrived(chat, name, f)
            }
            is MeshFiles.Packet.Missing -> {
                val out = files.entries.find { (id, _) -> store.byId(id)?.let { (it.file?.tag ?: it.uid.take(8)) == p.id && it.chat == chat } == true }?.value
                loads[p.id]?.takeIf { chat == Chats.FAMILY }?.let { l -> p.indexes.filter { it < l.total }.forEach { l.left.add(it) }; meshWake.trySend(Unit); return }
                if (out != null) { p.indexes.filter { it < out.total }.forEach { out.left.add(it) }; meshWake.trySend(Unit) } else reader.othersAsked(p.id, now)
            }
            is MeshFiles.Packet.Have -> if (chat == Chats.FAMILY && p.name.isNotBlank()) compare(p)
            is MeshFiles.Packet.Stopped -> if (chat == Chats.FAMILY) {
                heardFrom(p.name)
                setPosition(p.name, null, true)
                if (p.name.isNotBlank() && passesOn(p.name)) near.passOnStop(p.name)
            }
            is MeshFiles.Packet.Hello -> if (chat == Chats.FAMILY && p.name.isNotBlank() && p.key != s.self.key) {
                heardFrom(p.name)
                val known = directory()
                val old = known.find { MessageIds.personKey(it.name) == MessageIds.personKey(p.name) }
                if (old?.radio != p.key || old.radioName != p.radioName) {
                    saveDirectory(known.filter { it !== old }.map { if (it.radio == p.key) it.copy(radio = null, radioName = null) else it } + Person(old?.name ?: p.name, old?.seen ?: 0, p.key, p.radioName))
                    // They may not know this radio either. At a random moment: others answer too.
                    helloSoon = maxOf(now, helloAt + 15 * pieceEvery) + (pieceEvery / 4..pieceEvery * 4).random()
                }
                runCatchingRadio { s.addPerson(p.key, p.name) }
            }
        }
    }

    /** A parcel is whole. Only its receiver's own confirmation says that it arrived: it is carried on. */
    private suspend fun fromAir(piece: String, bytes: ByteArray) {
        air.done(piece)
        val b = Parcel.open(listOfNotNull(channelKey(), store["channel_old"]).map { it.unhex() }, bytes)
        if (b is NearBody.Box) air.boxFor(b.to)
        val new = b is NearBody.Hello && near.nameOf(b.dev) == null
        near.byRadio(bytes)
        roll.arrived(Parcel.created(bytes) * 1000)
        if (b is NearBody.Hello) air.saidHello(b.dev, b.name)
        if (new) { air.newcomer(); near.carryAll() }
    }

    private suspend fun arrived(chat: String, name: String, f: MeshFile) {
        val from = if (chat == Chats.FAMILY) f.sender else name
        val title = if (chat == Chats.FAMILY) "Family" else name
        if (f.mime == MeshFiles.LONG_TEXT) { keep(chat, title, from, f.content.toString(Charsets.UTF_8), f.time); return }
        keepFile(chat, title, from, f.time, f.id, f.name, f.mime, f.content)
    }

    private suspend fun keepFile(chat: String, title: String, from: String, time: Long, tag: String, name: String, mime: String, content: ByteArray, bit: Boolean = false, uid: String? = null, bitId: String? = null) {
        val mine = !Chats.onBitchat(chat) && MessageIds.personKey(from) == MessageIds.personKey(prefs.get().name)
        val old = store.find(chat, uid ?: MessageIds.uid(from, chat != Chats.FAMILY, time, "file:$tag"), mine)
        // The Hub's copy may be here already, and is better.
        if (old?.file?.let { it.have > 0 } == true) return
        if (store.byTag(tag).any { it.mine || it.file!!.have > 0 }) return
        if (old == null && bit && chat == Chats.FAMILY && deleted().any { it.first == tag }) return
        store.file(tag).writeBytes(content)
        val file = MessageFile(name.replace(Regex("[\\\\/\\p{Cntrl}]"), " ").ifBlank { "file" }.take(120), mime, content.size.toLong(), tag, null, content.size.toLong())
        if (old != null) store.setFile(old.id, old.file!!.name, mime, old.file.size, old.file.hubId, content.size.toLong()) else keep(chat, title, from, "", time, file, bit = bit, uid = uid, bitId = bitId)
    }

    // ---------------- positions ----------------

    data class HeardPosition(val name: String, val lat: Double, val lon: Double, val acc: Double?, val at: Long)

    /** Where people said to be over the radio, or by nearby phones. */
    val positions: Flow<List<HeardPosition>> = store.changes.map { heardPositions().values.toList() }.flowOn(Dispatchers.IO)
    private val toRelay = java.util.concurrent.ConcurrentHashMap<String, HeardPosition>()

    private fun heardPositions(): Map<String, HeardPosition> = runCatching {
        val o = JSONObject(store["positions"] ?: "{}")
        val oldest = System.currentTimeMillis() - PeoplePositions.FORGET_S * 1000
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { HeardPosition(it.getString("name"), it.getDouble("lat"), it.getDouble("lon"), it.optDouble("acc").takeIf { a -> a.isFinite() }, it.getLong("at")) } }.filterValues { it.at > oldest }
    }.getOrDefault(emptyMap())

    private val placing = Mutex()
    /** [at]: since when, for someone who stopped. */
    private suspend fun setPosition(name: String, p: HeardPosition?, forHub: Boolean, at: Long = Long.MAX_VALUE): Unit = placing.withLock {
        val key = MessageIds.personKey(name)
        if (key == MessageIds.personKey(prefs.get().name)) return
        val all = heardPositions()
        // A slower copy does not move anyone back.
        if (p != null && (all[key]?.at ?: 0) >= p.at) return
        // They share it again since.
        if (p == null && (all[key]?.at ?: 0) > at) return
        val now = if (p == null) all - key else all + (key to p)
        store["positions"] = JSONObject().apply { now.forEach { (k, v) -> put(k, JSONObject().put("name", v.name).put("lat", v.lat).put("lon", v.lon).put("at", v.at).apply { v.acc?.let { put("acc", it) } }) } }.toString()
        if (forHub && hasHub()) { toRelay[key] = p ?: HeardPosition(name, 0.0, 0.0, null, 0); hubWake.trySend(Unit) }
    }

    /** What came from nearby phones and goes on by radio, to those out of reach of both. */
    private val air = AirRelay(store, relayAfter)

    @Volatile private var positionDue: String? = null
    @Volatile private var positionSent: PositionFix? = null
    private val _positionSentAt = MutableStateFlow(0L)
    /** When this phone's position last went to the radio; 0 when it has not. */
    val positionSentAt: StateFlow<Long> = _positionSentAt

    /** Sends where this phone is over the radio, if it is time to. [byHub]: the Hub has it. True when it is on its way. */
    suspend fun offerPosition(fix: PositionFix, byHub: Boolean, now: Boolean = false): Boolean {
        val s = prefs.get()
        if (!radioOn() || s.name.isBlank() || s.positions == Route.NEARBY || s.positions == Route.HUB && hasHub()) return false
        if (s.positions == Route.AUTO && byHub && !away(Chats.FAMILY)) return false
        val t = System.currentTimeMillis()
        if (!now && !MeshRules.worthSending(positionSent, _positionSentAt.value, fix, t)) return true
        positionSent = fix; _positionSentAt.value = t
        positionDue = MeshPlace.position(fix, s.name, forHub = s.positions != Route.MESH || !hasHub())
        meshWake.trySend(Unit)
        return true
    }

    /** Gives nearby phones where this phone is, if it is time to; those who come later get the last one. [byHub]: the Hub has it. True when they are used. */
    suspend fun offerNearby(fix: PositionFix, byHub: Boolean, now: Boolean = false): Boolean {
        val s = prefs.get()
        if (!s.near || !s.ready || s.positions == Route.MESH || s.positions == Route.HUB && hasHub()) { near.withholdPosition(); return false }
        near.offerPosition(fix, s.name, forHub = !byHub && (s.positions != Route.NEARBY || !hasHub()), radio = s.positions != Route.NEARBY, now)
        return true
    }
    /** Sends where this phone is by the handheld radio, if the user turned that on and it is time to. True when it is on its way. */
    suspend fun offerHandheld(fix: PositionFix, now: Boolean = false): Boolean {
        val s = prefs.get()
        return s.packetPositions && s.ready && handheld.offerPosition(fix, s.name, forHub(s), now)
    }
    private suspend fun forHub(s: MessagingSettings) = s.positions != Route.MESH && s.positions != Route.NEARBY || !hasHub()
    /** The user tapped to send where this phone is by the handheld radio, once. The position need not be shared otherwise. */
    suspend fun sendHandheldOnce(fix: PositionFix) {
        val s = prefs.get()
        if (!s.ready) throw IOException("Choose the name that others see first")
        if (!s.handheldReady || !handheld.offerPosition(fix, s.name, forHub(s), true)) throw IOException("The handheld radio is not connected")
    }
    /** When this phone's position was last given to nearby phones; 0 when it has not been. */
    val nearPositionAt: StateFlow<Long> get() = near.positionAt

    /** Sharing is off: those who heard the position over the radio or from nearby phones are told, as soon as they can be reached. */
    suspend fun stopPosition() {
        near.stopPosition()
        handheld.stopPosition(prefs.get().name)
        positionDue = null; positionSent = null; _positionSentAt.value = 0
        if (store["pos_sent"] != null) { store["pos_sent"] = null; store["pos_stop"] = "1"; meshWake.trySend(Unit) }
    }

    /** After [stopPosition]: waits until those within reach were told, but not for long. */
    suspend fun stopTold(atMost: Long = 8_000) = withContext(Dispatchers.IO) {
        withTimeoutOrNull(atMost) {
            while (radioOn() && store["pos_stop"] != null || handheld.stopWaits) delay(100)
            if (nearby.peers.value.isNotEmpty()) delay(3_000)
        }
        Unit
    }

    /** The user has another name now: those who know the position by radio only know it by the old one, which would stay on their maps. */
    fun renamed(old: String, new: String) {
        if (old.isBlank() || MessageIds.personKey(old) == MessageIds.personKey(new)) return
        handheld.stopPosition(old)
        if (store["pos_sent"] == null) return
        store["pos_sent"] = null; store["pos_stop"] = old
        positionDue = null; positionSent = null
        meshWake.trySend(Unit)
    }

    // ---------------- nearby phones ----------------

    private val near: NearbyMessages = NearbyMessages(store, scope, prefs, ::channelKey, { chat, title, from, text, time, file, parcel -> keep(chat, title, from, text, time, file, parcel) }, ::setPosition, { name, p, forHub ->
        if (MessageIds.personKey(name) != MessageIds.personKey(prefs.get().name)) { if (p == null) air.stop(name) else if (radioOn()) air.position(p, forHub); meshWake.trySend(Unit) }
    }, forNear)
    /** The phones of the family within reach, and what they carry for each other. `NearbyService` connects them. */
    val nearby get() = near.nearby
    val nearDevice get() = near.dev
    private suspend fun passesOn(name: String) = prefs.get().let { it.near && it.ready && MessageIds.personKey(it.name) != MessageIds.personKey(name) }
    /** The Hub, asked at [asked], says that [people] are there: nearby phones learn it too, and who is gone. */
    suspend fun hubPeople(people: List<PersonPosition>, asked: Long) {
        for (p in people.sortedByDescending { it.at }.distinctBy { MessageIds.personKey(it.name) })
            if (p.name.isNotBlank() && passesOn(p.name)) near.passOn(HeardPosition(p.name, p.lat, p.lon, p.acc, minOf(p.at, System.currentTimeMillis())), forHub = false, fromHub = true)
        near.endOthers(people.map { MessageIds.personKey(it.name) }.toSet(), asked)
    }
    /** After a change of its settings. */
    suspend fun nearbyChanged() = withContext(Dispatchers.IO) { if (!prefs.get().chosen.near) store.forgetNear(); near.kick() }

    // ---------------- Bitchat ----------------

    /** The mesh of the Bitchat apps. `BitchatService` connects it. */
    val bitchat: BitchatMessages = BitchatMessages(store, scope, prefs, ::channelKey, object : BitchatMessages.Home {
        override suspend fun keep(chat: String, title: String, from: String, text: String, time: Long, file: MessageFile?, uid: String?, bitId: String?) =
            this@Messenger.keep(chat, title, from, text, time, file, bit = true, uid = uid, bitId = bitId?.ifEmpty { null })
        override suspend fun keepFile(chat: String, title: String, from: String, time: Long, tag: String, name: String, mime: String, content: ByteArray, uid: String?, bitId: String?) =
            this@Messenger.keepFile(chat, title, from, time, tag, name, mime, content, bit = true, uid = uid, bitId = bitId?.ifEmpty { null })
        override fun reactedTo(m: ChatMessage) = this@Messenger.reactedTo(m)
    }, bitAgain)
    /** After it was turned on or off. */
    suspend fun bitchatChanged() = withContext(Dispatchers.IO) { if (!prefs.get().chosen.bitchat) store.forgetBit(); bitchat.wake() }

    // ---------------- a handheld radio ----------------

    private val handheld: HandheldMessages = HandheldMessages(
        store, prefs, { listOfNotNull(channelKey(), store["channel_old"]) }, handheldLink, ::titleOf,
        { chat, title, from, text, time -> keep(chat, title, from, text, time, packet = true) },
        { name, p, forHub, at ->
            setPosition(name, p, forHub, at)
            // Once their last position here is older than the end, or the new one was the latest.
            val now = heardPositions()[MessageIds.personKey(name)]
            if (now == p && MessageIds.personKey(name) != MessageIds.personKey(prefs.get().name)) {
                if (passesOn(name)) if (p != null) near.passOn(p, forHub, fromHub = false) else near.passOnStop(name)
                if (p == null) air.stop(name) else if (radioOn()) air.position(p, forHub)
                meshWake.trySend(Unit)
            }
        }, handheldPace
    )
    val handheldState: StateFlow<HandheldState> get() = handheld.state
    /** When this phone's position last went to the handheld radio; 0 when it has not. */
    val handheldPositionAt: StateFlow<Long> get() = handheld.positionAt
    /** Stays connected to the chosen handheld radio, for as long as there is one. [onBusy]: as the one of this class. */
    suspend fun runHandheld(retryMillis: Long = 5000L, onBusy: () -> Unit = {}) { handheld.onBusy = onBusy; handheld.run(retryMillis) }
    fun reconnectHandheld() = handheld.reconnectNow()
    /** After a change of its settings. */
    suspend fun handheldChanged() = withContext(Dispatchers.IO) { if (prefs.get().chosen.handheld.isEmpty()) store.forgetPacket(); handheld.kick() }
    /** The position no longer goes out by the handheld radio, though it is still shared: those who heard it are told. */
    suspend fun stopHandheldPosition() = withContext(Dispatchers.IO) {
        handheld.stopPosition(prefs.get().name)
        withTimeoutOrNull(8_000) { while (handheld.stopWaits) delay(100) }
        Unit
    }

    // Last, when everything it uses is there.
    init {
        near.start()
        scope.launch {
            while (true) {
                // While something waits, try again now and then.
                if (store.waitingForHub().isEmpty() && toRelay.isEmpty()) hubWake.receive() else withTimeoutOrNull(30_000) { hubWake.receive() }
                try { hubLock.withLock { sendToHub() } } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("ReadyMessages", "Hub: ${e.javaClass.simpleName}") }
            }
        }
    }

    companion object {
        const val CHANNEL_NAME = "Family"
        private const val BEFORE = "Before the last change"
        const val MAX_FILE = 10 * 1024 * 1024
        private const val EAGER = 3L * 1024 * 1024
        private const val NO_CHANNEL = "This channel is not in the radio. Free one of its channels with the MeshCore app."
        private const val UNCONFIRMED = "Their radio did not confirm it. It may be off or out of range. It goes again when their radio is heard."

        /** A picture small enough for the radio: about 5 KB, which is some 35 packets. */
        fun shrink(picture: Bitmap): ByteArray {
            var best: ByteArray? = null
            for ((side, quality) in listOf(400 to 40, 320 to 35, 320 to 20, 256 to 20, 200 to 15, 160 to 10, 96 to 5)) {
                val scale = side.toFloat() / maxOf(picture.width, picture.height)
                val b = if (scale < 1) Bitmap.createScaledBitmap(picture, (picture.width * scale).toInt().coerceAtLeast(1), (picture.height * scale).toInt().coerceAtLeast(1), true) else picture
                @Suppress("DEPRECATION") val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                val bytes = ByteArrayOutputStream().also { b.compress(format, quality, it) }.toByteArray()
                if (best == null || bytes.size < best.size) best = bytes
                if (bytes.size <= 5000) return bytes
            }
            return best!!.also { if (it.size > MeshFiles.MAX_BYTES) throw IOException("This picture could not be made small enough for MeshCore") }
        }
    }
}
