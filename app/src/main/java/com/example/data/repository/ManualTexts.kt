package com.example.data.repository

import android.content.Context
import com.example.data.local.DocumentText
import com.example.data.local.LibraryIndex
import com.example.data.local.PdfText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * The text of the manuals, receipts and warranties saved on this phone, so that they can be searched with no Hub. It only
 * holds what the files say and is made again from them when it is missing, so it is not backed up or moved to a new phone.
 */
class ManualTexts(context: Context, private val scope: CoroutineScope, private val files: File, private val dir: File = File(context.noBackupFilesDir, "manual_texts")) {
    /** [status]: ready, scan, locked or failed; none for a photo, which has no text to look for; working while it is read. */
    data class State(val status: String, val stamp: String)

    private val app = context.applicationContext
    private val list = File(dir, "files.json")
    private val index = LibraryIndex(dir)
    private val working = Mutex()

    private val _states = MutableStateFlow(readList())
    /** What is known of each file, by its name without extension: "manual_12" or "doc_7". */
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()
    private val _left = MutableStateFlow(0)
    /** How many files are still to be read. */
    val left: StateFlow<Int> = _left.asStateFlow()

    private fun readList(): Map<String, State> = runCatching {
        val o = JSONObject(list.readText())
        o.keys().asSequence().associateWith { k -> o.getJSONObject(k).let { State(it.getString("status"), it.getString("stamp")) } }
    }.getOrDefault(emptyMap())

    private fun set(name: String, state: State?) {
        _states.value = if (state == null) _states.value - name else _states.value + (name to state)
        dir.mkdirs()
        val o = JSONObject()
        _states.value.forEach { (k, s) -> o.put(k, JSONObject().put("status", s.status).put("stamp", s.stamp)) }
        val tmp = File(dir, "files.json.part")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(list)) { tmp.copyTo(list, overwrite = true); tmp.delete() }
    }

    /** Reads what is new in the background. */
    fun start() { scope.launch { runCatching { update() } } }

    /** Reads the files that are new or changed, and forgets those that are gone. */
    suspend fun update() = working.withLock {
        withContext(Dispatchers.IO) {
            val now = files.listFiles().orEmpty().filter { it.isFile && FILE.matches(it.name) }.associateBy { it.name.substringBefore('.') }
            for (gone in _states.value.keys - now.keys) { index.remove(idOf(gone)); set(gone, null) }
            val todo = now.filter { (name, f) -> _states.value[name].let { it == null || it.stamp != stamp(f) || it.status == "working" || it.status == "again" } }
            _left.value = todo.size
            try {
                for ((name, f) in todo) {
                    currentCoroutineContext().ensureActive()
                    read(name, f)
                    _left.value--
                }
            } finally { _left.value = 0 }
        }
    }

    private suspend fun read(name: String, f: File) {
        val caller = currentCoroutineContext()
        val id = idOf(name)
        val stamp = stamp(f)
        val before = _states.value[name]?.takeIf { it.stamp == stamp }
        // The app was closed, or stopped by this very file, while reading it: one more try, then it is left alone.
        if (before?.status == "again") { index.remove(id); set(name, State("failed", stamp)); return }
        set(name, State(if (before?.status == "working") "again" else "working", stamp))
        try {
            val ext = f.extension.lowercase()
            val isPdf = ext == "pdf" || f.inputStream().use { s -> ByteArray(5).let { b -> s.read(b) == 5 && String(b, Charsets.ISO_8859_1) == "%PDF-" } }
            val (status, pages) = when {
                isPdf -> PdfText.read(app, f) { caller.ensureActive() }.let { r ->
                    when (r.status) { PdfText.Status.READY -> "ready"; PdfText.Status.NO_TEXT -> "scan"; PdfText.Status.LOCKED -> "locked"; else -> "failed" } to r.pages
                }
                ext in PICTURES || f.length() > MAX_TEXT_FILE -> "none" to emptyList()
                else -> DocumentText.of(f.readBytes(), ext).let { t -> if (t.isNullOrBlank()) "none" to emptyList() else "ready" to t.take(MAX_TEXT).chunked(PART) }
            }
            index.putText(id, pages.map { "" to it })
            set(name, State(status, stamp))
        } catch (e: CancellationException) {
            set(name, null)
            throw e
        } catch (e: Exception) {
            set(name, State("failed", stamp))
        }
    }

    class Hit(val name: String, val page: Int, val body: String, val loose: Boolean)

    /** Pages of the saved files with these words, best first. [name] keeps to one file. */
    suspend fun search(query: String, name: String? = null, limit: Int = 40): List<Hit> = withContext(Dispatchers.IO) {
        index.searchTexts(query, name?.let(::idOf), limit).map { Hit(nameOf(it.item), it.page, it.body, it.loose) }
    }

    fun searchable(name: String) = _states.value[name]?.status == "ready"

    companion object {
        private val FILE = Regex("(manual|doc)_-?\\d+\\.(?!part$)[A-Za-z0-9]+")
        private val PICTURES = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "tif", "tiff")
        private const val MAX_TEXT_FILE = 25_000_000L
        private const val MAX_TEXT = 2_000_000
        private const val PART = 20_000

        private fun stamp(f: File) = "${f.length()}-${f.lastModified()}"
        /** A number of its own for each file: manuals are even, receipts odd. */
        internal fun idOf(name: String) = name.substringAfter('_').toLong() * 2 + if (name.startsWith("doc_")) 1 else 0
        /** Also for files of records the Hub has not numbered yet, whose ids are negative. */
        internal fun nameOf(id: Long) = (if (id.mod(2L) == 1L) "doc_" else "manual_") + Math.floorDiv(id, 2L)
    }
}
