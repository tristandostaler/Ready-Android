package com.example.data.repository

import com.example.data.local.MbtilesMeta
import com.example.data.local.OnlineMaps
import com.example.data.local.RemoteFile
import com.example.data.model.LibraryItem
import com.example.nearby.NearCrypto
import com.example.nearby.NearPeer
import com.example.nearby.Nearby
import com.example.nearby.StandInMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentHashMap

/** A book, guide or map that a phone nearby has. [about] is what that phone says of it. */
data class NearItem(val print: String, val about: LibraryItem, /** The phones it can be had from. */ val phones: Set<String>) {
    val size: Long get() = Print.sizeOf(print) ?: 0
    /** The map screen's name for it. */
    val mapKey: String get() = NEAR_MAP + print
}

/** Before the [Print.key] of a map that is on a nearby phone only: its name on the map screen. */
internal const val NEAR_MAP = "near"

data class NearTile(val savedAt: Long, val bytes: ByteArray)

typealias Tile = Triple<Int, Int, Int>

/**
 * Nearby phones as a source of maps and documents, over the connections that carry messages ([Nearby]). A phone gives what it has. What it does not have it gets for the
 * other one: from the Hub, the internet, or a phone further away. Several can give different parts of the same thing at once ([Swarm]), beside the Hub or the internet.
 *
 * Things are asked for by name, never by a path: [Shelf] decides what that is here. What belongs to the Hub is told only to phones of the same Hub, under its key
 * ([StandIn.key]); maps and the library to any phone of the family. Only things that hold
 * nothing personal are given: maps, the library and manuals. Never the vault, receipts, warranties, photos or anything of the plan.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NearSources(
    private val scope: CoroutineScope,
    private val nearby: Nearby,
    private val me: suspend () -> String,
    /** Whether this phone shares maps and documents. When not, it does not ask others either. */
    on: Flow<Boolean>,
    private val hubKey: suspend () -> ByteArray?,
    private val shelf: Shelf
) {
    /** What this phone can give. Names ("keys"): `p:<print>`, `app:<version>:<sha256>`, `url:<address>`, `lib:<id>`, `manual:<id>:<file>`, `mappdf:<id>`. Of maps: those of [OnlineMaps], `p:<print>`, `hub<id>`. */
    interface Shelf {
        suspend fun held(key: String): Pieces?
        /** From the Hub or the internet. Null when this phone has no way to it, or it would cost the user. */
        suspend fun far(key: String): Pieces?
        suspend fun items(): List<Pair<Print, LibraryItem>>
        /** Versions of the app itself, for a phone with an older one. */
        suspend fun apps(): List<AppOffer> = emptyList()
        suspend fun hasTile(map: String, z: Int, x: Int, y: Int): Boolean
        suspend fun tile(map: String, z: Int, x: Int, y: Int): NearTile?
        /** All that is saved here of an online map. */
        suspend fun tileList(map: String): TileList = TileList(emptyList(), 0)
        /** Gets it from the Hub or the internet. [many]: a whole area is being saved. */
        suspend fun farTile(map: String, z: Int, x: Int, y: Int, many: Boolean): NearTile?
    }

    @Volatile private var sharing = false
    /** Phones that can be asked now, by the best way to each. */
    val around: StateFlow<List<NearPeer>> = combine(nearby.peers, on) { peers, yes ->
        sharing = yes
        if (yes) peers.distinctBy { it.dev } else emptyList()
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyList())
    private fun devices() = around.value.map { it.dev }

    // ---------------- What phones say to each other ----------------

    private suspend fun ask(dev: String, own: Boolean, json: JSONObject, timeoutMs: Long): StandInMessage? {
        val key = if (own) hubKey() ?: return null else null
        val body = StandInMessage(json).bytes()
        val b = nearby.call(dev, Nearby.SOURCE + (if (key != null) byteArrayOf(1) + seal(key, body) else byteArrayOf(0) + body), timeoutMs) ?: return null
        return try { StandInMessage.of(if (key != null) open(key, b) ?: return null else b) } catch (e: Exception) { if (e is CancellationException) throw e; null }
    }

    private fun seal(key: ByteArray, b: ByteArray) = NearCrypto.random(12).let { it + NearCrypto.seal(NearCrypto.derive(key, "sources"), it, b) }
    private fun open(key: ByteArray, b: ByteArray): ByteArray? = if (b.size < 28) null else try { NearCrypto.open(NearCrypto.derive(key, "sources"), b.copyOf(12), b.copyOfRange(12, b.size)) } catch (_: GeneralSecurityException) { null }

    private val answering = Semaphore(12)

    private suspend fun answer(dev: String, ask: ByteArray): ByteArray? {
        if (!sharing) return null
        val at = Nearby.SOURCE.size
        val key = if (ask[at].toInt() == 1) hubKey() ?: return null else null
        val body = ask.copyOfRange(at + 1, ask.size)
        val m = StandInMessage.of(if (key != null) open(key, body) ?: return null else body)
        val told = answering.withPermit { answer(dev, m.json, key != null) } ?: return null
        return told.bytes().let { if (key != null) seal(key, it) else it }
    }

    private suspend fun answer(dev: String, q: JSONObject, own: Boolean): StandInMessage? {
        val hops = q.optInt("hops").coerceIn(0, HOPS)
        val seen = q.optJSONArray("seen").strings().take(50).toSet() + dev
        return when (q.optString("op")) {
            "look" -> {
                val r = route(allowed(q.getString("key"), own) ?: return null, own, q.optBoolean("far"), hops, seen) ?: return null
                StandInMessage(JSONObject().put("size", r.print.size).put("id", r.print.id).put("head", r.print.head).put("name", r.pieces.name))
            }
            "piece" -> {
                val name = allowed(q.getString("key"), own) ?: return null
                val r = route(name, own, true, hops, seen) ?: return null
                // Not another edition than the one that was looked at.
                if (r.print.id != q.optString("id")) return null
                val from = q.getLong("from"); val length = q.getInt("len")
                if (length !in 1..MOST || from < 0 || from + length > r.print.size) return null
                val b = try { r.pieces.read(from, length) } catch (e: CancellationException) { throw e } catch (_: Exception) { forget(name); return null }
                StandInMessage(JSONObject(), b)
            }
            "has" -> {
                val map = allowedMap(q.getString("map"), own) ?: return null
                val tiles = tiles(q)
                StandInMessage(JSONObject().put("has", buildString { for ((z, x, y) in tiles) append(if (shelf.hasTile(map, z, x, y)) '1' else '0') }))
            }
            // Only what this phone has itself. Versions before 1.88 do not answer it.
            "index" -> {
                val map = q.getString("map").takeIf { OnlineMaps.byKey(it) != null } ?: return null
                val all = shelf.tileList(map)
                val (b, next) = TileList.pack(all.tiles, q.optInt("from").coerceAtLeast(0), MOST)
                StandInMessage(JSONObject().put("count", all.tiles.size).put("bytes", all.bytes).put("next", next), b)
            }
            "tiles" -> giveTiles(q, allowedMap(q.getString("map"), own) ?: return null, own, hops, seen)
            "shelf" -> {
                val mine = shelf.items().map { (p, i) -> NearItem(p.key, i, emptySet()) }
                val others = if (hops > 0) collect(devices().filter { it !in seen }, hops - 1, seen + devices(), 8_000) else emptyList()
                StandInMessage(JSONObject().put("items", JSONArray((mine + others).distinctBy { it.print }.take(MOST_ITEMS).map { it.toJson() })))
            }
            "app" -> {
                val mine = shelf.apps().map { it.release to it.signers }
                val others = if (hops > 0) apps(devices().filter { it !in seen }, hops - 1, seen + devices(), 5_000) else emptyList()
                StandInMessage(JSONObject().put("apps", JSONArray((mine + others).distinctBy { it.first.key }.take(MOST_APPS).map { (r, by) -> r.toJson().put("notes", r.notes.take(AppRelease.MAX_NOTES)).put("signers", JSONArray(by.toList())) })))
            }
            else -> null
        }
    }

    /** What belongs to the Hub is only for its own phones. */
    private fun allowed(key: String, own: Boolean): String? = key.takeIf { it.length < 2000 && (isOpen(it) || own && HUB_KEY.matches(it)) }
    private fun allowedMap(map: String, own: Boolean): String? = map.takeIf { isOpenMap(it) || own && HUB_MAP.matches(it) }
    private fun isOpen(key: String) = key.startsWith("url:https://") || key.startsWith("p:") && Print.isKey(key.drop(2)) || AppRelease.isKey(key)
    private fun isOpenMap(map: String) = OnlineMaps.byKey(map) != null || map.startsWith("p:") && Print.isKey(map.drop(2))

    private fun tiles(q: JSONObject): List<Tile> {
        val a = q.getJSONArray("t")
        if (a.length() > 3 * MOST_TILES) return emptyList()
        return (0 until a.length() / 3).map { Triple(a.getInt(3 * it), a.getInt(3 * it + 1), a.getInt(3 * it + 2)) }.filter { (z, x, y) -> HubTiles.isTile(z, x, y) }
    }

    // ---------------- Files: giving ----------------

    private class Route(val pieces: Pieces, val print: Print, val far: Boolean)
    private val routes = ConcurrentHashMap<String, Pair<Long, Route>>()
    private val finding = ConcurrentHashMap<String, Deferred<Route?>>()
    private fun forget(key: String) { routes.remove(key + true); routes.remove(key + false) }

    /** The way to a file for another phone: here, by the Hub or the internet when [far], or by a phone that is not in [seen]. */
    private suspend fun route(key: String, own: Boolean, far: Boolean, hops: Int, seen: Set<String>): Route? {
        // Not back to where the question came from.
        fun known(f: Boolean) = routes[key + f]?.takeIf { (at, r) -> System.nanoTime() - at < ROUTE_NS && (r.pieces as? NearPieces)?.dev !in seen }?.second
        (known(false) ?: if (far) known(true) else null)?.let { return it }
        // Several of its pieces may be asked for at once.
        val id = "$key$far$hops"
        val finder = finding.getOrPut(id) {
            scope.async {
                try {
                    (shelf.held(key)?.let { Route(it, it.print(), false) }
                        ?: (if (far) shelf.far(key)?.let { Route(it, it.print(), true) } else null)
                        ?: (if (hops > 0) find(listOf(key), own, far, seen, hops - 1).firstOrNull()?.let { Route(it, it.print(), it.far) } else null))
                        ?.also { routes[key + it.far] = System.nanoTime() to it }
                } catch (e: CancellationException) { throw e } catch (_: Exception) { null } finally { finding.remove(id) }
            }
        }
        return finder.await()
    }

    // ---------------- Files: getting ----------------

    inner class NearPieces internal constructor(val dev: String, val key: String, private val own: Boolean, private val print: Print, override val name: String, private val hops: Int, private val seen: Set<String>, internal val far: Boolean) : Pieces {
        override val size get() = print.size
        override val most get() = MOST
        override suspend fun print() = print
        override suspend fun read(from: Long, length: Int): ByteArray =
            ask(dev, own, JSONObject().put("op", "piece").put("key", key).put("id", print.id).put("from", from).put("len", length).put("hops", hops).put("seen", JSONArray(seen.toList())), 45_000)
                ?.data?.takeIf { it.size == length } ?: throw IOException("The phone did not give it")
    }

    private fun isOwn(key: String) = HUB_KEY.matches(key)

    /**
     * Phones that can give one of [keys], as they answer. [far]: also those that would have to get it from the Hub or the internet first.
     * [skip]: phones that are not to be asked.
     */
    fun find(keys: List<String>, far: Boolean, skip: Set<String> = emptySet()): Flow<NearPieces> = flow {
        val all = devices().toSet() + me()
        val whom = devices().filter { it !in skip }
        merge(*keys.groupBy(::isOwn).map { (own, some) -> find(some, own, far, all, HOPS, whom) }.toTypedArray()).collect { emit(it) }
    }

    private fun find(keys: List<String>, own: Boolean, far: Boolean, seen: Set<String>, hops: Int, whom: List<String> = devices().filter { it !in seen }): Flow<NearPieces> = channelFlow {
        val known = seen + devices() + me()
        whom.forEach { dev ->
            launch {
                for (key in keys) {
                    val o = ask(dev, own, JSONObject().put("op", "look").put("key", key).put("far", far).put("hops", hops).put("seen", JSONArray(known.toList())), if (far) 25_000 else 12_000)?.json ?: continue
                    val print = runCatching { Print(o.getLong("size"), o.getString("id"), o.getString("head")) }.getOrNull()?.takeIf { it.size > 0 && Print.isKey(it.key) } ?: continue
                    // Asked for by what is in it.
                    if (key.startsWith("p:") && key.drop(2) != print.key) continue
                    send(NearPieces(dev, key, own, print, o.optString("name").take(200), hops, known, far))
                    break
                }
            }
        }
    }

    /** Waits until a phone nearby has one of [keys] itself, or knows one that has. */
    suspend fun await(keys: List<String>) {
        around.transformLatest { if (it.isNotEmpty()) find(keys, false).firstOrNull()?.let { emit(Unit) } }.first()
    }

    /**
     * Gets a file from nearby phones, and from [own] (the Hub or a site) beside them when it answers. Goes on where [part] stops, when it is of the same file.
     * [known]: the size it should have, when that is known; [print]: what it must be. False when no phone has it, or theirs is not the same file: nothing was done.
     */
    suspend fun fetch(
        keys: List<String>, part: File, own: (suspend () -> Pieces)? = null, known: Long? = null, print: String? = null,
        check: () -> Unit = {}, onSize: (Long, Pieces?) -> Unit = { _, _ -> }, onBytes: (Long) -> Unit = {},
        /** Where it comes from now: whether [own] gives, and how many phones. */
        onSources: (own: Boolean, phones: Int) -> Unit = { _, _ -> }
    ): Boolean = coroutineScope {
        if (around.value.isEmpty()) return@coroutineScope false
        suspend fun opened(): Pair<Pieces, Print>? = own?.let { o ->
            val job = scope.async { runCatching { o().let { it to it.print() } }.getOrNull() }
            withTimeoutOrNull(12_000) { job.await() }
        }
        val mine = opened()
        val at = part.length()
        // An own download goes on by itself when phones have something else.
        val start = if (at >= Print.PART) Print.hash(part.inputStream().use { s -> ByteArray(Print.PART).also { b -> var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r } } }) else null
        fun fits(p: Print) = when {
            print != null && p.key != print -> false
            mine != null -> p == mine.second
            // Another edition than the one that is half here.
            at > 0 && known != null -> p.size == known && (start == null || start == p.head)
            else -> true
        }
        val found = Channel<NearPieces>(Channel.UNLIMITED)
        val finder = launch { try { find(keys, far = mine == null).collect { found.send(it) } } finally { found.close() } }
        var first: NearPieces? = null
        for (p in found) if (fits(p.print())) { first = p; break }
        val ref = first?.print()
        if (ref == null) { finder.cancel(); return@coroutineScope false }
        // Less than a piece is not worth comparing.
        val from = if (at in 1..ref.size && start != null && start == ref.head) at else 0L.also { part.delete() }
        onSize(ref.size, mine?.first)
        part.parentFile?.mkdirs()
        var got = from
        FileOutputStream(part, true).use { out ->
            val swarm = Swarm(ref.size, from, scope) { b -> out.write(b); got += b.size; onBytes(got) }
            fun tell() = swarm.sources().let { s -> onSources(s.any { it !is NearPieces }, s.filterIsInstance<NearPieces>().distinctBy { it.dev }.size) }
            swarm.run(listOfNotNull(mine?.first, first), check = { check(); tell() }) { add ->
                for (p in found) if (p.print() == ref) add(p)
                // Others come and go.
                while (true) {
                    val now = devices().toSet()
                    withTimeoutOrNull(if (swarm.sources().isEmpty()) 1_000L else 15_000L) { around.first { a -> a.map { it.dev }.toSet() != now } }
                    val there = swarm.sources()
                    val away = there.none { it !is NearPieces }
                    if (away && own != null) opened()?.let { (p, its) -> if (its == ref) add(p) }
                    find(keys, far = away && swarm.sources().none { it !is NearPieces }, skip = there.filterIsInstance<NearPieces>().map { it.dev }.toSet()).collect { if (it.print() == ref) add(it) }
                }
            }
        }
        finder.cancel()
        true
    }

    /** A file read where it is, for looking into it without a copy. */
    suspend fun ranges(item: NearItem): RemoteFile.Ranges {
        val keys = listOf("p:" + item.print)
        suspend fun other() = find(keys, true).firstOrNull() ?: throw IOException("The phone that has it is out of reach.")
        val first = other()
        return object : RemoteFile.Ranges {
            override val name = item.about.name
            override val size = first.size
            @Volatile private var source: Pieces = first
            // Called by readers of files, which wait.
            override fun read(from: Long, length: Int): ByteArray = try {
                runBlocking {
                    var at = 0
                    val out = ByteArray(length)
                    while (at < length) {
                        val n = minOf(length - at, READ)
                        val b = try { source.read(from + at, n) } catch (_: IOException) { other().also { source = it }.read(from + at, n) }
                        b.copyInto(out, at)
                        at += n
                    }
                    out
                }
            } catch (_: InterruptedException) { throw InterruptedIOException("Stopped") }
        }
    }

    // ---------------- Maps, tile by tile ----------------

    private suspend fun giveTiles(q: JSONObject, map: String, own: Boolean, hops: Int, seen: Set<String>): StandInMessage = coroutineScope {
        val out = ByteArrayOutputStream()
        val to = DataOutputStream(out)
        val lock = Any()
        fun give(t: Tile, n: NearTile) = synchronized(lock) { if (out.size() < MOST) HubTiles.pack(to, t.first, t.second, t.third, n.savedAt, n.bytes) }
        val wanted = tiles(q).take(MOST_BATCH)
        val left = java.util.Collections.synchronizedSet(LinkedHashSet<Tile>())
        for (t in wanted) if (out.size() < MOST) shelf.tile(map, t.first, t.second, t.third)?.let { give(t, it) } ?: left.add(t)
        if (q.optBoolean("far") && left.isNotEmpty()) withTimeoutOrNull(FAR_MS) {
            val some = Semaphore(4)
            left.toList().map { t -> async { some.withPermit { shelf.farTile(map, t.first, t.second, t.third, q.optBoolean("many"))?.let { give(t, it); left.remove(t) } } } }.awaitAll()
            if (left.isNotEmpty() && hops > 0) tiles(map, own, left.toList(), true, q.optBoolean("many"), devices().filter { it !in seen }, hops - 1, seen + devices()) { t, n -> give(t, n) }
        }
        StandInMessage(JSONObject(), synchronized(lock) { out.toByteArray() })
    }

    /** What each phone in reach has saved of an online map. Those with an older version of Ready are not in it. */
    suspend fun lists(map: String): List<TileList> = coroutineScope {
        devices().map { dev -> async {
            val tiles = ArrayList<Tile>()
            var bytes = 0L
            try {
                while (tiles.size < MOST_LISTED) {
                    val a = ask(dev, false, JSONObject().put("op", "index").put("map", map).put("from", tiles.size), 30_000) ?: return@async null
                    val got = TileList.unpack(a.data, MOST_LISTED - tiles.size)
                    tiles += got
                    bytes = a.json.optLong("bytes").coerceAtLeast(0)
                    if (got.isEmpty() || a.json.optInt("next") != tiles.size || tiles.size >= a.json.optInt("count")) break
                }
            } catch (_: IOException) { return@async null }
            TileList(tiles, bytes)
        } }.awaitAll().filterNotNull()
    }

    /**
     * Gets tiles of a map from the phones around, each from one that has it, all at once. [far]: what none has, they get from the Hub, the internet or phones
     * further away. Only [most] are asked for in that way. [each] gets what came. Returns how many came from further away.
     */
    suspend fun tiles(map: String, list: List<Tile>, far: Boolean, many: Boolean, most: Int = Int.MAX_VALUE, each: suspend (Tile, NearTile) -> Unit): Int {
        val left = java.util.Collections.synchronizedSet(LinkedHashSet(list))
        val own = HUB_MAP.matches(map)
        val took: suspend (Tile, NearTile) -> Unit = { t, n -> if (left.remove(t)) each(t, n) }
        val devs = devices()
        if (devs.isEmpty() || list.isEmpty()) return 0
        val seen = devs.toSet() + me()
        tiles(map, own, list, false, many, devs, 0, seen, took)
        val rest = left.toList().take(most)
        if (!far || rest.isEmpty()) return 0
        tiles(map, own, rest, true, many, devices(), HOPS, seen, took)
        return rest.count { it !in left }
    }

    private suspend fun tiles(map: String, own: Boolean, list: List<Tile>, far: Boolean, many: Boolean, devs: List<String>, hops: Int, seen: Set<String>, each: suspend (Tile, NearTile) -> Unit) = coroutineScope {
        val lock = Any()
        // Who may still have each.
        val owners = LinkedHashMap<Tile, MutableSet<String>>()
        if (far) list.forEach { owners[it] = devs.toMutableSet() }
        else devs.map { dev -> async {
            for (part in list.chunked(MOST_TILES)) {
                val has = ask(dev, own, request("has", map, part), 15_000)?.json?.optString("has") ?: break
                synchronized(lock) { part.forEachIndexed { i, t -> if (has.getOrNull(i) == '1') owners.getOrPut(t) { HashSet() } += dev } }
            }
        } }.awaitAll()
        val busy = HashSet<Tile>()
        val batch = if (far) (if (many) 12 else 4) else if (many) MOST_BATCH else 8
        for (dev in devs) repeat(2) {
            launch {
                while (true) {
                    val part = synchronized(lock) {
                        // Those that only this one has first: the others have work without them.
                        val mine = owners.filter { it.key !in busy && dev in it.value }
                        (if (many && !far) mine.entries.sortedBy { it.value.size } else mine.entries).take(batch).map { it.key }.also { busy += it }
                    }
                    if (part.isEmpty()) {
                        // One that is being asked for elsewhere may come back.
                        if (synchronized(lock) { owners.none { dev in it.value } }) break
                        delay(50); continue
                    }
                    val asked = part.toSet()
                    val got = LinkedHashMap<Tile, NearTile>()
                    val answer = try {
                        ask(dev, own, request("tiles", map, part).put("far", far).put("many", many).put("hops", hops).put("seen", JSONArray(seen.toList())), if (far) FAR_MS + 10_000 else 30_000)
                    } catch (e: CancellationException) { throw e }
                    if (answer != null) try {
                        HubTiles.read(ByteArrayInputStream(answer.data)) { z, x, y, at, b -> Triple(z, x, y).let { if (it in asked && isGood(map, b)) got[it] = NearTile(at, b) } }
                    } catch (_: IOException) { }
                    synchronized(lock) {
                        busy -= asked
                        got.keys.forEach { owners.remove(it) }
                        if (answer == null) owners.values.forEach { it -= dev }
                        // A full answer leaves some for the next one; an answer without any of them says it has none.
                        else if (got.isEmpty() || answer.data.size < MOST) part.forEach { t -> if (t !in got) owners[t]?.remove(dev) }
                        owners.values.removeAll { it.isEmpty() }
                    }
                    got.forEach { (t, n) -> each(t, n) }
                }
            }
        }
    }

    private fun request(op: String, map: String, tiles: List<Tile>) = JSONObject().put("op", op).put("map", map).put("t", JSONArray().apply { tiles.forEach { (z, x, y) -> put(z); put(x); put(y) } })

    /** An online map has pictures only, and an empty one only where the map can have gaps. */
    private fun isGood(map: String, b: ByteArray): Boolean = OnlineMaps.byKey(map)?.let { if (b.isEmpty()) it.hasGaps else MbtilesMeta.sniff(b) != null } ?: true

    private class Wanted(val tile: Tile, val got: CompletableDeferred<NearTile?>)
    private val waiting = HashMap<Pair<String, Boolean>, MutableList<Wanted>>()
    /** What nobody had a moment ago. */
    private val none = ConcurrentHashMap<String, Long>()

    /** One tile for the screen. Those asked for at about the same time go together. */
    suspend fun tile(map: String, z: Int, x: Int, y: Int, far: Boolean): NearTile? {
        val id = "$map/$z/$x/$y/$far"
        if (around.value.isEmpty() || none[id]?.let { System.nanoTime() - it < NONE_NS } == true) return null
        val mine = Wanted(Triple(z, x, y), CompletableDeferred())
        val key = map to far
        val first = synchronized(waiting) { waiting.getOrPut(key) { ArrayList() }.also { it += mine }.size == 1 }
        if (first) scope.launch {
            delay(30)
            val all = synchronized(waiting) { waiting.remove(key).orEmpty() }
            val by = all.groupBy { it.tile }
            try { tiles(map, by.keys.toList(), far, false) { t, n -> by[t]?.forEach { it.got.complete(n) } } } catch (_: IOException) { } finally {
                all.forEach { w -> if (w.got.complete(null)) none["$map/${w.tile.first}/${w.tile.second}/${w.tile.third}/$far"] = System.nanoTime() }
            }
        }
        return mine.got.await()
    }

    // ---------------- The app itself ----------------

    /** Versions of the app that phones around have or can get, with the hashes of their signers. */
    suspend fun apps(): List<Pair<AppRelease, Set<String>>> = devices().let { apps(it, HOPS, it.toSet(), 8_000) }

    private suspend fun apps(devs: List<String>, hops: Int, seen: Set<String>, timeoutMs: Long): List<Pair<AppRelease, Set<String>>> = coroutineScope {
        devs.map { dev -> async {
            val a = ask(dev, false, JSONObject().put("op", "app").put("hops", hops).put("seen", JSONArray((seen + me()).toList())), timeoutMs)?.json?.optJSONArray("apps") ?: return@async emptyList()
            (0 until minOf(a.length(), MOST_APPS)).mapNotNull { i -> a.optJSONObject(i)?.let { o -> AppRelease.fromPhone(o)?.let { it to o.optJSONArray("signers").strings().take(10).toSet() } } }
        } }.awaitAll().flatten().distinctBy { it.first.key }
    }

    // ---------------- What there is ----------------

    private suspend fun collect(devs: List<String>, hops: Int, seen: Set<String>, timeoutMs: Long): List<NearItem> = coroutineScope {
        devs.map { dev -> async {
            val a = ask(dev, false, JSONObject().put("op", "shelf").put("hops", hops).put("seen", JSONArray((seen + me()).toList())), timeoutMs)?.json?.optJSONArray("items") ?: return@async emptyList()
            (0 until minOf(a.length(), MOST_ITEMS)).mapNotNull { i -> a.optJSONObject(i)?.let { o -> item(o, dev) } }
        } }.awaitAll().flatten().groupBy { it.print }.map { (_, same) -> same[0].copy(phones = same.flatMap { it.phones }.toSet()) }
    }

    private val again = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Looks at what the others have anew. */
    fun refresh() { again.value++ }

    /** Books, guides and maps of the phones around that are not on this one. Asked for while someone looks at it. */
    val items: StateFlow<List<NearItem>> = combine(around, again) { a, _ -> a.map { it.dev } }.transformLatest { devs ->
        // Bluetooth comes and goes.
        delay(if (devs.isEmpty()) 5_000 else 300)
        while (true) {
            val mine = shelf.items().map { it.first.key }.toSet()
            emit(collect(devs, HOPS, devs.toSet(), 20_000).filter { it.print !in mine }.sortedBy { it.about.title.lowercase() })
            if (devs.isEmpty()) break
            delay(60_000)
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // After everything above: others may ask at once.
    init {
        nearby.onSource = ::answer
        // Others are there, or the way to something is another one.
        scope.launch { around.collect { routes.clear(); none.clear() } }
    }

    private fun NearItem.toJson() = JSONObject().put("print", print).put("title", about.title.take(200)).put("kind", about.kind).put("name", about.name.take(160)).put("author", about.author.take(100))
        .put("category", about.category.take(60)).put("language", about.language.take(20)).put("description", about.description.take(300)).put("source_url", about.sourceUrl.takeUnless { '?' in it || '@' in it }.orEmpty() /* an address can hold a login */).put("map", about.map?.toJson() ?: JSONObject.NULL)

    /** What another phone says it has: only what is of use, and nothing longer than it should be. */
    private fun item(o: JSONObject, dev: String): NearItem? = runCatching {
        val print = o.getString("print").also { require(Print.isKey(it)) }
        val a = LibraryItem.fromJson(o)
        require(a.kind in KINDS)
        NearItem(
            print,
            LibraryItem(
                id = 0, title = a.title.take(200).ifBlank { "Untitled" }, kind = a.kind, name = PhoneLibrary.cleanName(a.name), author = a.author.take(100), category = a.category.take(60), language = a.language.take(20),
                description = a.description.take(300), size = Print.sizeOf(print), sourceUrl = a.sourceUrl.takeIf { it.startsWith("https://") && it.length < 2000 }.orEmpty(),
                map = a.map?.takeIf { m -> m.minZoom in 0..24 && m.maxZoom in m.minZoom..24 && m.bounds.all { it.isFinite() && it in -180.0..180.0 } && m.format in FORMATS }
            ),
            setOf(dev)
        )
    }.getOrNull()

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    companion object {
        /** Phones between the one that asks and the one that has it. */
        private const val HOPS = 2
        /** The largest answer, but for its last tile. */
        private const val MOST = 1 shl 20
        private const val READ = 256 * 1024
        private const val MOST_TILES = 3_000
        private const val MOST_BATCH = 64
        private const val MOST_ITEMS = 500
        /** Tiles of one map that a phone is believed to have. */
        private const val MOST_LISTED = 500_000
        private const val MOST_APPS = 10
        private const val FAR_MS = 15_000L
        private const val ROUTE_NS = 300_000_000_000L
        private const val NONE_NS = 60_000_000_000L
        private val KINDS = setOf("zim", "pdf", "epub", "text", "html", "image", "media", "mbtiles", "pmtiles", "other")
        private val FORMATS = setOf("pbf", "mvt", "png", "jpg", "jpeg", "webp")
        private val HUB_KEY = Regex("""lib:\d{1,15}|manual:\d{1,15}:\d{1,15}|mappdf:\d{1,15}""")
        private val HUB_MAP = Regex("""hub\d{1,15}""")
    }
}
