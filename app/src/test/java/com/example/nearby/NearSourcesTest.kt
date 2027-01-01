package com.example.nearby

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.LocalMapStore
import com.example.data.local.ServerConfig
import com.example.data.local.ThemePreferences
import com.example.data.model.LibraryItem
import com.example.data.remote.ReadyApiClient
import com.example.data.repository.AppOffer
import com.example.data.repository.AppUpdater
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.HubVault
import com.example.data.repository.NearShelf
import com.example.data.repository.NearSources
import com.example.data.repository.NearTile
import com.example.data.repository.PhoneLibrary
import com.example.data.repository.Pieces
import com.example.data.repository.Print
import com.example.data.repository.Swarm
import com.example.data.repository.TileList
import com.example.data.repository.WebPieces
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Random
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Phones as a source of maps and documents for each other, over connections as Bluetooth and Wi-Fi Direct give them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NearSourcesTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val servers = ArrayList<HttpServer>()
    @After fun end() { scope.cancel(); servers.forEach { it.stop(0) } }

    private class Bytes(private val b: ByteArray, override val name: String = "file", private val waitMs: Long = 0, private val fails: () -> Boolean = { false }) : Pieces {
        val given = AtomicInteger()
        override val size = b.size.toLong()
        override val most get() = 1 shl 18
        override suspend fun read(from: Long, length: Int): ByteArray {
            delay(waitMs)
            if (fails()) throw IOException("away")
            given.addAndGet(length)
            return b.copyOfRange(from.toInt(), from.toInt() + length)
        }
    }

    /** A phone with [has] on it, and [reaches] by the Hub or the internet. */
    private inner class Phone(val name: String, hub: ByteArray? = HUB, family: ByteArray = FAMILY, on: Boolean = true, val shelf: NearSources.Shelf? = null) {
        val has = ConcurrentHashMap<String, Pieces>()
        val reaches = ConcurrentHashMap<String, Pieces>()
        var app: AppUpdater? = null
        val books = ArrayList<Pair<Print, LibraryItem>>()
        val tiles = ConcurrentHashMap<String, NearTile>()
        val farTiles = ConcurrentHashMap<String, NearTile>()
        val got = AtomicInteger()
        val fetched = AtomicInteger()
        val sharing = MutableStateFlow(on)
        val nearby = Nearby(folder.newFolder(), { listOf(family) }, { name to name }, { _, _, _ -> true }, {})
        val near = NearSources(scope, nearby, { name }, sharing, { hub }, shelf ?: object : NearSources.Shelf {
            override suspend fun held(key: String) = has[key] ?: app?.offers()?.firstOrNull { it.release.key == key }?.file?.let { com.example.data.repository.FilePieces(it) }
            override suspend fun apps() = app?.offers().orEmpty()
            override suspend fun far(key: String) = reaches[key]
            override suspend fun items() = books
            override suspend fun hasTile(map: String, z: Int, x: Int, y: Int) = tiles.containsKey("$map/$z/$x/$y")
            override suspend fun tile(map: String, z: Int, x: Int, y: Int) = tiles["$map/$z/$x/$y"]?.also { got.incrementAndGet() }
            override suspend fun tileList(map: String) = tiles.keys.filter { it.startsWith("$map/") }.map { k -> k.split('/').drop(1).map(String::toInt).let { (z, x, y) -> Triple(z, x, y) } }.sortedWith(TileList.ORDER).let { TileList(it, it.size * 17L) }
            override suspend fun farTile(map: String, z: Int, x: Int, y: Int, many: Boolean) = farTiles["$map/$z/$x/$y"]?.also { fetched.incrementAndGet() }
        })
    }

    private fun meet(a: Nearby, b: Nearby, way: Way = Way.WIFI, slow: Long = 0): () -> Unit {
        val server = ServerSocket(0)
        val one = Socket("127.0.0.1", server.localPort); val two = server.accept(); server.close()
        fun out(s: Socket): OutputStream = if (slow == 0L) s.getOutputStream() else object : FilterOutputStream(s.getOutputStream()) { override fun write(b: ByteArray) { Thread.sleep(slow); out.write(b) } }
        scope.launch { a.run(NearStream(way, true, one.getInputStream(), out(one)) { one.close() }, false) }
        scope.launch { b.run(NearStream(way, false, two.getInputStream(), out(two)) { two.close() }, false) }
        return { one.close(); two.close() }
    }
    private suspend fun together(a: Phone, b: Phone, way: Way = Way.WIFI, slow: Long = 0): () -> Unit {
        val end = meet(a.nearby, b.nearby, way, slow)
        until("${a.name} meets ${b.name}") { a.nearby.peers.value.any { it.dev == b.name } && b.nearby.peers.value.any { it.dev == a.name } }
        delay(100)
        return end
    }
    private suspend fun until(what: String, seconds: Int = 15, test: suspend () -> Boolean) =
        assertTrue("$what did not happen in time", withTimeoutOrNull(seconds * 1000L) { while (!test()) delay(20); true } == true)

    private fun random(size: Int, seed: Long = 1) = ByteArray(size).also { Random(seed).nextBytes(it) }
    private fun part() = File(folder.newFolder(), "x.part")
    private fun picture(n: Int) = NearTile(1_700_000_000_000L + n, byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0, 0, 0, 13, 73, 72, 68, 82) + n.toByte())

    @Test
    fun severalPhonesGiveDifferentPartsAtOnce() = runBlocking {
        val file = random(6_000_000)
        val me = Phone("me"); val a = Phone("a"); val b = Phone("b")
        val ofA = Bytes(file, waitMs = 40); val ofB = Bytes(file, waitMs = 40)
        a.has["url:https://x.org/f"] = ofA; b.has["url:https://x.org/f"] = ofB
        together(me, a); together(me, b)
        val to = part()
        val seen = ArrayList<Long>()
        assertTrue(me.near.fetch(listOf("url:https://x.org/f"), to, onBytes = { seen += it }))
        assertArrayEquals(file, to.readBytes())
        assertEquals(seen.sorted(), seen)
        assertTrue("a gave ${ofA.given}, b ${ofB.given}", ofA.given.get() > 1_000_000 && ofB.given.get() > 1_000_000)
    }

    @Test
    fun theInternetAndAPhoneTogetherAndWhenOneLeaves() = runBlocking {
        val file = random(5_000_000)
        val me = Phone("me"); val a = Phone("a")
        val theirs = Bytes(file, waitMs = 60)
        a.has["lib:7"] = theirs
        val leave = together(me, a)
        val web = Bytes(file, waitMs = 60)
        val to = part()
        val work = async(Dispatchers.Default) { me.near.fetch(listOf("lib:7"), to, own = { web }) }
        until("both give") { theirs.given.get() > 500_000 && web.given.get() > 500_000 }
        leave()
        assertTrue(work.await())
        assertArrayEquals(file, to.readBytes())

        // The other way around: the internet goes away in the middle.
        val c = Phone("c"); c.has["lib:7"] = Bytes(file, waitMs = 60)
        together(me, c)
        var gone = false
        val lost = Bytes(file, waitMs = 60) { gone }
        val again = part()
        val more = async(Dispatchers.Default) { me.near.fetch(listOf("lib:7"), again, own = { lost }) }
        until("begun") { lost.given.get() > 500_000 }
        gone = true
        assertTrue(more.await())
        assertArrayEquals(file, again.readBytes())
    }

    @Test
    fun aPhoneGetsItFromTheHubOrFromAnotherPhone() = runBlocking {
        val file = random(900_000)
        val me = Phone("me"); val a = Phone("a"); val b = Phone("b")
        // me – a – b: b has it, a is only the way there.
        b.has["manual:3:9"] = Bytes(file)
        together(me, a); together(a, b)
        val to = part()
        assertTrue(me.near.fetch(listOf("manual:3:9"), to))
        assertArrayEquals(file, to.readBytes())
        assertNull("not kept on the way", a.has["manual:3:9"])
        // Nobody has it: b reaches the Hub.
        val other = random(700_000, 2)
        b.reaches["manual:4:10"] = Bytes(other)
        val second = part()
        assertTrue(me.near.fetch(listOf("manual:4:10"), second))
        assertArrayEquals(other, second.readBytes())
        // Nobody can get it.
        assertFalse(me.near.fetch(listOf("manual:5:11"), part()))
    }

    @Test
    fun goesOnWhereItStoppedAndNeverMixesTwoEditions() = runBlocking {
        val file = random(3_000_000)
        val me = Phone("me"); val a = Phone("a")
        val theirs = Bytes(file)
        a.has["url:https://x.org/f"] = theirs
        together(me, a)
        val half = part().apply { writeBytes(file.copyOf(2_000_000)) }
        assertTrue(me.near.fetch(listOf("url:https://x.org/f"), half, known = 3_000_000))
        assertArrayEquals(file, half.readBytes())
        assertTrue("only the rest: ${theirs.given}", theirs.given.get() < 1_300_000)
        // Half of another edition of the same size is here, and the site gives that one.
        val newer = random(3_000_000, 5)
        val mine = part().apply { writeBytes(newer.copyOf(1_000_000)) }
        assertFalse(me.near.fetch(listOf("url:https://x.org/f"), mine, own = { Bytes(newer) }, known = 3_000_000))
        assertFalse(me.near.fetch(listOf("url:https://x.org/f"), mine, known = 3_000_000))
        assertEquals("left as it was", 1_000_000, mine.length())
        // What was chosen is known by what is in it.
        assertFalse(me.near.fetch(listOf("url:https://x.org/f"), part(), print = Print.of(3_000_000) { f, n -> newer.copyOfRange(f.toInt(), f.toInt() + n) }.key))
    }

    @Test
    fun whatBelongsToTheHubIsOnlyForItsPhonesAndOnlyWhenShared() = runBlocking {
        val file = random(200_000)
        val me = Phone("me"); val guest = Phone("guest", hub = null); val other = Phone("other", hub = ByteArray(32) { 9 }); val off = Phone("off", on = false); val a = Phone("a")
        for (k in listOf("lib:1", "url:https://x.org/f", "url:http://192.168.1.1/admin", "vault:1", "doc:3:9", "photo:1", "/data/secret")) a.has[k] = Bytes(file)
        for (p in listOf(me, guest, other, off)) together(p, a)
        assertTrue(me.near.fetch(listOf("lib:1"), part()))
        assertFalse(guest.near.fetch(listOf("lib:1"), part()))
        assertFalse(other.near.fetch(listOf("lib:1"), part()))
        assertTrue("the library is for the family", guest.near.fetch(listOf("url:https://x.org/f"), part()))
        for (k in listOf("url:http://192.168.1.1/admin", "vault:1", "doc:3:9", "photo:1", "/data/secret")) assertFalse(k, me.near.fetch(listOf(k), part()))
        assertFalse(off.near.fetch(listOf("url:https://x.org/f"), part()))
        // Even when asked for the Hub's in the open.
        val ask = Nearby.SOURCE + 0.toByte() + StandInMessage(org.json.JSONObject().put("op", "look").put("key", "lib:1")).bytes()
        assertNull(guest.nearby.call("a", ask, 3_000))
        a.sharing.value = false
        until("off") { a.near.around.value.isEmpty() }
        assertFalse(me.near.fetch(listOf("url:https://x.org/f"), part()))
    }

    @Test
    fun aStrangerWithAnotherFamilysKeyGetsNoConnection() = runBlocking {
        val a = Phone("a"); val stranger = Phone("stranger", family = ByteArray(16) { 3 })
        meet(a.nearby, stranger.nearby)
        delay(800)
        assertTrue(a.near.around.value.isEmpty() && stranger.near.around.value.isEmpty())
    }

    @Test
    fun tilesComeFromWhoeverHasThem() = runBlocking {
        val me = Phone("me"); val a = Phone("a"); val b = Phone("b"); val c = Phone("c")
        val all = (0 until 300).map { Triple(12, 100 + it / 20, 200 + it % 20) }
        fun name(t: Triple<Int, Int, Int>) = "osm/${t.first}/${t.second}/${t.third}"
        all.forEachIndexed { i, t -> if (i < 120) a.tiles[name(t)] = picture(i) else if (i < 240) b.tiles[name(t)] = picture(i) else if (i < 280) a.farTiles[name(t)] = picture(i) else if (i < 290) c.tiles[name(t)] = picture(i) }
        together(me, a); together(me, b); together(b, c)
        val got = ConcurrentHashMap<Triple<Int, Int, Int>, NearTile>()
        val twice = AtomicInteger()
        val far = me.near.tiles("osm", all, far = true, many = true) { t, n -> if (got.put(t, n) != null) twice.incrementAndGet() }
        assertEquals(290, got.size)
        assertEquals(0, twice.get())
        assertEquals("from the internet of a, and from c", 50, far)
        all.take(290).forEachIndexed { i, t -> assertEquals(picture(i).savedAt, got[t]!!.savedAt); assertArrayEquals(picture(i).bytes, got[t]!!.bytes) }
        assertTrue(a.got.get() >= 120 && b.got.get() >= 120)
        // Without asking them to use their internet, and no more of it than allowed.
        got.clear()
        assertEquals(0, me.near.tiles("osm", all, far = false, many = true) { t, n -> got[t] = n })
        assertEquals(240, got.size)
        val before = a.fetched.get()
        me.near.tiles("osm", all.drop(240).take(40), far = true, many = true, most = 10) { _, _ -> }
        assertTrue("${a.fetched.get() - before} of 10", a.fetched.get() - before in 1..10)
        // One by one, as the screen asks.
        assertArrayEquals(picture(5).bytes, me.near.tile("osm", 12, 100, 205, false)!!.bytes)
        assertNull(me.near.tile("osm", 12, 114, 219, true))
        // Something that is not a picture is not taken.
        a.tiles["osm/3/1/1"] = NearTile(1, "<html>".toByteArray())
        assertNull(me.near.tile("osm", 3, 1, 1, false))
    }

    @Test
    fun aMessageDoesNotWaitForAFile() = runBlocking {
        val me = Phone("me"); val a = Phone("a")
        a.has["lib:1"] = Bytes(random(3_000_000))
        a.nearby.onCall = { _, b -> b.reversedArray() }
        together(me, a, Way.BLUETOOTH, slow = 20)
        val work = launch(Dispatchers.Default) { me.near.fetch(listOf("lib:1"), part()) }
        delay(1_500)
        val began = System.nanoTime()
        assertArrayEquals(byteArrayOf(2, 1), me.nearby.call("a", byteArrayOf(1, 2), 10_000))
        val ms = (System.nanoTime() - began) / 1_000_000
        assertTrue("took $ms ms", ms < 700)
        work.cancel()
    }

    @Test
    fun aSourceThatIsSlowOrBrokenIsMadeUpFor() = runBlocking {
        val file = random(4_000_000)
        val out = java.io.ByteArrayOutputStream()
        val slow = Bytes(file, waitMs = 1_500); val fast = Bytes(file, waitMs = 10); val broken = Bytes(file) { true }
        val began = System.nanoTime()
        Swarm(file.size.toLong(), 0, scope) { out.write(it) }.run(listOf(slow, fast, broken))
        assertArrayEquals(file, out.toByteArray())
        assertTrue("not at the pace of the slow one", System.nanoTime() - began < 8e9)
        val e = runCatching { Swarm(file.size.toLong(), 0, scope) { }.run(listOf(Bytes(file) { true }), patienceMs = 200) }.exceptionOrNull()
        assertTrue("$e", e is IOException)
    }

    @Test
    fun addressesOfTheOwnNetworkAreNotFetchedForOthers() = runBlocking {
        for (a in listOf("127.0.0.1", "10.1.2.3", "192.168.1.1", "172.16.0.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "::1", "fd00::1", "fe80::1", "::ffff:192.168.1.1")) assertFalse(a, WebPieces.isPublic(InetAddress.getByName(a)))
        for (a in listOf("1.1.1.1", "2606:4700::1111")) assertTrue(a, WebPieces.isPublic(InetAddress.getByName(a)))
        val asked = AtomicInteger()
        val url = serve { asked.incrementAndGet(); random(10) }
        assertTrue(runCatching { WebPieces.open(WebPieces.strict(), "$url/x") }.isFailure)
        assertEquals(0, asked.get())
        assertEquals(10L, WebPieces.open(WebPieces.strict { true }, "$url/x").size)
    }

    private fun serve(data: (String) -> ByteArray): String {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { x -> x.use {
                val b = data(x.requestURI.path)
                val m = Regex("bytes=(\\d+)-(\\d*)").find(x.requestHeaders.getFirst("Range").orEmpty())
                val from = m?.groupValues?.get(1)?.toInt() ?: 0
                val to = m?.groupValues?.get(2)?.toIntOrNull()?.coerceAtMost(b.size - 1) ?: (b.size - 1)
                if (m != null) x.responseHeaders.add("Content-Range", "bytes $from-$to/${b.size}")
                x.sendResponseHeaders(if (m != null) 206 else 200, to - from + 1L)
                x.responseBody.write(b, from, to - from + 1)
            } }
            start()
        }
        servers += s
        return "http://127.0.0.1:${s.address.port}"
    }

    // ---- With the library and the maps of the app ----

    @Test
    fun aListOfTilesIsSmallAndGivenInParts() = runBlocking {
        val all = ((0 until 5).flatMap { x -> (0 until 1000).map { Triple(14, 100 + x, it) } } + (0 until 50).map { Triple(15, it, 7 * it) }).sortedWith(TileList.ORDER)
        val (whole, end) = TileList.pack(all, 0, 1_000_000)
        assertEquals(all.size, end)
        assertEquals(55 * 11, whole.size)
        assertEquals(all, TileList.unpack(whole, 1_000_000))
        val (first, next) = TileList.pack(all, 0, 40)
        assertEquals(3000, next)
        assertEquals(all, TileList.unpack(first, 1_000_000) + TileList.unpack(TileList.pack(all, next, 1_000_000).first, 1_000_000))
        // A few bytes that stand for more than is allowed, and a tile that can't be.
        assertEquals(0, TileList.unpack(whole, 10).size)
        assertTrue(runCatching { TileList.unpack(byteArrayOf(2, 0, 0, 0, 9, 0, 0, 0, 0, 0, 1), 10) }.isFailure)
        // What is in a folder, without what is half there.
        val dir = folder.newFolder()
        fun put(path: String, size: Int) = File(dir, path).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(size)) }
        put("3/2/10.tile", 1); put("3/2/2.tile", 5); put("3/2/4.tile.x.part", 9); put("3/2/5.tile", 9); put("3/1/1.tile", 0)
        // Only 8 rows at zoom 3.
        assertEquals(listOf(Triple(3, 2, 2), Triple(3, 2, 5)), TileList.of(dir, gaps = false).tiles)
        assertEquals(listOf(Triple(3, 1, 1), Triple(3, 2, 2), Triple(3, 2, 5)) to 14L, TileList.of(dir, gaps = true).let { it.tiles to it.bytes })
        // From one that shares nothing, or nothing of the kind.
        val me = Phone("me"); val a = Phone("a")
        for (i in 0 until 30) a.tiles["osm/12/1/$i"] = picture(i)
        together(me, a)
        assertEquals(listOf(30), me.near.lists("osm").map { it.tiles.size })
        assertTrue("only online maps", me.near.lists("hub1").isEmpty())
    }

    @Test
    fun saysWhereADownloadComesFrom() = runBlocking {
        val file = random(4_000_000)
        val me = Phone("me"); val a = Phone("a"); val b = Phone("b")
        for (p in listOf(a, b)) { p.has["lib:7"] = Bytes(file, waitMs = 60); together(me, p) }
        val seen = java.util.Collections.synchronizedSet(LinkedHashSet<Pair<Boolean, Int>>())
        assertTrue(me.near.fetch(listOf("lib:7"), part(), own = { Bytes(file, waitMs = 60) }, onSources = { own, n -> seen += own to n }))
        assertTrue("$seen", (true to 2) in seen)
        seen.clear()
        assertTrue(me.near.fetch(listOf("lib:7"), part(), onSources = { own, n -> seen += own to n }))
        assertTrue("$seen", (false to 2) in seen && seen.none { it.first })
    }

    private val noHub = object : HubVault.Hub {
        override suspend fun reachable() = false
        override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = throw IllegalStateException("No Hub")
        override suspend fun saveCookie(cookie: String) {}
    }
    private fun library() = PhoneLibrary(context, scope, ReadyApiClient(), noHub, folder.newFolder(), "http://127.0.0.1:1", retryMs = listOf(10, 10))
    private fun shelf(l: PhoneLibrary, metered: Boolean = false) = NearShelf({ l }, LocalMapStore(context), object : NearShelf.Here {
        override fun isOnline() = false
        override fun isMetered() = metered
        override fun manual(fileId: Long): File? = null
        override suspend fun isOfManual(id: Long, fileId: Long) = false
        override fun mapPdf(map: Long): File? = null
        override suspend fun apps() = emptyList<AppOffer>()
        override suspend fun hub(path: String): Pieces = throw IOException()
        override fun tileFile(source: String, z: Int, x: Int, y: Int) = File(folder.root, "none")
        override suspend fun getTile(source: String, z: Int, x: Int, y: Int): ByteArray? = null
    }, OkHttpClient())

    @Test
    fun aBookOfAnotherPhoneIsReadThereAndCopied() = runBlocking {
        val theirs = library(); val mine = library()
        val zim = theirs.import(Uri.fromFile(File(javaClass.getResource("/library/sample.zim")!!.toURI())), inPlace = false)
        val a = Phone("a", hub = null, shelf = shelf(theirs)); val me = Phone("me", hub = null, shelf = shelf(mine))
        mine.near = me.near
        together(me, a)
        val found = withTimeoutOrNull(15_000) { me.near.items.first { it.isNotEmpty() } }!!.single()
        assertEquals(listOf("Survival wiki", "zim"), listOf(found.about.title, found.about.kind))
        assertEquals(setOf("a"), found.phones)
        val p = mine.preview(found)
        assertEquals("C/Water", p.source!!.home())
        p.close()
        val copy = mine.saveFromNear(found)
        until("copied") { mine.item(copy.id)!!.isReady }
        assertArrayEquals(theirs.fileOf(zim).readBytes(), mine.fileOf(mine.item(copy.id)!!).readBytes())
        assertTrue("not twice", runCatching { mine.saveFromNear(found) }.isFailure && mine.items.value.size == 1)
        me.near.refresh()
        until("no longer listed") { me.near.items.first().isEmpty() }
    }

    @Test
    fun aCopyWaitsUntilThePhoneComesBack() = runBlocking {
        val theirs = library(); val mine = library()
        theirs.import(Uri.fromFile(File(javaClass.getResource("/library/book.epub")!!.toURI())), inPlace = false)
        val a = Phone("a", hub = null, shelf = shelf(theirs)); val me = Phone("me", hub = null, shelf = shelf(mine))
        mine.near = me.near
        val leave = together(me, a)
        val found = withTimeoutOrNull(15_000) { me.near.items.first { it.isNotEmpty() } }!!.single()
        leave()
        until("gone") { me.near.around.value.isEmpty() }
        val copy = mine.saveFromNear(found)
        until("waits") { mine.item(copy.id)!!.error == "Waiting for a phone nearby that has it" }
        together(me, a)
        mine.start()
        until("copied") { mine.item(copy.id)!!.isReady }
    }

    @Test
    fun aDownloadOfTheWebGoesOnWithPhonesThatHaveIt() = runBlocking {
        val file = File(javaClass.getResource("/library/sample.zim")!!.toURI()).readBytes() + random(6_000_000)
        val url = serve { Thread.sleep(150); file }
        val mine = library()
        val a = Phone("a"); val me = Phone("me", shelf = shelf(mine))
        val theirs = Bytes(file, waitMs = 20)
        // By HTTPS only: this address is another one for them, so they know it by what is in it.
        mine.near = me.near
        a.has["p:" + theirs.print().key] = theirs
        theirs.given.set(0)
        together(me, a)
        val to = part()
        assertTrue(me.near.fetch(listOf("p:" + theirs.print().key), to, own = { WebPieces.open(OkHttpClient(), "$url/s.zim") }))
        assertArrayEquals(file, to.readBytes())
        assertTrue("${theirs.given}", theirs.given.get() in 500_000..5_900_000 + 400_000)
    }

    @Test
    fun theMapGetsItsTilesFromPhonesNearbyWithoutInternet() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        try {
            val prefs = ThemePreferences(context)
            prefs.setNearby(bluetooth = true, wifi = false)
            context.filesDir.resolve("map_tiles").deleteRecursively()
            val internet = AtomicInteger()
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs,
                apiClient = ReadyApiClient { internet.incrementAndGet(); "http://127.0.0.1:1/" }
            )
            repo.messenger.store["channel"] = "ab".repeat(16)
            repo.nearSources
            val a = Phone("a", family = "ab".repeat(16).unhexed())
            for (i in 0 until 60) a.tiles["osm/12/100/$i"] = picture(i)
            for (i in 60 until 80) a.farTiles["osm/12/100/$i"] = picture(i)
            meet(repo.messenger.nearby, a.nearby)
            until("in reach") { repo.nearSources.around.value.isNotEmpty() && a.near.around.value.isNotEmpty() }
            assertArrayEquals(picture(7).bytes, repo.mapTile("osm", 12, 100, 7))
            assertTrue("kept for later", repo.isMapTileCached("osm", 12, 100, 7))
            assertArrayEquals("through the other's internet", picture(65).bytes, repo.mapTile("osm", 12, 100, 65))
            val steps = java.util.Collections.synchronizedList(ArrayList<Int>())
            val r = repo.saveMapTiles("osm", (0 until 90).map { Triple(12, 100, it) }) { steps += it }
            assertEquals(80 to false, r.saved to r.refused)
            assertEquals(90, steps.last())
            assertEquals("60 that it had, and 20 by its internet, but for the two that were looked at", 78, r.near)

            // All that it has saved of a map, without asking it to use its internet.
            for (i in 0 until 400) a.tiles["opentopo/13/${500 + i / 50}/${i % 50}"] = picture(i)
            a.farTiles["opentopo/13/600/1"] = picture(1)
            repo.refreshNearTiles()
            assertEquals(mapOf("opentopo" to TileList.Status(400, 400 * 17L)), repo.nearTiles.value)
            val went = java.util.Collections.synchronizedList(ArrayList<Pair<Int, Int>>())
            assertEquals(FieldsteadRepository.CopiedTiles(400, 400), repo.copySavedTiles("opentopo") { d, t -> went += d to t })
            assertEquals(400 to 400, went.last())
            assertArrayEquals(picture(51).bytes, repo.mapTile("opentopo", 13, 501, 1))
            until("nothing left to copy") { repo.nearTiles.value.isEmpty() }
            assertEquals(0, repo.copySavedTiles("opentopo") { _, _ -> }.saved)
            assertEquals(0, internet.get())
        } finally { ThemePreferences(context).setNearby(bluetooth = false, wifi = false); db.close() }
    }

    /** [context] of its own, as each phone keeps its own update. */
    private fun updater(version: String, apk: File?, near: NearSources? = null, problem: String? = null) = AppUpdater(object : android.content.ContextWrapper(context) {
        private val files = folder.newFolder()
        override fun getCacheDir() = files
        override fun getSharedPreferences(name: String, mode: Int) = context.getSharedPreferences(name + files.name, mode)
    }, scope, version, "http://127.0.0.1:1/latest", "http://127.0.0.1:1/", { apk }, { problem }).also { it.near = near }

    @Test
    fun aNewerVersionOfTheAppComesFromAPhoneNearby() = runBlocking {
        fun apk(seed: Long) = File(folder.newFolder(), "base.apk").apply { writeBytes(random(2_500_000, seed)) }
        val new = apk(84)
        val old = Phone("old"); val same = Phone("same"); val newer = Phone("newer")
        old.app = updater("1.83", apk(83), old.near); same.app = updater("1.83", apk(83), same.near); newer.app = updater("1.100", new, newer.near)
        together(old, same)
        assertFalse("nothing newer around", old.app!!.lookNearby())
        assertNull(old.app!!.state.value.available)
        // old – same – newer: through the one between.
        together(same, newer)
        assertTrue(old.app!!.lookNearby())
        assertEquals("1.100" to true, old.app!!.state.value.available!!.let { it.version to it.isNear })
        assertFalse("not the other way", newer.app!!.lookNearby())
        // GitHub is out of reach, which is no error then.
        assertTrue(old.app!!.check())
        assertEquals("", old.app!!.state.value.error)
        old.app!!.download()
        until("downloaded") { old.app!!.state.value.let { it.ready || it.error.isNotEmpty() } }
        assertEquals("", old.app!!.state.value.error)
        assertArrayEquals(new.readBytes(), old.app!!.offers().first { it.release.version == "1.100" }.file!!.readBytes())
        // One that Android would refuse is not offered to install.
        val foreign = Phone("foreign").also { it.app = updater("1.83", null, it.near, problem = "it is signed with another key") }
        together(foreign, newer)
        assertTrue(foreign.app!!.lookNearby())
        foreign.app!!.download()
        until("refused") { foreign.app!!.state.value.error.contains("another key") }
        assertFalse(foreign.app!!.state.value.ready)
    }

    private fun String.unhexed() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private companion object { val FAMILY = ByteArray(16) { 7 }; val HUB = ByteArray(32) { 5 } }
}
