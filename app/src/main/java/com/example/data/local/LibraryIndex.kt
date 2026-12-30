package com.example.data.local

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln

/**
 * Full-text search of the phone's library. The text of books and documents is in one database; each archive has its own
 * index next to it, which holds the words but not the pages (those are read from the archive again to show a part of them).
 * Android's SQLite has FTS4 on every version Ready runs on, but not always FTS5, so results are ranked here.
 */
class LibraryIndex(private val dir: File) {
    class Hit(val doc: Long, val item: Long, val page: Int, val body: String, val loose: Boolean)

    private val texts: SQLiteDatabase by lazy {
        SQLiteDatabase.openOrCreateDatabase(File(dir.apply { mkdirs() }, "texts.db"), null).also {
            it.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS texts USING fts4(title, body, item, page, notindexed=item, notindexed=page, tokenize=unicode61)")
        }
    }
    private val archives = HashMap<Long, SQLiteDatabase>()

    fun indexFile(id: Long) = File(dir, "$id.idx")

    /** Replaces the text of a book or document: a title and a text for each page. */
    @Synchronized
    fun putText(item: Long, pages: List<Pair<String, String>>) {
        texts.beginTransaction()
        try {
            texts.execSQL("DELETE FROM texts WHERE item = ?", arrayOf(item.toString()))
            pages.forEachIndexed { i, (title, body) ->
                if (body.isNotBlank()) texts.execSQL("INSERT INTO texts(title, body, item, page) VALUES (?, ?, ?, ?)", arrayOf(title, body, item.toString(), (i + 1).toString()))
            }
            texts.setTransactionSuccessful()
        } finally { texts.endTransaction() }
    }

    @Synchronized
    fun remove(item: Long) {
        texts.execSQL("DELETE FROM texts WHERE item = ?", arrayOf(item.toString()))
        dropArchive(item)
    }

    @Synchronized
    fun dropArchive(item: Long) {
        archives.remove(item)?.close()
        SQLiteDatabase.deleteDatabase(indexFile(item))
    }

    fun has(item: Long): Boolean = texts.rawQuery("SELECT 1 FROM texts WHERE item = ? LIMIT 1", arrayOf(item.toString())).use { it.moveToFirst() }

    fun page(item: Long, page: Int): String? =
        runCatching { texts.rawQuery("SELECT body FROM texts WHERE item = ? AND page = ?", arrayOf(item.toString(), page.toString())).use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()

    private fun match(words: List<String>, any: Boolean) = words.joinToString(if (any) " OR " else " ") { w -> LibraryPages.stem(w).let { if (w.length > 4 && !w[0].isDigit()) "$it*" else w } }

    /** The best rows for all the words, then for any of them when that finds nothing. */
    private fun ranked(db: SQLiteDatabase, table: String, where: String, words: List<String>, limit: Int): List<Pair<Long, Boolean>> {
        fun run(any: Boolean): List<Pair<Long, Boolean>> {
            val scored = ArrayList<Pair<Double, Long>>()
            db.rawQuery("SELECT docid, matchinfo($table, 'pcnx') FROM $table WHERE $table MATCH ? $where LIMIT $MAX_SCORED", arrayOf(match(words, any)))
                .use { c -> while (c.moveToNext()) scored.add(score(c.getBlob(1)) to c.getLong(0)) }
            return scored.sortedWith(compareBy({ -it.first }, { it.second })).take(limit).map { it.second to any }
        }
        if (words.isEmpty()) return emptyList()
        return run(false).ifEmpty { if (words.size > 1) run(true) else emptyList() }
    }

    fun searchTexts(query: String, item: Long?, limit: Int): List<Hit> =
        ranked(texts, "texts", if (item != null) "AND item = '$item'" else "", LibraryPages.words(query), limit).mapNotNull { (id, loose) ->
            // Android can't read a row above 2 MB: one that is there from before [MAX_ROW] must not end the whole search.
            runCatching {
                texts.rawQuery("SELECT body, item, page FROM texts WHERE docid = ?", arrayOf(id.toString())).use { c ->
                    if (c.moveToFirst()) Hit(id, c.getString(1).toLong(), c.getString(2).toInt(), c.getString(0), loose) else null
                }
            }.getOrNull()
        }

    /** Entry numbers of the pages of an archive with these words, best first, and whether only some of the words are there. */
    fun searchArchive(item: Long, query: String, limit: Int): List<Pair<Int, Boolean>> {
        val f = indexFile(item)
        if (!f.exists()) return emptyList()
        val db = synchronized(this) { archives.getOrPut(item) { SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READWRITE) } }
        // Only the row numbers: a table without its content can't be asked for a row.
        return ranked(db, "t", "", LibraryPages.words(query), limit).map { (id, loose) -> (id - 1).toInt() to loose }
    }

    /**
     * Reads every page of an archive into its index. It can stop at any moment ([alive] throws) and be called again: it goes
     * on from the last pages it saved.
     */
    fun buildArchive(item: Long, zim: ZimFile, alive: () -> Unit, onProgress: (Float) -> Unit) {
        // Pages in the order they are packed in, so that each block is unpacked once.
        val first = zim.lowerBound(zim.ns, "")
        val order = ArrayList<Long>()
        for (i in first until zim.count) {
            if (i % 1000 == 0) alive()
            val e = zim.entry(i)
            if (e.ns != zim.ns) break
            if (e.redirect == null && e.mime.startsWith("text/html")) order.add((zim.textEntry(e).cluster.toLong() shl 32) or i.toLong())
        }
        order.sort()
        val db = SQLiteDatabase.openOrCreateDatabase(indexFile(item).apply { parentFile?.mkdirs() }, null)
        try {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS t USING fts4(content=\"\", title, body, tokenize=unicode61)")
            db.execSQL("CREATE TABLE IF NOT EXISTS done(n INTEGER)")
            var at = db.rawQuery("SELECT max(n) FROM done", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val insert = db.compileStatement("INSERT INTO t(docid, title, body) VALUES (?, ?, ?)")
            while (at < order.size) {
                alive()
                db.beginTransaction()
                try {
                    val end = minOf(order.size, at + 400)
                    while (at < end) {
                        val i = (order[at++] and 0xffffffffL).toInt()
                        val e = zim.entry(i)
                        // One damaged page does not stop the others from being found.
                        val body = try { LibraryPages.text(zim.html(e, 20 * 1024 * 1024)) } catch (x: LibraryException) { "" }
                        insert.bindLong(1, i + 1L); insert.bindString(2, e.title); insert.bindString(3, body)
                        insert.executeInsert()
                    }
                    db.execSQL("DELETE FROM done")
                    db.execSQL("INSERT INTO done(n) VALUES ($at)")
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                onProgress(at.toFloat() / order.size)
            }
            insert.close()
            alive()
            db.execSQL("INSERT INTO t(t) VALUES ('optimize')")
        } finally { db.close() }
    }

    companion object {
        private const val MAX_SCORED = 5000
        /** Characters of one page: Android can't read a row above 2 MB. */
        const val MAX_ROW = 500_000

        /** How well a row matches: rare words count more than common ones, and words in the title more than in the text. */
        internal fun score(info: ByteArray): Double {
            val b = ByteBuffer.wrap(info).order(ByteOrder.nativeOrder()).asIntBuffer()
            val phrases = b.get(0)
            val cols = b.get(1)
            val rows = b.get(2).coerceAtLeast(1).toDouble()
            var sum = 0.0
            for (p in 0 until phrases) for (c in 0 until minOf(cols, 2)) {
                val x = 3 + 3 * (c + p * cols)
                val here = b.get(x)
                if (here > 0) sum += (if (c == 0) 4.0 else 1.0) * (here / (here + 1.5)) * ln(1 + rows / b.get(x + 2).coerceAtLeast(1))
            }
            return sum
        }
    }
}
