package com.example.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.bitchat.BitEvent
import com.example.bitchat.BitFamily
import com.example.bitchat.BitFile
import com.example.bitchat.BitIdentity
import com.example.bitchat.BitInside
import com.example.bitchat.BitMesh
import com.example.bitchat.BitPeer
import com.example.data.local.ChatMessage
import com.example.data.local.MessageFile
import com.example.data.local.MessageStore
import com.example.data.local.ReadyPhotos
import com.example.data.local.Sent
import com.example.mesh.hex
import com.example.mesh.unhex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/** Someone known over Bitchat. [ready]: their phone has Ready and the family's key, which gives the [name]. [linked]: the user said who they are. */
data class BitPerson(val fingerprint: String, val name: String, val ready: Boolean, val linked: Boolean) {
    val id get() = fingerprint.take(16)
}

/**
 * Messages by the Bluetooth mesh of the Bitchat apps ([BitMesh]). What is for the family goes as a private message, sealed, to each of its phones: those with Ready are known by a mark that only the family
 * can read, those with a Bitchat app once the user says whose they are. Strangers can write too, and there is the public chat of everyone around; both stay on this phone.
 *
 * Phones with Ready put the message's time and uid in its Bitchat number, so that it is the same message whatever way it comes.
 */
class BitchatMessages internal constructor(
    private val store: MessageStore, private val scope: CoroutineScope, private val prefs: Messenger.Choices, private val familyKey: () -> String, private val home: Home,
    /** Before something unconfirmed goes again: each time twice as long. */
    private val againAfter: Long = 30_000L
) {
    /** The rest of the messages. */
    internal interface Home {
        /** [uid]: null to work it out as everywhere. [bitId]: see `ChatMessage`. */
        suspend fun keep(chat: String, title: String, from: String, text: String, time: Long, file: MessageFile?, uid: String?, bitId: String?)
        suspend fun keepFile(chat: String, title: String, from: String, time: Long, tag: String, name: String, mime: String, content: ByteArray, uid: String?, bitId: String?)
        fun reactedTo(m: ChatMessage): ChatMessage?
    }

    private fun secret(k: String) = (store[k] ?: ByteArray(32).also(SecureRandom()::nextBytes).hex().also { store[k] = it }).unhex()
    /** Who this phone is for others with Bitchat. Its keys never leave the phone, also not in an export: a new phone is someone new. */
    val mesh: BitMesh by lazy { BitMesh(BitIdentity(secret("bit_noise"), secret("bit_sign")), scope) }

    /** Called when there is something to do, so that a phone that sleeps can finish it. */
    @Volatile var onBusy: () -> Unit = {}
    private val _problem = MutableStateFlow("")
    /** Why Bluetooth does not work. */
    val problem: StateFlow<String> = _problem
    fun problem(s: String) { _problem.value = s }

    /** The name everyone sees when the user gave none. It says nothing of them. */
    fun madeUpName() = store["bit_anon"] ?: "anon${1000 + SecureRandom().nextInt(9000)}".also { store["bit_anon"] = it }

    // ---------------- who is who ----------------

    private fun read(k: String): List<BitPerson> = runCatching {
        val a = JSONArray(store[k] ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { BitPerson(it.getString("fp"), it.getString("name"), it.optBoolean("ready"), it.optBoolean("linked")) } }
    }.getOrDefault(emptyList())
    private fun write(k: String, all: List<BitPerson>) {
        val s = JSONArray(all.map { JSONObject().put("fp", it.fingerprint).put("name", it.name).put("ready", it.ready).put("linked", it.linked) }).toString()
        if (s != store[k]) store[k] = s
    }
    @Synchronized private fun known() = read("bit_people")
    @Synchronized private fun change(f: (List<BitPerson>) -> List<BitPerson>) = write("bit_people", f(read("bit_people")))
    private fun known(fingerprint: String) = known().find { it.fingerprint == fingerprint }

    /** The family and those the user linked. */
    val people: Flow<List<BitPerson>> = store.changes.map { known() }.flowOn(Dispatchers.IO)
    val blocked: Flow<List<BitPerson>> = store.changes.map { read("bit_blocked") }.flowOn(Dispatchers.IO)
    internal fun names() = known().map { it.name }.distinctBy(MessageIds::personKey)

    /** For whom a conversation is. */
    private fun whoIn(chat: String): List<BitPerson> = when {
        chat == Chats.FAMILY -> known()
        chat.startsWith("p:") -> known().filter { Chats.person(it.name) == chat }
        chat == Chats.PUBLIC -> emptyList()
        Chats.onBitchat(chat) -> listOf(chat.drop(2).let { BitPerson(it, "", ready = false, linked = false) })
        else -> emptyList()
    }
    /** Whether [chat] has someone who can be written to over Bitchat, once in reach. */
    internal fun knows(chat: String) = whoIn(chat).isNotEmpty()

    /** The user says that this is [name]: what they write is from that person, and they get what the family says. */
    suspend fun link(fingerprint: String, name: String) = withContext(Dispatchers.IO) {
        val n = name.trim().replace(Regex("\\s+"), " ").take(60)
        if (n.isEmpty() || MessageIds.personKey(n) == MessageIds.personKey(prefs.get().name)) return@withContext
        change { all -> all.filter { it.fingerprint != fingerprint } + BitPerson(fingerprint, n, ready = false, linked = true) }
        store.merge(Chats.bitchat(fingerprint), Chats.person(n), n)
        wake()
    }
    suspend fun unlink(fingerprint: String) = withContext(Dispatchers.IO) { change { all -> all.filter { it.fingerprint != fingerprint } } }
    /** Nothing more from them, and what they wrote goes. */
    suspend fun block(fingerprint: String, name: String) = withContext(Dispatchers.IO) {
        unlink(fingerprint)
        write("bit_blocked", read("bit_blocked").filter { it.fingerprint != fingerprint } + BitPerson(fingerprint, name, ready = false, linked = false))
        store.deleteChat(Chats.bitchat(fingerprint))
    }
    suspend fun unblock(fingerprint: String) = withContext(Dispatchers.IO) { write("bit_blocked", read("bit_blocked").filter { it.fingerprint != fingerprint }) }
    private fun isBlocked(fingerprint: String) = read("bit_blocked").any { it.fingerprint == fingerprint }

    /** Names are free to choose, so a part of the key goes with them. */
    fun nameOf(p: BitPeer) = "${p.name.ifBlank { "anon" }}#${p.fingerprint.take(4)}"

    // ---------------- running ----------------

    private val wakes = Channel<Unit>(Channel.CONFLATED)
    /** Something may be ready to go. */
    fun wake() { wakes.trySend(Unit) }

    /** For as long as Bitchat is on. `BitchatService` gives it its connections. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run() = withContext(Dispatchers.IO) {
        try {
            coroutineScope {
                launch { while (true) { mesh.tick(); delay(1_000) } }
                launch { prefs.settings.collect { wake() } }
                while (true) {
                    try {
                        introduce()
                        send()
                        select {
                            mesh.events.onReceive { e -> onBusy(); take(e); while (true) take(mesh.events.tryReceive().getOrNull() ?: break) }
                            wakes.onReceive {}
                            onTimeout(5_000) {}
                        }
                    } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        // Without what it says: that could be a message.
                        android.util.Log.w("ReadyMessages", "Bitchat: ${e.javaClass.simpleName}")
                        delay(1_000)
                    }
                }
            }
        } finally { mesh.leave(); _problem.value = "" }
    }

    private var introduced = ""
    /** The name for everyone, and for the family the real one. */
    private suspend fun introduce() {
        val s = prefs.get()
        mesh.name = s.bitName.ifBlank { madeUpName() }
        val key = familyKey()
        val now = "$key\n${s.name}"
        if (now == introduced) return
        // Another key: whoever had the old one has to show the new one.
        val mark = MessageIds.hash(key)
        if (store["bit_key"] != mark) { change { all -> all.filter { it.linked } }; store["bit_key"] = mark }
        mesh.setFamily(if (s.name.isBlank()) null else BitFamily.mark(key, mesh.me.noise, s.name)) { noise, m -> BitFamily.name(key, noise, m) }
        introduced = now
    }

    // ---------------- sending ----------------

    /** How often someone was sent something, and when it goes again. */
    private class Try { var n = 0; var last = 0L; var next = 0L }
    private val tries = HashMap<Pair<Long, String>, Try>()
    /** Files that went to someone, for apps that confirm them with a number of their own. */
    private val filesTo = HashMap<String, Pair<Long, Long>>()

    private suspend fun send() {
        val now = System.currentTimeMillis()
        for (m in store.waitingForBit()) {
            if (now / 1000 - m.time > KEEP_S) { store.setBit(m.id, if (m.hub == Sent.CONFIRMED || m.mesh.ordinal in Sent.SENT.ordinal..Sent.CONFIRMED.ordinal || m.near.ordinal in Sent.SENT.ordinal..Sent.CONFIRMED.ordinal) Sent.NO else Sent.FAILED, "Nobody confirmed it over Bitchat within a week."); continue }
            if (m.chat == Chats.PUBLIC) {
                // Not hours later: then nobody knows what it was about.
                if (now / 1000 - m.time > 3600) { store.setBit(m.id, Sent.FAILED, "Nobody with Bitchat was around."); continue }
                val done = if (m.file == null) mesh.say(readable(m) ?: m.text) else mesh.sayFile(outFile(m) ?: continue)
                if (done) { store.setBit(m.id, Sent.SENT); onBusy() }
            } else for (p in whoIn(m.chat)) deliver(m, p, now)
        }
        for (m in store.saidByBit(now / 1000 - AirRelay.FRESH_S)) for (p in whoIn(m.chat)) deliver(m, p, now)
        if (tries.size > 2_000) tries.clear()
    }

    private fun deliver(m: ChatMessage, p: BitPerson, now: Long) {
        val peer = mesh.peers.value.find { it.fingerprint == p.fingerprint && now - it.seen < BitMesh.GONE } ?: return
        // Only whoever shows today's key is of the family, unless the user said so.
        val ready = peer.family != null
        if (p.ready && !p.linked && !ready) return
        val t = tries[m.id to p.fingerprint]
        if (t != null && now < t.next) return
        val got = store.bitGot(m.id)
        val parts = parts(m, ready)
        val left = (0 until (parts?.size ?: 1)).filter { (p.fingerprint to it) !in got }
        if (left.isEmpty() || (p.fingerprint to WHOLE) in got) return
        if (!mesh.canWrite(peer.id)) return
        val again = t ?: Try().also { tries[m.id to p.fingerprint] = it }
        if (parts == null) {
            // Their app says so itself, right after they are connected.
            if (!ready && !mesh.takesFiles(peer.id)) return
            val f = outFile(m) ?: return
            filesTo[p.fingerprint] = m.id to now
            val inside = if (ready) { val about = JSONObject().put("id", number(m, 0)).put("tag", m.file!!.tag).put("name", m.file.name).toString().toByteArray(); byteArrayOf(BitInside.READY_FILE.toByte(), (about.size shr 8).toByte(), about.size.toByte()) + about + f.encode() }
                else byteArrayOf(BitInside.FILE.toByte()) + f.encode()
            if (!mesh.write(peer.id, inside, everyWay = again.n % 2 == 1)) return
        } else for (i in left) if (!mesh.write(peer.id, BitInside.message(number(m, i), parts[i], longer = ready), everyWay = again.n % 2 == 1)) return
        onBusy()
        again.last = now; again.next = now + (againAfter shl again.n.coerceAtMost(4)).coerceAtMost(600_000) * (if (m.file != null) 2 else 1); again.n++
    }

    /** The texts that [m] goes as; null for a file. Bitchat apps take 255 bytes at a time, and do not know the forms of places and reactions. */
    private fun parts(m: ChatMessage, ready: Boolean): List<String>? {
        if (m.file != null) return null
        if (ready) return listOf(m.text)
        return MeshRules.split((readable(m) ?: return emptyList()).let { if (m.chat == Chats.FAMILY) "[Family] $it" else it }, 255)
    }
    private fun readable(m: ChatMessage): String? {
        if (RichMessages.isReaction(m)) {
            val emoji = RichMessages.emojiOf(m.text) ?: return null
            return home.reactedTo(m)?.let { "$emoji to “${RichMessages.oneLine(it).take(60)}”" } ?: emoji
        }
        val (text, place) = RichMessages.splitPlace(m.text)
        if (place == null) return m.text
        return listOf(text, String.format(Locale.US, "%s: %.6f, %.6f", place.label.ifEmpty { "Place" }, place.lat, place.lon)).filter { it.isNotEmpty() }.joinToString("\n")
    }

    private fun number(m: ChatMessage, part: Int) = "ready:${if (m.chat == Chats.FAMILY) "f" else "d"}:${m.time}:${m.uid}:${m.id}:$part"
    private class Number(val family: Boolean, val time: Long, val uid: String, val row: Long, val part: Int)
    private fun number(s: String): Number? = NUMBER.matchEntire(s)?.destructured?.let { (c, t, u, r, p) -> Number(c == "f", t.toLongOrNull() ?: return null, u, r.toLongOrNull() ?: return null, p.toIntOrNull() ?: return null) }

    private val made = object : LinkedHashMap<String, BitFile>() { override fun removeEldestEntry(e: Map.Entry<String, BitFile>) = size > 3 }
    /** As it goes out. A picture is named as the Bitchat apps do, or they would not confirm it by a number that is known here. */
    private fun outFile(m: ChatMessage): BitFile? = made[m.file!!.tag] ?: try {
        val (mime, b) = content(m.file)
        val name = if (!mime.startsWith("image/")) m.file.name
            else "img_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(m.time * 1000))}_${UUID.nameUUIDFromBytes("${m.uid}${m.file.tag}".toByteArray()).toString().uppercase()}.jpg"
        BitFile(name, mime, b).also { made[m.file.tag] = it }
    } catch (e: IOException) { store.setBit(m.id, Sent.FAILED, e.message.orEmpty()); null }

    private fun content(f: MessageFile): Pair<String, ByteArray> {
        val source = store.file(f.tag)
        if (!f.mime.startsWith("image/")) return f.mime to (if (source.length() in 1..MOST) source.readBytes() else throw IOException(TOO_LARGE))
        if (f.mime == "image/jpeg" && source.length() in 1..MOST) return f.mime to source.readBytes()
        val picture = BitmapFactory.decodeFile(source.path) ?: throw IOException("This picture cannot be read")
        return "image/jpeg" to shrink(picture)
    }
    /** Whether [f] is small enough. Pictures are made so. */
    internal fun carries(f: MessageFile) = f.mime.startsWith("image/") || f.size <= MOST

    // ---------------- what arrives ----------------

    private val strangers = HashMap<String, ArrayDeque<Long>>()
    /** So that nobody fills the phone: false when they write too much. */
    private fun allowed(p: BitPeer): Boolean {
        val now = System.currentTimeMillis()
        fun under(k: String, most: Int): Boolean { val t = strangers.getOrPut(k) { ArrayDeque() }; while (t.isNotEmpty() && now - t.first() !in 0..60_000) t.removeFirst(); return t.size < most }
        if (strangers.size > 500) strangers.clear()
        if (!under(p.fingerprint, 30) || !under("", 120)) return false
        strangers.getValue(p.fingerprint).addLast(now); strangers.getValue("").addLast(now)
        return true
    }

    private suspend fun take(e: BitEvent) {
        when (e) {
            is BitEvent.Ready -> {
                val p = e.peer
                if (p.family != null) {
                    val old = known(p.fingerprint)
                    if (old?.linked != true && (old == null || old.name != p.family) && p.family.isNotBlank()) change { all -> all.filter { it.fingerprint != p.fingerprint } + BitPerson(p.fingerprint, p.family.take(60), ready = true, linked = false) }
                }
                // They are here again: what they did not confirm need not wait long.
                for ((k, t) in tries) if (k.second == p.fingerprint) t.next = minOf(t.next, t.last + againAfter / 2)
            }
            is BitEvent.Receipt -> confirmed(e.peer.fingerprint, e.id)
            is BitEvent.Private -> message(e)
            is BitEvent.PrivateFile -> file(e)
            is BitEvent.Public -> if (!isBlocked(e.peer.fingerprint) && allowed(e.peer)) {
                val from = publicName(e.peer)
                home.keep(Chats.PUBLIC, PUBLIC_TITLE, from, e.text.take(4000), e.time / 1000, null, MessageIds.hash("${e.peer.fingerprint}\n${e.time}\n${e.text}"), "")
            }
            is BitEvent.PublicFile -> if (!isBlocked(e.peer.fingerprint) && allowed(e.peer))
                home.keepFile(Chats.PUBLIC, PUBLIC_TITLE, publicName(e.peer), e.time / 1000, newTag(), e.file.name, e.file.mime, e.file.content, MessageIds.hash("${e.peer.fingerprint}\n${e.id}"), "")
        }
    }
    private fun publicName(p: BitPeer) = known(p.fingerprint)?.name ?: nameOf(p)
    private fun newTag() = ByteArray(4).also(SecureRandom()::nextBytes).hex()

    private fun tell(p: BitPeer, kind: Int, id: String) { mesh.write(p.id, byteArrayOf(kind.toByte()) + id.toByteArray()) }
    private val seen = object : LinkedHashMap<String, Boolean>() { override fun removeEldestEntry(e: Map.Entry<String, Boolean>) = size > 1_000 }

    /** Confirmed only once it is kept. What was not confirmed comes again, and is then known by its uid. */
    private suspend fun message(e: BitEvent.Private) {
        val p = e.peer
        val n = number(e.id)
        if (n != null && p.family != null && n.part == 0) {
            val (chat, title) = familyChat(p.family, n)
            home.keep(chat, title, p.family, e.text, n.time, null, null, null)
            tell(p, BitInside.DELIVERED, e.id)
            return
        }
        // How Bitchat apps tell each other about favourites.
        if (e.text.startsWith("[FAVORITED]") || e.text.startsWith("[UNFAVORITED]")) { tell(p, BitInside.DELIVERED, e.id); return }
        val (chat, name) = strangerChat(p, e.id) ?: return
        val first = seen.put("${p.fingerprint}/${e.id}", true) == null
        if (first) home.keep(chat, name, name, e.text, e.time / 1000, null, MessageIds.hash("bitchat\n${p.fingerprint}\n${e.id}"), "${p.fingerprint}/${e.id}")
        tell(p, BitInside.DELIVERED, e.id)
    }

    private fun familyChat(from: String, n: Number): Pair<String, String> = if (n.family) Chats.FAMILY to "Family" else Chats.person(from) to from

    /** Where it belongs, and the name of who wrote it. Null when it is not wanted. */
    private fun strangerChat(p: BitPeer, id: String): Pair<String, String>? {
        known(p.fingerprint)?.takeIf { it.linked || p.family != null }?.let { return Chats.person(it.name) to it.name }
        if (isBlocked(p.fingerprint)) return null
        if ("${p.fingerprint}/$id" !in seen && !allowed(p)) return null
        val chat = Chats.bitchat(p.fingerprint)
        val chats = store.chats()
        if (chats.none { it.chat == chat } && chats.count { Chats.onBitchat(it.chat) } >= 100) return null
        return chat to nameOf(p)
    }

    private suspend fun file(e: BitEvent.PrivateFile) {
        val p = e.peer
        val about = e.about?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (about != null) {
            val n = number(about.optString("id")) ?: return
            val tag = about.optString("tag")
            if (p.family == null || !MessageStore.TAG.matches(tag)) return
            val (chat, title) = familyChat(p.family, n)
            home.keepFile(chat, title, p.family, n.time, tag, about.optString("name"), e.file.mime, e.file.content, null, null)
            tell(p, BitInside.DELIVERED, about.optString("id"))
            return
        }
        val (chat, name) = strangerChat(p, e.id) ?: return
        val uid = MessageIds.hash("bitchat\n${p.fingerprint}\n${e.id}")
        val first = seen.put("${p.fingerprint}/${e.id}", true) == null && store.find(chat, uid, false) == null
        if (first) home.keepFile(chat, name, name, e.time / 1000, newTag(), e.file.name, e.file.mime, e.file.content, uid, "${p.fingerprint}/${e.id}")
        tell(p, BitInside.DELIVERED, e.id)
    }

    private fun confirmed(fingerprint: String, id: String) {
        val n = number(id)
        val (m, part) = if (n != null) (store.byId(n.row)?.takeIf { it.mine && it.uid == n.uid } ?: return) to n.part
            else filesTo[fingerprint]?.let { (row, at) -> store.byId(row)?.takeIf { f ->
                f.file != null && (BitFile.privateId(mesh.me.id, fingerprint.take(16), made[f.file.tag]?.name.orEmpty()) == id || !f.file.mime.startsWith("image/") && System.currentTimeMillis() - at < 120_000) } }?.let { it to WHOLE } ?: return
        if (part !in 0..99 && part != WHOLE || whoIn(m.chat).none { it.fingerprint == fingerprint }) return
        store.addBitGot(m.id, fingerprint, part)
        val got = store.bitGot(m.id)
        // Not this person's other phones: that is not being read by anyone else.
        val all = whoIn(m.chat).filter { MessageIds.personKey(it.name) != MessageIds.personKey(m.from) }
        val have = all.filter { p ->
            (p.fingerprint to WHOLE) in got || (0 until (parts(m, ready = p.ready && !p.linked || mesh.peers.value.find { it.fingerprint == p.fingerprint }?.family != null)?.size ?: 1)).all { (p.fingerprint to it) in got }
        }
        val now = when { have.isEmpty() -> return; m.chat != Chats.FAMILY || have.size == all.size -> Sent.CONFIRMED; else -> Sent.SENT }
        if (m.bit != Sent.CONFIRMED && m.bit != now) store.setBit(m.id, now)
    }

    /** They were read. Only said to those who can be reached now: nothing depends on it. */
    internal fun read(ids: List<String>) {
        for (x in ids) { val (fp, id) = x.split("/", limit = 2).takeIf { it.size == 2 } ?: continue; mesh.write(fp.take(16), byteArrayOf(BitInside.READ.toByte()) + id.toByteArray()) }
    }

    companion object {
        const val PUBLIC_TITLE = "Everyone around"
        /** What goes in the pieces that Bitchat apps take for a private message. */
        const val MOST = 110_000L
        const val TOO_LARGE = "Too large for Bitchat, which can carry about 107 KB. Pictures are made small enough."
        private const val KEEP_S = 7 * 86400L
        private const val WHOLE = 1000
        private val NUMBER = Regex("ready:([fd]):(\\d{1,12}):([0-9a-f]{16}):(\\d{1,12}):(\\d{1,3})")

        fun shrink(picture: Bitmap): ByteArray {
            for (side in listOf(1280, 1024, 800, 640, 480, 320)) ReadyPhotos.toJpeg(picture, side).let { if (it.size <= 100_000) return it }
            throw IOException("This picture could not be made small enough for Bitchat")
        }
    }
}
