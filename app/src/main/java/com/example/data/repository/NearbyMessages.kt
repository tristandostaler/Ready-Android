package com.example.data.repository

import android.util.Base64
import com.example.data.local.ChatMessage
import com.example.data.local.MessageFile
import com.example.data.local.MessageStore
import com.example.data.local.Sent
import com.example.mesh.MeshFiles
import com.example.mesh.hex
import com.example.mesh.unhex
import com.example.nearby.NearBody
import com.example.nearby.NearCrypto
import com.example.nearby.Nearby
import com.example.nearby.Offer
import com.example.nearby.Parcel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

/**
 * Puts messages in parcels for nearby phones, and takes them out. What the family says by the Hub or by radio is packed too: a phone that has them brings the
 * message to one that has not. Messages to one person can be read by that person's phones only, whoever carries them. Of each person's position, only the last is carried, whether it came from their phone, the Hub or a radio.
 */
internal class NearbyMessages(
    private val store: MessageStore, private val scope: CoroutineScope, private val prefs: Messenger.Choices,
    /** The key of the family's channel. */
    private val family: () -> String,
    private val keep: suspend (chat: String, title: String, from: String, text: String, time: Long, file: MessageFile?, parcel: String) -> Unit,
    /** Someone is there, or with null no longer says where, since [at] in milliseconds. */
    private val place: suspend (name: String, p: Messenger.HeardPosition?, forHub: Boolean, at: Long) -> Unit,
    /** The same, from their own phone, for those whom only a radio reaches. */
    private val onAir: suspend (name: String, p: Messenger.HeardPosition?, forHub: Boolean) -> Unit,
    private val air: Air
) {
    /** What the radio adds. */
    interface Air {
        /** Whether there is one now. */
        val on: Boolean
        /** The message goes by radio by itself, or is not to go that way. */
        suspend fun without(m: ChatMessage): Boolean
        /** A copy of a picture that fits: its type and bytes. */
        fun small(f: MessageFile): Pair<String, ByteArray>?
        /** Nearby phones reach [name]. */
        fun met(name: String)
        /** The parcel [id] is not to go out any more. */
        fun withdraw(id: String)
        /** This phone has something that a radio may have to pass on. */
        suspend fun carry(p: Carried)
    }
    class Carried(val id: String, val size: Int, val created: Long, val body: NearBody)

    private class Phone(val dev: String, val name: String, val pub: ByteArray, val at: Long, val parcel: String)

    private val wake = Channel<Unit>(Channel.CONFLATED)
    fun kick() { wake.trySend(Unit) }

    /** This phone among the others. Not the id the Hub knows it by, which is a secret. */
    /** This phone's name to the others, as in `NearPeer.dev`. */
    val dev by lazy { store["near_dev"] ?: NearCrypto.random(8).hex().also { store["near_dev"] = it } }
    private val pair: KeyPair by lazy {
        fun String.bytes() = Base64.decode(this, Base64.NO_WRAP)
        store["near_key"]?.split(" ")?.let { (pub, private) -> KeyFactory.getInstance("EC").run { KeyPair(generatePublic(X509EncodedKeySpec(pub.bytes())), generatePrivate(PKCS8EncodedKeySpec(private.bytes()))) } }
            ?: NearCrypto.newPair().also { p -> store["near_key"] = listOf(p.public, p.private).joinToString(" ") { Base64.encodeToString(it.encoded, Base64.NO_WRAP) } }
    }

    val nearby = Nearby(
        File(store.dir, "nearby"), families = { listOfNotNull(family(), store["channel_old"]).map { it.unhex() } }, me = { dev to prefs.get().name },
        onParcel = ::cameNear, onTaken = store::nearTaken
    )

    private fun phones(): List<Phone> = runCatching {
        val a = JSONArray(store["near_people"] ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Phone(it.getString("dev"), it.getString("name"), it.getString("pub").unhex(), it.getLong("at"), it.getString("parcel")) } }
    }.getOrDefault(emptyList())
    @Synchronized private fun know(p: Phone): Boolean {
        val all = phones()
        val old = all.find { it.dev == p.dev }
        if (old != null && old.at >= p.at) return old.parcel == p.parcel
        old?.let { nearby.drop(it.parcel) }
        store["near_people"] = JSONArray((all.filter { it.dev != p.dev && it.at > p.at - FORGET_S } + p).map { JSONObject().put("dev", it.dev).put("name", it.name).put("pub", it.pub.hex()).put("at", it.at).put("parcel", it.parcel) }).toString()
        return true
    }
    fun isThis(phone: String) = phone == dev
    fun nameOf(phone: String) = phones().find { it.dev == phone }?.name
    fun phonesOf(name: String) = phones().filter { MessageIds.personKey(it.name) == MessageIds.personKey(name) }.map { it.dev }
    /** Whether [parcel] is the last that the phone said of itself. */
    fun isLastHello(phone: String, parcel: String) = phones().find { it.dev == phone }?.parcel == parcel
    fun names(): List<String> = phones().filter { it.dev != store["near_dev"] }.sortedByDescending { it.at }.distinctBy { MessageIds.personKey(it.name) }.map { it.name }

    fun keyChanged() { store.forgetParcels(); store["near_hello"] = null; lastFix = null; nearby.keyChanged(); kick() }

    fun start() {
        scope.launch { prefs.settings.map { it.relays }.distinctUntilChanged().collect { nearby.setRelay(it) } }
        scope.launch {
            while (true) {
                try { pack() } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("ReadyMessages", "Nearby: ${e.javaClass.simpleName}") }
                withTimeoutOrNull(10 * 60_000L) { wake.receive() }
            }
        }
    }

    private fun now() = System.currentTimeMillis() / 1000

    private suspend fun pack() {
        val s = prefs.get()
        // A radio reaches nearby phones too, by way of another one.
        if (!s.ready || !s.near && !air.on) return
        hello(s.name)
        if (s.near) { forgetOldPositions(); sayStopped(s.name) }
        for (m in store.toPack(now() - PASS_ON_S)) {
            if (!s.near && m.near != Sent.WAITING) continue
            val f = m.file?.let { NearBody.Attached(it.name, it.mime, it.tag, store.file(it.tag).takeIf { f -> f.isFile }?.readBytes() ?: run { store.setNear(m.id, Sent.FAILED, "The file is no longer on this phone"); null } ?: continue) }
            val body = NearBody.Message(m.from, m.time, m.text, f)
            // By its own time, so that every phone that packs it makes the same parcel. One that waited long gets its full week.
            val created = if (now() - m.time in 0..86_400) m.time else now()
            var small: NearBody? = null
            var sealed: NearBody.Box? = null
            val bytes = if (m.chat == Chats.FAMILY) Parcel.pack(family().unhex(), created, body) else {
                // Until one of their phones is known, it waits.
                val to = phones().filter { Chats.person(it.name) == m.chat && it.dev != dev }.sortedByDescending { it.at }.take(8).associate { it.dev to it.pub }
                if (to.isEmpty()) continue
                val without = air.without(m)
                // Nobody on the way can make a picture smaller that they cannot see: a small copy goes along.
                if (f != null && !without && f.mime.startsWith("image/") && f.content.size > MeshFiles.PICTURE_BYTES) air.small(m.file)?.let { (mime, b) ->
                    small = Parcel.box(dev, s.name, pair, to, NearBody.Message(m.from, m.time, m.text, NearBody.Attached(f.name.substringBeforeLast('.') + ".webp", mime, f.tag, b)))
                }
                val box = Parcel.box(dev, s.name, pair, to, body, radio = !without && small == null)
                sealed = box
                Parcel.pack(family().unhex(), now(), box)
            }
            val more = synchronized(packing) {
                // Another way was chosen, or it was deleted, while this was made.
                if (store.byId(m.id)?.let { it.route == m.route && it.near == m.near } != true) return@synchronized null
                // Before it is offered: it can be taken at once.
                store.setParcel(m.id, Parcel.id(bytes))
                nearby.add(bytes)
                listOfNotNull(sealed?.let { Carried(Parcel.id(bytes), bytes.size, now(), it) }, small?.let { own(it) }?.also { c -> store["near_small"] = (smallCopies() + (m.id to c.id)).takeLast(50).joinToString("\n") { "${it.first} ${it.second}" } })
            }
            more?.forEach { air.carry(it) }
        }
        nearby.parcels.prune()
        for (m in store.waitingForNear()) if (m.nearId != null && nearby.parcels[m.nearId] == null) store.setNear(m.id, Sent.FAILED, "No phone of the family came near for a week.")
    }

    private val packing = Any()
    /** Parcels with a small copy of a picture, by message. */
    private fun smallCopies() = store["near_small"]?.split("\n").orEmpty().mapNotNull { l -> l.split(" ").takeIf { it.size == 2 }?.let { (m, p) -> m.toLongOrNull()?.let { it to p } } }

    /** Another way for a message ([MessageStore.setRoute]). No phone that comes from now on gets a parcel that none has taken yet. */
    fun reroute(id: Long, change: () -> Unit) {
        synchronized(packing) {
            val old = store.byId(id)?.nearId
            change()
            if (old != null && store.byId(id)?.nearId == null) {
                val copies = smallCopies().filter { it.first == id }.map { it.second }
                (copies + old).forEach { nearby.drop(it); air.withdraw(it) }
                if (copies.isNotEmpty()) store["near_small"] = smallCopies().filter { it.first != id }.joinToString("\n") { "${it.first} ${it.second}" }
            }
        }
        kick()
    }

    private fun own(b: NearBody) = Parcel.pack(family().unhex(), now(), b).let { nearby.add(it); Carried(Parcel.id(it), it.size, Parcel.created(it), b) }

    /** A parcel that came by radio. */
    suspend fun byRadio(bytes: ByteArray) {
        val id = Parcel.id(bytes)
        val created = Parcel.created(bytes)
        if (nearby.parcels[id] != null || !nearby.parcels.fits(Offer(id, bytes.size, created))) return
        val body = Parcel.open(listOfNotNull(family(), store["channel_old"]).map { it.unhex() }, bytes) ?: return
        // The rest has shorter ways of its own.
        if (body !is NearBody.Box && body !is NearBody.Got && body !is NearBody.Hello) return
        nearby.parcels.add(bytes)
        if (opened(id, body, created, radio = true)) nearby.add(bytes) else nearby.parcels.remove(id)
    }
    /** Whether the parcel with an id that starts like this is here. */
    fun has(start: String) = nearby.parcels.list().any { it.id.startsWith(start) }
    /** A radio is here now, or someone new listens to it: what this phone carries already may be of use there. */
    suspend fun carryAll() { for (c in carried()) air.carry(c) }
    /** What this phone carries that would fit on the air, from after [since] in seconds. */
    fun carried(since: Long = 0): List<Carried> = buildList {
        val families = listOfNotNull(family(), store["channel_old"]).map { it.unhex() }
        for (o in nearby.parcels.list()) if (o.size <= MeshFiles.MAX_BYTES && o.created > since) {
            val body = runCatching { Parcel.open(families, nearby.parcels.file(o.id).readBytes()) }.getOrNull() ?: continue
            add(Carried(o.id, o.size, o.created, body))
        }
    }

    /** Every phone of the family learns whose this one is, and how to write to it alone. */
    private suspend fun hello(name: String) {
        val said = store["near_hello"]?.split("|", limit = 2)
        val key = family()
        val what = "$name/${key.hashCode()}"
        if (said != null && said[1] == what && now() - said[0].toLong() in 0..HELLO_S) return
        val me = NearBody.Hello(dev, name, pair.public.encoded)
        val bytes = Parcel.pack(key.unhex(), now(), me)
        know(Phone(dev, name, pair.public.encoded, Parcel.created(bytes), Parcel.id(bytes)))
        nearby.add(bytes)
        air.carry(Carried(Parcel.id(bytes), bytes.size, Parcel.created(bytes), me))
        store["near_hello"] = "${now()}|$what"
    }

    // ---------------- positions ----------------

    /** The last word on where someone is. [at]: when it was said, in seconds. [spot]: null once they stopped sharing. [got]: when it came to this phone, in milliseconds. */
    private class Placed(val name: String, val at: Long, val parcel: String, val spot: NearBody.Spot?, val fromHub: Boolean, val got: Long = System.currentTimeMillis()) {
        val key get() = MessageIds.personKey(name)
        val live get() = spot != null
    }

    private fun placed(): Map<String, Placed> = runCatching {
        val o = JSONObject(store["near_positions"] ?: "{}")
        o.keys().asSequence().associateWith { d -> o.getJSONObject(d).let {
            // Version 1.63 did not keep where.
            val spot = if (it.getBoolean("live")) NearBody.Spot(it.optDouble("lat"), it.optDouble("lon"), null, it.getLong("at")) else null
            Placed(it.getString("name"), it.getLong("at"), it.getString("parcel"), spot, it.optBoolean("hub"), it.optLong("got"))
        } }
    }.getOrDefault(emptyMap())
    private fun savePlaced(all: Map<String, Placed>) {
        store["near_positions"] = JSONObject().apply { all.forEach { (d, p) ->
            put(d, JSONObject().put("name", p.name).put("at", p.at).put("parcel", p.parcel).put("live", p.live).put("hub", p.fromHub).put("got", p.got).apply { p.spot?.takeIf { it.lat.isFinite() }?.let { put("lat", it.lat).put("lon", it.lon) } })
        } }.toString()
    }
    private fun lastWord(key: String) = placed().values.filter { it.key == key }.maxByOrNull { it.at }

    /** Keeps [p] instead of what [dev], or anyone else, said about that person before. False when it is older than that, or than a day. */
    @Synchronized private fun replace(dev: String, p: Placed): Boolean {
        val all = placed()
        all[dev]?.let { if (it.at >= p.at) return it.parcel == p.parcel }
        val same = all.filter { (d, o) -> d == dev || o.key == p.key }
        if (same.values.any { it.at >= p.at } || p.at <= now() - PeoplePositions.FORGET_S) return false
        same.values.forEach { nearby.drop(it.parcel) }
        savePlaced(all - same.keys + (dev to p))
        return true
    }

    @Synchronized private fun forgetOldPositions() {
        val (old, kept) = placed().entries.partition { it.value.at <= now() - PeoplePositions.FORGET_S }
        if (old.isEmpty()) return
        old.forEach { nearby.drop(it.value.parcel) }
        savePlaced(kept.associate { it.key to it.value })
    }

    private var lastFix: PositionFix? = null
    private val _positionAt = MutableStateFlow(0L)
    /** When this phone's position was last handed to nearby phones, or made ready for the next that comes; 0 when it is not shared this way. */
    val positionAt: StateFlow<Long> = _positionAt

    /** The next word on where this phone is. Later than the last one, whatever the clock says. */
    private fun say(name: String, forHub: Boolean, spot: NearBody.Spot?, radio: Boolean = false) =
        tell(dev, name, maxOf(now(), (placed()[dev]?.at ?: 0) + 1, (lastWord(MessageIds.personKey(name))?.at ?: 0) + 1), forHub, spot, false, radio)
    private fun tell(who: String, name: String, at: Long, forHub: Boolean, spot: NearBody.Spot?, fromHub: Boolean, radio: Boolean = false) {
        val bytes = Parcel.pack(family().unhex(), at, NearBody.Position(who, name, forHub, spot, fromHub, radio))
        if (replace(who, Placed(name, at, Parcel.id(bytes), spot, fromHub))) nearby.add(bytes)
    }

    // Of others, as the Hub or the radio gave it. Every phone that passes it on calls the person the same.
    private fun stand(key: String) = "via-" + MessageIds.hash(key)

    /** Where someone else is, for the phones nearby, unless they know it well enough. */
    @Synchronized fun passOn(p: Messenger.HeardPosition, forHub: Boolean, fromHub: Boolean) {
        val key = MessageIds.personKey(p.name)
        val at = p.at / 1000
        lastWord(key)?.let { o ->
            if (at <= o.at) return
            if (o.spot != null && !NearRules.worthSending(PositionFix(o.spot.lat, o.spot.lon, null, o.at * 1000), o.at * 1000, PositionFix(p.lat, p.lon, p.acc, p.at), p.at)) return
        }
        tell(stand(key), p.name.take(60), at, forHub, NearBody.Spot(p.lat, p.lon, p.acc, at), fromHub)
    }

    /** They said over the radio that they stopped. */
    @Synchronized fun passOnStop(name: String) {
        val key = MessageIds.personKey(name)
        val o = lastWord(key)
        if (o != null && !o.live) return
        tell(stand(key), name.take(60), maxOf(now(), (o?.at ?: 0) + 1), true, null, false)
    }

    /** The Hub, asked at [asked], has the positions of [people] only: what came from it about others has ended. */
    suspend fun endOthers(people: Set<String>, asked: Long) {
        val ended = synchronized(this) {
            placed().values.filter { it.live && it.fromHub && it.got < asked && it.key !in people }.onEach { tell(stand(it.key), it.name, it.at + 1, false, null, true) }
        }
        // Only what is as old: they may be sharing in another way.
        for (o in ended) place(o.name, null, false, (o.at + 1) * 1000)
    }

    @Synchronized fun offerPosition(fix: PositionFix, name: String, forHub: Boolean, radio: Boolean, now: Boolean) {
        val t = System.currentTimeMillis()
        if (!now && !NearRules.worthSending(lastFix, _positionAt.value, fix, t)) return
        store["near_pos_stop"]?.let { store["near_pos_stop"] = null }
        say(name, forHub, NearBody.Spot(fix.lat, fix.lon, fix.acc, fix.at / 1000), radio)
        lastFix = fix; _positionAt.value = t
    }

    /** Not by this way any more: phones that come from now on do not get it here. */
    @Synchronized fun withholdPosition() {
        store["near_pos_stop"]?.let { store["near_pos_stop"] = null }
        if (_positionAt.value == 0L) return
        lastFix = null; _positionAt.value = 0
        placed()[dev]?.takeIf { it.live }?.let { nearby.drop(it.parcel) }
    }

    /** Sharing is off: the phones that know where this one was, from it or from others, are told as soon as they can be. */
    @Synchronized fun stopPosition() {
        lastFix = null; _positionAt.value = 0
        placed()[dev]?.takeIf { it.live }?.let { nearby.drop(it.parcel) }
        store["near_pos_stop"] = "1"
        kick()
    }
    @Synchronized private fun sayStopped(name: String) {
        if (store["near_pos_stop"] == null) return
        say(name, true, null)
        store["near_pos_stop"] = null
    }

    private suspend fun moved(id: String, b: NearBody.Position, created: Long): Boolean {
        val s = b.spot
        if (b.name.isBlank() || s != null && (s.lat !in -90.0..90.0 || s.lon !in -180.0..180.0)) return false
        val name = b.name.take(60)
        val old = placed()[b.dev]
        if (!replace(b.dev, Placed(name, created, id, s, b.fromHub))) return false
        if (b.dev == dev || old?.parcel == id) return true
        // Under another name now: not on the map twice.
        if (old != null && old.live && MessageIds.personKey(old.name) != MessageIds.personKey(name)) place(old.name, null, true, created * 1000)
        val p = s?.let { Messenger.HeardPosition(name, it.lat, it.lon, it.acc, minOf(it.time * 1000, System.currentTimeMillis())) }
        place(name, p, b.forHub, created * 1000)
        if (p == null || b.radio) onAir(name, p, b.forHub)
        return true
    }

    private suspend fun cameNear(id: String, b: NearBody, created: Long): Boolean = opened(id, b, created, radio = false).also {
        if (it && b is NearBody.Got) air.met(b.by)
        if (it && nearby.parcels[id] != null) air.carry(Carried(id, nearby.parcels[id]!!.size, created, b))
    }
    private suspend fun opened(id: String, b: NearBody, created: Long, radio: Boolean): Boolean {
        when (b) {
            is NearBody.Hello -> {
                // This phone's own, from before its data was cleared, is somebody else's by now.
                if (b.name.isBlank() || !know(Phone(b.dev, b.name.take(60), b.pub, created, id))) return false
                // Someone may be written to now.
                kick()
            }
            is NearBody.Message -> arrived(Chats.FAMILY, "Family", b.from, b, id)
            is NearBody.Box -> Parcel.unbox(b, dev, pair)?.let { m ->
                arrived(Chats.person(b.name), b.name, b.name, m, id)
                val me = prefs.get().name
                own(NearBody.Got(MessageIds.uid(b.name, true, m.time, m.file?.let { "file:${it.tag}" } ?: m.text.trim()), me)).let { if (radio) air.carry(it) }
            }
            is NearBody.Position -> return moved(id, b, created)
            is NearBody.Got -> store.find(Chats.person(b.by), b.uid, true)?.let { if (it.near != Sent.NO) store.setNear(it.id, Sent.CONFIRMED) }
        }
        return true
    }

    private suspend fun arrived(chat: String, title: String, from: String, m: NearBody.Message, parcel: String) {
        if (from.isBlank()) return
        val f = m.file ?: run { if (m.text.isNotBlank()) keep(chat, title, from, m.text, m.time, null, parcel); return }
        if (!MessageStore.TAG.matches(f.tag)) return
        val old = store.byTag(f.tag).firstOrNull()
        // The other ways may have brought it already, or a small copy of it.
        if (old != null && (old.mine || old.chat != chat || (old.file?.have ?: 0) >= f.content.size)) return
        store.file(f.tag).writeBytes(f.content)
        val name = f.name.replace(Regex("[\\\\/\\p{Cntrl}]"), " ").ifBlank { "file" }.take(120)
        val size = f.content.size.toLong()
        if (old != null) store.setFile(old.id, name, f.mime, maxOf(size, old.file!!.size), old.file.hubId, size)
        else keep(chat, title, from, "", m.time, MessageFile(name, f.mime, size, f.tag, null, size), parcel)
    }

    private companion object {
        /** What the family said this long ago is still brought to phones that lack it. */
        const val PASS_ON_S = 2 * 86400L
        /** Phones of other families carry it for two days only. */
        const val HELLO_S = 86400L
        const val FORGET_S = 60 * 86400L
    }
}
