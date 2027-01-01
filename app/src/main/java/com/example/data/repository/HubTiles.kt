package com.example.data.repository

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/**
 * Which tiles of one online map the Hub has: browsers send it what they save (the Hub's `server/tilecache.mjs`).
 * Made from its list: for each tile the zoom, column, row (4 bytes each) and when it was saved (ms, 8 bytes), as
 * `TILE_HEAD` in the Hub's `shared/maptiles.mjs`: change both.
 */
class HubTiles(val rev: Long, val bytes: Long, list: ByteArray) {
    private val ids: LongArray
    private val times: LongArray
    val count: Int get() = ids.size

    init {
        val b = ByteBuffer.wrap(list)
        val all = ArrayList<Pair<Long, Long>>(list.size / HEAD)
        while (b.remaining() >= HEAD) {
            val z = b.int; val x = b.int; val y = b.int; val at = b.long
            if (isTile(z, x, y)) all += id(z, x, y) to at
        }
        all.sortBy { it.first }
        ids = LongArray(all.size) { all[it].first }
        times = LongArray(all.size) { all[it].second }
    }

    /** When the Hub's copy of a tile was saved, null when it has none. */
    fun savedAt(z: Int, x: Int, y: Int): Long? = ids.binarySearch(id(z, x, y)).takeIf { it >= 0 }?.let { times[it] }

    /** The tiles that are not in [dir], the map's folder on the phone. */
    fun missingIn(dir: File): List<Triple<Int, Int, Int>> {
        var column = -1L
        var there = emptySet<String>()
        val out = ArrayList<Triple<Int, Int, Int>>()
        for (n in ids) {
            val z = (n shr 48).toInt(); val x = (n shr 24 and PART).toInt(); val y = (n and PART).toInt()
            // Sorted, so each folder is listed once.
            if (n shr 24 != column) { column = n shr 24; there = File(dir, "$z/$x").list()?.toSet().orEmpty() }
            if ("$y.tile" !in there) out += Triple(z, x, y)
        }
        return out
    }

    /** The Hub's copy of a map, for the list of maps: [missing] tiles, about [missingBytes] in all, are not on this phone. */
    data class Status(val count: Int, val bytes: Long, val missing: Int) {
        val missingBytes: Long get() = if (count == 0) 0 else bytes * missing / count
    }

    companion object {
        private const val HEAD = 20
        private const val PART = 0xFFFFFFL
        private const val MAX_TILE = 8 * 1024 * 1024
        private fun id(z: Int, x: Int, y: Int) = (z.toLong() shl 48) or (x.toLong() shl 24) or y.toLong()
        fun isTile(z: Int, x: Int, y: Int) = z in 0..24 && x in 0 until (1 shl z) && y in 0 until (1 shl z)

        /**
         * Saves tiles that come in one piece, from the Hub or another phone, in a map's folder: each as in the list, then
         * the size of its picture (4 bytes) and the picture. Never replaces a newer tile. [each] gets every tile, and whether it was new.
         */
        fun unpack(from: InputStream, dir: File, each: (z: Int, x: Int, y: Int, new: Boolean) -> Unit) = read(from) { z, x, y, saved, b ->
            val to = File(dir, "$z/$x/$y.tile")
            // One without a picture says that the map has none there.
            val new = !(to.isFile && (to.lastModified() >= saved || b.isEmpty()))
            if (new) save(to, b, saved)
            each(z, x, y, new)
        }

        fun pack(to: java.io.DataOutputStream, z: Int, x: Int, y: Int, savedAt: Long, b: ByteArray) {
            to.writeInt(z); to.writeInt(x); to.writeInt(y); to.writeLong(savedAt); to.writeInt(b.size); to.write(b)
        }

        /** Reads the packed form, without saving anything. */
        fun read(from: InputStream, each: (z: Int, x: Int, y: Int, savedAt: Long, bytes: ByteArray) -> Unit) {
            val s = DataInputStream(from)
            while (true) {
                val z = try { s.readInt() } catch (_: EOFException) { break }
                val x = s.readInt(); val y = s.readInt(); val saved = s.readLong(); val size = s.readInt()
                if (!isTile(z, x, y) || size !in 0..MAX_TILE) throw IOException("The map is damaged")
                each(z, x, y, saved, ByteArray(size).also(s::readFully))
            }
        }

        fun save(to: File, bytes: ByteArray, savedAt: Long) {
            to.parentFile?.mkdirs()
            // The same tile can come from the Hub and a phone at the same time.
            val part = File(to.path + "." + java.util.UUID.randomUUID() + ".part")
            try { part.writeBytes(bytes) } catch (e: IOException) { part.delete(); throw e }
            if (!part.renameTo(to)) { part.delete(); throw IOException("This phone could not save the map") }
            to.setLastModified(minOf(savedAt, System.currentTimeMillis()))
        }
    }
}
