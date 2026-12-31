package com.example.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.TreeMap

/** A file that can be had in pieces: from the internet, the Hub, this phone or another one. */
interface Pieces {
    val name: String
    val size: Long
    /** The largest piece it gives at a time, and how many at once. */
    val most: Int get() = 1 shl 21
    val lanes: Int get() = 2
    /** Exactly [length] bytes, or an IOException. */
    suspend fun read(from: Long, length: Int): ByteArray
    suspend fun print(): Print = Print.of(size, ::read)
}

/**
 * Tells whether two phones, or a phone and a site, have the same file, without reading all of it: its size, and its start, middle and end.
 * [head] is of the start alone, to check a file that is only half there.
 */
data class Print(val size: Long, val id: String, val head: String) {
    val key get() = "$size-$id"

    companion object {
        const val PART = 65_536
        private val KEY = Regex("(\\d{1,15})-[0-9a-f]{32}")
        /** Whether [key] looks like the [Print.key] of a file. It becomes the name of a folder. */
        fun isKey(key: String) = KEY.matches(key)
        fun sizeOf(key: String) = KEY.matchEntire(key)?.groupValues?.get(1)?.toLongOrNull()
        fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).copyOf(16).joinToString("") { "%02x".format(it) }

        suspend fun of(size: Long, read: suspend (from: Long, length: Int) -> ByteArray): Print {
            val n = minOf(size, PART.toLong()).toInt()
            val head = read(0, n)
            return Print(size, hash(head + read((size - n) / 2, n) + read(size - n, n)), hash(head))
        }
    }
}

/**
 * Gets one file from several [Pieces] at once. Whoever is done with a piece takes the next one, in a size that takes about [PIECE_S] seconds, so a fast source gives
 * more than a slow one, and one that leaves is made up for by the others. [write] gets the file in order: what is written is always its start, and a download goes on from there.
 */
class Swarm(private val size: Long, start: Long, /** Reads run here: one that hangs does not hold up the end. */ private val background: CoroutineScope, private val write: (ByteArray) -> Unit) {
    private class Piece(val from: Long, val length: Int) {
        var bytes: ByteArray? = null
        val reads = ArrayList<Pair<Pieces, Deferred<ByteArray>>>()
        var since = 0L
    }

    private val lock = Any()
    private val writing = kotlinx.coroutines.sync.Mutex()
    /** Those not written yet: being read, failed, or waiting for the one before. */
    private val pieces = TreeMap<Long, Piece>()
    private var next = start
    private var written = start
    private val active = LinkedHashSet<Pieces>()
    private val given = HashMap<Pieces, Long>()

    fun sources(): List<Pieces> = synchronized(lock) { active.toList() }
    /** How much came from each. */
    fun shares(): Map<Pieces, Long> = synchronized(lock) { given.toMap() }

    /**
     * Until all of it is written. [more] runs beside it and may add sources. [check] throws to stop. Fails with an IOException when no source is left
     * for [patienceMs]; what was written stays.
     */
    suspend fun run(first: List<Pieces>, patienceMs: Long = 6_000, check: () -> Unit = {}, more: suspend (add: (Pieces) -> Unit) -> Unit = {}): Unit = coroutineScope {
        val all = this
        val add = { p: Pieces ->
            if (p.size == size && synchronized(lock) { active.add(p) }) {
                val failures = java.util.concurrent.atomic.AtomicInteger()
                val lanes = java.util.concurrent.atomic.AtomicInteger(p.lanes)
                repeat(p.lanes) { all.launch { try { lane(p, failures) } finally { if (lanes.decrementAndGet() == 0) synchronized(lock) { active -= p } } } }
            }
        }
        val scout = launch { more(add) }
        first.forEach(add)
        try {
            var alone = 0L
            while (synchronized(lock) { written < size }) {
                check()
                delay(50)
                if (synchronized(lock) { active.isNotEmpty() }) alone = 0
                else if (alone == 0L) alone = System.nanoTime()
                else if (System.nanoTime() - alone > patienceMs * 1_000_000) throw IOException("The connection was lost")
            }
            // Nothing is written after this, whatever still comes.
            writing.lock(); writing.unlock()
        } finally {
            synchronized(lock) { pieces.values.flatMap { it.reads } }.forEach { it.second.cancel() }
            scout.cancel()
            all.coroutineContext[kotlinx.coroutines.Job]!!.children.forEach { it.cancel() }
        }
    }

    private suspend fun lane(source: Pieces, failures: java.util.concurrent.atomic.AtomicInteger) {
        // Bytes in a second.
        var rate = 0.0
        while (synchronized(lock) { written < size }) {
            currentCoroutineContext().ensureActive()
            val got = take(source, rate)
            if (got == null) { delay(60); continue }
            val (piece, read) = got
            val began = System.nanoTime()
            val bytes = try { read.await().also { if (it.size != piece.length) throw IOException("Not what was asked for") } } catch (e: CancellationException) {
                // Someone else was faster.
                currentCoroutineContext().ensureActive()
                null
            } catch (e: Exception) {
                synchronized(lock) { piece.reads.removeAll { it.second === read } }
                val n = failures.incrementAndGet()
                if (n >= TRIES) return
                delay(200L shl n)
                continue
            }
            if (bytes == null) continue
            failures.set(0)
            val s = (System.nanoTime() - began) / 1e9
            rate = (bytes.size / maxOf(s, 0.001)).let { if (rate == 0.0) it else (rate + it) / 2 }
            val new = synchronized(lock) {
                if (piece.bytes != null || pieces[piece.from] !== piece) false else {
                    piece.bytes = bytes
                    given[source] = (given[source] ?: 0) + bytes.size
                    piece.reads.forEach { if (it.second !== read) it.second.cancel() }
                    true
                }
            }
            if (new) put()
        }
    }

    /** Writes what is complete from the start on. */
    private suspend fun put() = withContext(Dispatchers.IO) {
        writing.lock()
        try {
            while (true) {
                val p = synchronized(lock) { pieces.firstEntry()?.value?.takeIf { it.from == written && it.bytes != null } } ?: break
                write(p.bytes!!)
                synchronized(lock) { pieces.remove(p.from); written += p.length }
            }
        } finally { writing.unlock() }
    }

    private fun take(source: Pieces, rate: Double): Pair<Piece, Deferred<ByteArray>>? = synchronized(lock) {
        val fits = (rate * PIECE_S).toLong().coerceIn(FIRST.toLong(), source.most.toLong()).toInt()
        // One that nobody works on: its source left.
        val left = pieces.values.firstOrNull { it.bytes == null && it.reads.isEmpty() }
        val p = when {
            left != null -> cut(left, fits)
            next < size && next - written < AHEAD -> Piece(next, minOf(fits.toLong(), size - next).toInt()).also { pieces[next] = it; next += it.length }
            // Nothing left to begin: help with one that takes longer than it would here. The first one is what the others wait for.
            else -> pieces.values.firstOrNull { q -> q.bytes == null && q.reads.size == 1 && q.reads[0].first !== source && System.nanoTime() - q.since > 1e9 * (0.3 + 1.5 * q.length / (if (rate > 0) rate else 200_000.0)) }?.let { cut(it, fits) } ?: return null
        }
        p.since = System.nanoTime()
        val read = background.async { source.read(p.from, p.length) }
        p.reads += source to read
        p to read
    }

    /** The start of [p], when it is much for a slow source. The rest is for anyone. */
    private fun cut(p: Piece, most: Int): Piece {
        if (p.length <= maxOf(most, FIRST)) return p
        p.reads.forEach { it.second.cancel() }
        val a = Piece(p.from, most); val b = Piece(p.from + most, p.length - most)
        pieces[a.from] = a; pieces[b.from] = b
        return a
    }

    companion object {
        private const val PIECE_S = 2.0
        private const val FIRST = 65_536
        /** What may wait in memory for a slower piece before it. */
        private const val AHEAD = 12L * 1024 * 1024
        private const val TRIES = 3
    }
}
