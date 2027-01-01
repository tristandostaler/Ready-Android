package com.example.data.repository

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException

/** The tiles of one online map that a phone has saved, sorted, and the size of them all. */
class TileList(val tiles: List<Tile>, val bytes: Long) {
    /** What phones nearby have saved of an online map that this phone has not, for the list of maps. [onlyThere]: those that the Hub does not have either. */
    data class Status(val missing: Int, val missingBytes: Long, val onlyThere: Int = missing, val onlyThereBytes: Long = missingBytes)

    companion object {
        private const val RUN = 11
        private const val MOST_RUN = 65_535
        val ORDER: Comparator<Tile> = compareBy({ it.first }, { it.second }, { it.third })

        /** What is saved in [dir], the folder of a map. Empty files say that the map has no picture there: they count only for one that has such [gaps]. */
        fun of(dir: File, gaps: Boolean): TileList {
            val out = ArrayList<Tile>()
            var bytes = 0L
            for (zoom in dir.listFiles().orEmpty()) {
                val z = zoom.name.toIntOrNull() ?: continue
                for (column in zoom.listFiles().orEmpty()) {
                    val x = column.name.toIntOrNull() ?: continue
                    for (f in column.listFiles().orEmpty()) {
                        if (!f.name.endsWith(".tile")) continue
                        val y = f.name.removeSuffix(".tile").toIntOrNull() ?: continue
                        val size = f.length()
                        if (HubTiles.isTile(z, x, y) && (size > 0 || gaps)) { out += Tile(z, x, y); bytes += size }
                    }
                }
            }
            return TileList(out.sortedWith(ORDER), bytes)
        }

        /**
         * Sorted tiles in few bytes: each run down a column as its zoom (1 byte), column and first row (4 each) and length (2). Starts at tile [from] and stops
         * before it is larger than [most]. Returns it with the number of the tile to go on from.
         */
        fun pack(tiles: List<Tile>, from: Int, most: Int): Pair<ByteArray, Int> {
            val out = ByteArrayOutputStream()
            val to = DataOutputStream(out)
            var i = from
            while (i < tiles.size && out.size() + RUN <= most) {
                val (z, x, y) = tiles[i]
                var n = 1
                while (n < MOST_RUN && i + n < tiles.size && tiles[i + n] == Tile(z, x, y + n)) n++
                to.writeByte(z); to.writeInt(x); to.writeInt(y); to.writeShort(n)
                i += n
            }
            return out.toByteArray() to i
        }

        /** Reads [pack], at most [most] tiles of it: a few bytes can stand for very many. */
        fun unpack(b: ByteArray, most: Int): List<Tile> {
            val s = DataInputStream(ByteArrayInputStream(b))
            val out = ArrayList<Tile>()
            while (true) {
                val z = try { s.readUnsignedByte() } catch (_: EOFException) { break }
                val x = s.readInt(); val y = s.readInt(); val n = s.readUnsignedShort()
                if (n == 0 || !HubTiles.isTile(z, x, y) || !HubTiles.isTile(z, x, y + n - 1)) throw IOException("The list is damaged")
                if (out.size + n > most) break
                for (i in 0 until n) out += Tile(z, x, y + i)
            }
            return out
        }
    }
}
