package com.example.data.repository

import com.example.data.local.LibraryMap
import com.example.data.local.LocalMap
import com.example.data.local.LocalMapStore
import com.example.data.local.OnlineMaps
import com.example.data.model.LibraryItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.DataInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** What this phone gives to phones nearby ([NearSources]): from its library, its map files, its saved tiles and its files of the Hub, or by its own way to the Hub and the internet. */
internal class NearShelf(
    private val library: () -> PhoneLibrary,
    private val maps: LocalMapStore,
    private val here: Here,
    private val web: OkHttpClient = WebPieces.strict()
) : NearSources.Shelf {
    /** The parts of the repository it needs. */
    interface Here {
        fun isOnline(): Boolean
        fun isMetered(): Boolean
        /** The PDF of a manual saved on this phone. */
        fun manual(fileId: Long): File?
        /** Whether the plan here says that this manual has this file. */
        suspend fun isOfManual(id: Long, fileId: Long): Boolean
        fun mapPdf(map: Long): File?
        suspend fun apps(): List<AppOffer>
        suspend fun hub(path: String): Pieces
        fun tileFile(source: String, z: Int, x: Int, y: Int): File
        suspend fun getTile(source: String, z: Int, x: Int, y: Int): ByteArray?
    }

    private val prints = ConcurrentHashMap<String, Print>()
    private val printing = Mutex()

    private inner class ItemPieces(private val item: LibraryItem) : Pieces {
        override val name = item.name.ifEmpty { item.file }
        override val size = item.size ?: 0
        override suspend fun read(from: Long, length: Int): ByteArray = withContext(Dispatchers.IO) { library().read(item, from).use { s -> ByteArray(length).also { DataInputStream(s).readFully(it) } } }
        override suspend fun print() = known("item${item.id}/$size") { Print.of(size, ::read) }
    }
    private inner class MapPieces(private val map: LocalMap, private val file: FilePieces = FilePieces(maps.fileOf(map), map.name + ".mbtiles")) : Pieces by file {
        override suspend fun print() = known("map${map.id}/$size") { file.print() }
    }

    private suspend fun known(key: String, make: suspend () -> Print): Print = prints[key] ?: printing.withLock { prints[key] ?: make().also { prints[key] = it } }

    private fun ready() = library().shareable().filter { (it.size ?: 0) > 0 && it.kind.isNotEmpty() }
    private suspend fun <T : Pieces> List<T>.withPrint(print: String): T? = firstOrNull { p -> p.size == Print.sizeOf(print) && try { p.print().key == print } catch (e: CancellationException) { throw e } catch (_: Exception) { false } }
    private fun files() = maps.list().filter { maps.fileOf(it).length() > 0 }

    override suspend fun held(key: String): Pieces? {
        val rest = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            "p" -> ready().map(::ItemPieces).withPrint(rest) ?: files().map { MapPieces(it) }.withPrint(rest)
            "url" -> ready().firstOrNull { it.sourceUrl == rest }?.let(::ItemPieces)
            "lib" -> ready().firstOrNull { it.hubId == rest.toLong() }?.let(::ItemPieces)
            "manual" -> here.manual(rest.substringAfter(':').toLong())?.let { FilePieces(it) }
            "app" -> here.apps().firstOrNull { it.release.key == key }?.file?.let { FilePieces(it) }
            "mappdf" -> here.mapPdf(rest.toLong())?.let { FilePieces(it) }
            else -> null
        }
    }

    override suspend fun far(key: String): Pieces? {
        if (!here.isOnline()) return null
        val rest = key.substringAfter(':')
        return when (key.substringBefore(':')) {
            // Books and maps can be gigabytes: not over a connection that costs.
            "url" -> if (here.isMetered()) null else WebPieces.open(web, rest)
            "lib" -> if (here.isMetered()) null else here.hub("/api/library/${rest.toLong()}/file?download=1")
            "manual" -> rest.substringBefore(':').toLong().let { id -> if (here.isOfManual(id, rest.substringAfter(':').toLong())) here.hub("/api/manuals/$id/file") else null }
            "app" -> if (here.isMetered()) null else here.apps().firstOrNull { it.release.key == key && !it.release.isNear }?.let { WebPieces.open(web, it.release.url) }
            "mappdf" -> here.hub("/api/maps/${rest.toLong()}/file")
            else -> null
        }
    }

    override suspend fun apps() = here.apps().filter { it.file != null || here.isOnline() && !here.isMetered() }

    override suspend fun items(): List<Pair<Print, LibraryItem>> = withContext(Dispatchers.IO) {
        ready().mapNotNull { i -> printOf(ItemPieces(i))?.let { it to i } } + files().mapNotNull { m -> printOf(MapPieces(m))?.let { it to m.asItem() } }
    }
    private suspend fun printOf(p: Pieces) = try { p.print() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private fun LocalMap.asItem() = LibraryItem(
        id = id, title = name, kind = "mbtiles", name = "$name.mbtiles",
        map = bounds?.let { LibraryMap(format, format, minZoom, maxZoom, it.toList(), attribution.orEmpty()) }
    )

    // ---- Tiles ----

    /** Where a map's tiles are on this phone: its own name for it. Null when it has none of it. */
    private suspend fun source(map: String): String? = when {
        OnlineMaps.byKey(map) != null -> map
        map.startsWith("hub") -> map.drop(3).toLong().let { n -> ready().firstOrNull { it.map != null && it.hubId != null && FieldsteadRepository.HUB_LIBRARY_MAPS + it.hubId == n }?.let { "lib${it.id}" } ?: map }
        else -> map.drop(2).let { print ->
            ready().firstOrNull { it.map != null && it.size == Print.sizeOf(print) && printOf(ItemPieces(it))?.key == print }?.let { "lib${it.id}" }
                ?: files().firstOrNull { maps.fileOf(it).length() == Print.sizeOf(print) && printOf(MapPieces(it))?.key == print }?.let { "local${it.id}" }
        }
    }
    private val sources = ConcurrentHashMap<String, Pair<Long, String>>()
    private suspend fun sourceOf(map: String): String? {
        if (OnlineMaps.byKey(map) != null) return map
        sources[map]?.takeIf { System.nanoTime() - it.first < 20_000_000_000L }?.let { return it.second.ifEmpty { null } }
        return source(map).also { sources[map] = System.nanoTime() to it.orEmpty() }
    }

    override suspend fun hasTile(map: String, z: Int, x: Int, y: Int): Boolean = withContext(Dispatchers.IO) {
        val s = sourceOf(map) ?: return@withContext false
        if (s.startsWith("lib") || s.startsWith("local")) here.getTile(s, z, x, y) != null else here.tileFile(s, z, x, y).isFile
    }

    override suspend fun tile(map: String, z: Int, x: Int, y: Int): NearTile? = withContext(Dispatchers.IO) {
        val s = sourceOf(map) ?: return@withContext null
        if (s.startsWith("lib") || s.startsWith("local")) here.getTile(s, z, x, y)?.let { NearTile(System.currentTimeMillis(), it) }
        else here.tileFile(s, z, x, y).let { f -> try { NearTile(f.lastModified(), f.readBytes()).takeIf { f.isFile } } catch (_: java.io.IOException) { null } }
    }

    private val lists = ConcurrentHashMap<String, Pair<Long, TileList>>()
    private val listing = Mutex()
    /** Kept for a minute: a long list is given in parts, and to several phones. */
    override suspend fun tileList(map: String): TileList = listing.withLock {
        lists[map]?.takeIf { System.nanoTime() - it.first < 60_000_000_000L }?.second
            ?: withContext(Dispatchers.IO) { TileList.of(here.tileFile(map, 0, 0, 0).parentFile!!.parentFile!!.parentFile!!, OnlineMaps.byKey(map)?.hasGaps == true) }.also { lists[map] = System.nanoTime() to it }
    }

    override suspend fun farTile(map: String, z: Int, x: Int, y: Int, many: Boolean): NearTile? {
        // Map files are here or not at all.
        if (map.startsWith("p:") || !here.isOnline() || many && here.isMetered()) return null
        if (sourceOf(map)?.let { it.startsWith("lib") } == true) return null
        here.getTile(map, z, x, y)
        // Also when the map has no picture there, which is worth knowing too.
        return tile(map, z, x, y)
    }
}
