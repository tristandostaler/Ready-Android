package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.local.EpubBook
import com.example.data.local.FileBytes
import com.example.data.local.KiwixArchive
import com.example.data.local.LibraryCatalog
import com.example.data.local.LibraryException
import com.example.data.local.LibraryIndex
import com.example.data.local.LibraryMap
import com.example.data.local.LibraryPages
import com.example.data.local.LibrarySuggestion
import com.example.data.local.PdfText
import com.example.data.local.RemoteFile
import com.example.data.local.TileFile
import com.example.data.local.ZimFile
import com.example.data.local.ZimMap
import com.example.data.model.LibraryHit
import com.example.data.model.LibraryItem
import com.example.data.model.LibraryItem.Companion.DOWNLOADING
import com.example.data.model.LibraryItem.Companion.ERROR
import com.example.data.model.LibraryItem.Companion.PAUSED
import com.example.data.model.LibraryItem.Companion.QUEUED
import com.example.data.model.LibraryItem.Companion.READY
import com.example.data.model.LibraryTransfer
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The Library on this phone: books, guides and Kiwix archives to read with no internet and no Hub, and the way to the
 * ones on the Hub. Files are in the app's folder that Android does not back up (they are large); a Kiwix archive can also
 * stay where the user has it, an SD card for example, and be read there.
 *
 * Downloads, sending to the Hub and indexing are queues ([work]). They run while the app is open and in [com.example.notifications.LibraryWorker],
 * and always go on from where they stopped.
 */
class PhoneLibrary(
    context: Context,
    private val scope: CoroutineScope,
    private val api: ReadyApiClient,
    private val hub: HubVault.Hub,
    val dir: File = File(context.noBackupFilesDir, "library"),
    private val catalog: String = LibraryCatalog.ORIGIN,
    private val retryMs: List<Long> = listOf(2_000, 5_000, 15_000),
    /** Asks Android to run the queue even when the app is left; the parameter says whether it needs a connection. */
    private val schedule: (Boolean) -> Unit = {}
) {
    private val app = context.applicationContext
    private val list = File(dir, "index.json")
    private val hubList = File(dir, "hub.json")
    val opened = File(app.cacheDir, "library_open")
    val index = LibraryIndex(dir)

    private val _items = MutableStateFlow(readList(list, false).filter { it.status != "copying" }.map { if (it.kind == "pdf" && it.isReady && it.fulltext.isEmpty()) it.copy(fulltext = "queued") else it }) // PDFs of versions that could not read their text
    /** What is on this phone, downloads included. */
    val items: StateFlow<List<LibraryItem>> = _items.asStateFlow()
    private val _hubItems = MutableStateFlow(readList(hubList, true))
    /** What is on the Hub, as of the last time it answered. */
    val hubItems: StateFlow<List<LibraryItem>> = _hubItems.asStateFlow()
    private val _hubFree = MutableStateFlow<Long?>(null)
    /** Free space on the Hub, when it has said so. */
    val hubFree: StateFlow<Long?> = _hubFree.asStateFlow()
    private val _transfer = MutableStateFlow<LibraryTransfer?>(null)
    val transfer: StateFlow<LibraryTransfer?> = _transfer.asStateFlow()

    private val saveCookie: suspend (String) -> Unit = { hub.saveCookie(it) }
    private val client by lazy { OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val working = Mutex()
    private val sending = Mutex()
    private val transferring = Mutex()
    @Volatile private var call: Pair<Long, Call>? = null
    private val open = HashMap<Long, Any>()
    /** Phones nearby, as another source of downloads. */
    @Volatile var near: NearSources? = null
    /** Whether the internet costs here. What was chosen from a nearby phone then does not come from the internet too. */
    @Volatile var isMetered: () -> Boolean = { false }

    init { if (_items.value.any(::unchecked)) scope.launch(Dispatchers.IO) { findMaps() } }

    private fun unchecked(i: LibraryItem) = i.kind == "zim" && i.isReady && !i.mapChecked

    /** Finds the maps among what was in the library before Ready could show them. */
    internal fun findMaps() = _items.value.filter(::unchecked).forEach { i ->
        // One that can't be opened now, on an SD card that is out for example, is looked at next time.
        val map = runCatching { ZimMap.read(zim(i)) }.getOrElse { return@forEach }
        set(i.id) { it.copy(map = map, mapChecked = true, fulltext = if (map != null) "" else it.fulltext, progress = null) }
        if (map != null) index.dropArchive(i.id)
    }

    /** One tile of a map in the library, or null when it has none there. */
    fun tile(id: Long, z: Int, x: Int, y: Int): ByteArray? { val i = item(id) ?: return null; val m = i.map ?: return null; return if (i.kind in TileFile.KINDS) tiles(i).tile(z, x, y) else ZimMap.tile(zim(i), m, z, x, y) }

    // ---------------- The list ----------------

    private fun readList(f: File, onHub: Boolean): List<LibraryItem> = runCatching {
        val a = JSONArray(f.takeIf { it.exists() }?.readText() ?: "[]")
        (0 until a.length()).map { LibraryItem.fromJson(a.getJSONObject(it), onHub) }
    }.getOrDefault(emptyList())

    private fun write(f: File, a: JSONArray) {
        dir.mkdirs()
        val tmp = File(dir, f.name + ".part")
        tmp.writeText(a.toString())
        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
    }

    fun item(id: Long): LibraryItem? = _items.value.firstOrNull { it.id == id }
    fun byKey(key: String): LibraryItem? = (_items.value + _hubItems.value).firstOrNull { it.key == key }

    /** Changes the list. [save]: false for progress figures, which the size of the part file tells after a restart. */
    @Synchronized
    private fun edit(save: Boolean = true, change: (List<LibraryItem>) -> List<LibraryItem>) {
        _items.value = change(_items.value)
        // On a full phone the list can't be saved: it is right in memory, and the next change saves it.
        if (save) unsaved = try { write(list, JSONArray().apply { _items.value.forEach { put(it.toJson()) } }); false } catch (e: IOException) { true }
    }
    @Volatile private var unsaved = false

    private fun set(id: Long, save: Boolean = true, change: (LibraryItem) -> LibraryItem) = edit(save) { all -> all.map { if (it.id == id) change(it) else it } }

    @Synchronized
    private fun add(item: LibraryItem): LibraryItem {
        val id = maxOf(System.currentTimeMillis(), (_items.value.maxOfOrNull { it.id } ?: 0) + 1)
        return item.copy(id = id, addedAt = System.currentTimeMillis()).also { new -> edit { it + new } }
    }

    fun update(id: Long, title: String, category: String) = set(id) { it.copy(title = title.trim().ifEmpty { it.title }, category = category.trim()) }
    fun toggleFavorite(id: Long) = set(id) { it.copy(favorite = !it.favorite) }
    fun rememberPlace(key: String, place: String) { if (key.startsWith("phone:")) key.substringAfter(':').toLongOrNull()?.let { id -> if (item(id)?.place != place) set(id) { it.copy(place = place) } } }

    private fun partOf(id: Long) = File(dir, "$id.part")
    fun fileOf(item: LibraryItem) = File(dir, item.file)

    /** Takes an item off this phone. A file read where it is stays there. */
    fun delete(id: Long) {
        val it = item(id) ?: return
        edit { all -> all.filter { x -> x.id != id } }
        if (call?.first == id) call?.second?.cancel()
        dropUpload(it.uploadId)
        scope.launch(Dispatchers.IO) {
            close(id)
            index.remove(id)
            partOf(id).delete()
            if (it.file.isNotEmpty()) fileOf(it).delete()
            // There is room again.
            if (unsaved) edit { all -> all }
            if (it.uri.isNotEmpty() && _items.value.none { x -> x.uri == it.uri }) runCatching { app.contentResolver.releasePersistableUriPermission(Uri.parse(it.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    // ---------------- Opening files ----------------

    private fun bytes(item: LibraryItem): FileBytes {
        if (item.uri.isEmpty()) return fileOf(item).takeIf { it.isFile }?.let(FileBytes::of) ?: throw LibraryException("The file is no longer on this phone. Delete the item and add it again.")
        return bytes(Uri.parse(item.uri)) ?: throw LibraryException("The file is no longer where it was, or its SD card is out.")
    }

    /** A file read where it is, or null when that place can't be read at any position (a cloud service, for example). */
    private fun bytes(uri: Uri): FileBytes? = try {
        app.contentResolver.openFileDescriptor(uri, "r")?.let { fd ->
            val input = FileInputStream(fd.fileDescriptor)
            runCatching { FileBytes(input.channel) { input.close(); fd.close() }.also { if (it.size <= 0 || it.read(it.size - 1, 1).isEmpty()) throw IOException("not a file") } }
                .getOrElse { input.close(); fd.close(); null }
        }
    } catch (e: Exception) { null }

    /** The open archive or book of an item, shared by the reader, the search and the assistant. */
    fun zim(item: LibraryItem): ZimFile = synchronized(open) { open.getOrPut(item.id) { ZimFile(bytes(item)) } as ZimFile }
    fun epub(item: LibraryItem): EpubBook = synchronized(open) { open.getOrPut(item.id) { EpubBook(bytes(item)) } as EpubBook }
    private fun tiles(item: LibraryItem): TileFile = synchronized(open) { open.getOrPut(item.id) { TileFile.open(item.kind, fileOf(item)) } as TileFile }
    private fun close(id: Long) = synchronized(open) { (open.remove(id) as? java.io.Closeable)?.close() }

    private class About(val title: String, val author: String, val language: String, val description: String, val pages: Int?, val docs: Int?, val map: LibraryMap? = null)

    private fun inspect(kind: String, file: File): About =
        if (kind in TileFile.KINDS) TileFile.open(kind, file).use { t -> About(t.title, "", "", "", null, null, t.map) } else inspect(kind) { FileBytes.of(file) }

    private fun inspect(kind: String, bytes: () -> FileBytes): About = when (kind) {
        "zim" -> ZimFile(bytes()).use { z ->
            z.checkReadable()
            val docs = z.documents?.size
            About(
                z.meta("Title").orEmpty(), listOf(z.meta("Creator"), z.meta("Publisher")).firstOrNull { s -> s.orEmpty().any { it.isLetter() } }.orEmpty(),
                z.meta("Language").orEmpty(), z.meta("LongDescription") ?: z.meta("Description").orEmpty(), docs ?: z.titles.n, docs, ZimMap.read(z)
            )
        }
        "epub" -> EpubBook(bytes()).use { b -> About(b.title, b.author, b.language, b.description, b.spine.size, null) }
        else -> About("", "", "", "", null, null)
    }

    // ---------------- Adding files from the phone ----------------

    /** Name and size of a file the user picked. */
    fun describe(uri: Uri): Pair<String, Long?> = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) (c.getString(0) ?: "file") to (if (c.isNull(1)) null else c.getLong(1)) else null
        }
    }.getOrNull() ?: ((uri.lastPathSegment?.substringAfterLast('/') ?: "file") to null)

    /**
     * Adds a file the user picked. [inPlace] reads a Kiwix archive where it is, without using more space; when that is not
     * possible it is copied like the others.
     */
    suspend fun import(uri: Uri, inPlace: Boolean): LibraryItem = transferring.withLock {
        withContext(Dispatchers.IO) {
            val (name, size) = describe(uri)
            if (inPlace && kindOf(app.contentResolver.openInputStream(uri)?.use(::head) ?: ByteArray(0), name) == "zim" && bytes(uri)?.also { it.close() } != null) {
                checkClaim("zim", name, null)
                val about = inspect("zim") { bytes(uri)!! }
                runCatching { app.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    .onSuccess {
                        val item = add(filled(LibraryItem(id = 0, title = "", name = name, uri = uri.toString(), size = size ?: bytes(uri)?.use { b -> b.size }), "zim", about))
                        start()
                        return@withContext item
                    }
            }
            checkRoom(size ?: 0)
            val part = File(dir.apply { mkdirs() }, "import.part")
            try {
                _transfer.value = LibraryTransfer(name, toHub = false, fraction = size?.let { 0f })
                val input = app.contentResolver.openInputStream(uri) ?: throw LibraryException("Could not read that file")
                var got = 0L
                input.use { from -> part.outputStream().use { to -> copy(from, to) { n -> got += n; if (size != null && size > 0) _transfer.value = LibraryTransfer(name, false, (got.toFloat() / size).coerceAtMost(1f)) } } }
                if (size != null && size > 0 && got < size) throw LibraryException("The copy was cut off. Try again.")
                val item = settle(LibraryItem(id = 0, title = "", name = name), part, null)
                start()
                item
            } finally {
                part.delete()
                _transfer.value = null
            }
        }
    }

    /** What a phone nearby can be given: what is complete here, wherever its file is. */
    fun shareable(): List<LibraryItem> = _items.value.filter { it.isReady && (it.file.isNotEmpty() && fileOf(it).isFile || it.uri.isNotEmpty()) }

    /** The content of a [shareable] item from a position on. */
    fun read(item: LibraryItem, from: Long): java.io.InputStream {
        if (item.uri.isEmpty()) return FileInputStream(fileOf(item)).also { it.channel.position(from) }
        val fd = app.contentResolver.openFileDescriptor(Uri.parse(item.uri), "r") ?: throw IOException("The file is no longer where it was")
        return object : FileInputStream(fd.fileDescriptor) { override fun close() { super.close(); fd.close() } }.also { it.channel.position(from) }
    }

    /** Adds a file from another phone, with what that phone says of it, and takes it from where it is. Null when it is here already. */
    suspend fun take(file: File, about: LibraryItem): LibraryItem? = transferring.withLock {
        withContext(Dispatchers.IO) {
            if (_items.value.any { it.isReady && it.name == about.name && it.size == file.length() }) return@withContext null
            dir.mkdirs()
            settle(
                LibraryItem(
                    id = 0, title = about.title.take(300), name = cleanName(about.name), author = about.author.take(300), category = about.category.take(60), language = about.language.take(20),
                    description = about.description.take(4000), sourceUrl = about.sourceUrl.takeIf { it.startsWith("https://") }.orEmpty()
                ), file, null
            ).also { start() }
        }
    }

    private suspend fun copy(from: java.io.InputStream, to: java.io.OutputStream, onBytes: (Int) -> Unit) {
        val b = ByteArray(1 shl 16)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = from.read(b)
            if (n < 0) return
            to.write(b, 0, n)
            onBytes(n)
        }
    }

    private fun head(input: java.io.InputStream): ByteArray { val b = ByteArray(4096); var n = 0; while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }; return b.copyOf(n) }

    private fun checkRoom(bytes: Long) {
        val free = dir.apply { mkdirs() }.usableSpace
        if (free > 0 && bytes + SPARE > free) throw LibraryException("Not enough free space on this phone: this needs ${bytes / 1_000_000} MB and ${free / 1_000_000} MB are free.")
    }

    private fun checkClaim(kind: String, name: String, expected: String?) {
        if (Regex("\\.zim[a-z]{2}$", RegexOption.IGNORE_CASE).containsMatchIn(name)) throw LibraryException("This is one part of a split ZIM file. Join the parts into one .zim file first, or download it in one piece.")
        if (kind == "html" && expected != null && expected != "html") throw LibraryException("The site answered with a web page instead of the file. The link may have moved: open it in a browser to find the new one.")
        val claims = expected?.takeIf { it in setOf("zim", "epub", "pdf", "mbtiles", "pmtiles") } ?: Regex("\\.(zim|epub|mbtiles|pmtiles)$", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.lowercase()
        if (claims != null && kind != claims) throw LibraryException("That is not a valid ${claims.uppercase()} file: it may be damaged")
        if (kind == "other") throw LibraryException("Ready can't show that kind of file. Use a PDF, EPUB, Kiwix (.zim), web page, text, picture, audio, video or map (.mbtiles, .pmtiles).")
    }

    /** Puts a complete file in the library: a new item, or the one it was downloaded for. */
    private fun settle(item: LibraryItem, part: File, expected: String?): LibraryItem {
        val kind = kindOf(part.inputStream().use(::head), item.name)
        checkClaim(kind, item.name, expected)
        val about = inspect(kind, part)
        val old = item.id != 0L
        val size = part.length()
        val new = if (old) item else add(LibraryItem(id = 0, title = titleOf(item.name), status = "copying"))
        val file = "${new.id}.${extension(kind, item.name)}"
        close(new.id)
        if (!part.renameTo(File(dir, file))) { if (!old) edit { all -> all.filter { it.id != new.id } }; throw IOException("Could not save the file") }
        val done = filled(item.copy(id = new.id, addedAt = new.addedAt, file = file, size = size, received = size, etag = "", error = ""), kind, about)
        edit { all -> all.map { if (it.id == new.id) done else it } }
        runCatching { indexText(done) }
        return done
    }

    private fun filled(item: LibraryItem, kind: String, about: About) = item.copy(
        kind = kind, status = READY, title = item.title.ifEmpty { about.title.ifEmpty { titleOf(item.name) } }.take(300), author = item.author.ifEmpty { about.author },
        language = item.language.ifEmpty { about.language }, description = item.description.ifEmpty { about.description.take(4000) }, pages = about.pages, docs = about.docs, map = about.map, mapChecked = true,
        fulltext = if (about.map != null) "" else if (kind == "pdf") "queued" else if (kind != "zim" || about.docs != null) "" else if ((about.pages ?: 0) <= AUTO_INDEX_PAGES && (item.size ?: 0) <= AUTO_INDEX_BYTES) "queued" else "off"
    )

    /** Text of books and text files, for the search. PDFs take longer and go through the queue: [indexPdf]. */
    private fun indexText(item: LibraryItem) {
        when (item.kind) {
            "epub" -> epub(item).let { b ->
                index.putText(item.id, b.spine.map { p -> (b.toc.firstOrNull { it.path == p }?.title ?: "") to LibraryPages.text(String(b.file(p)?.second ?: ByteArray(0), Charsets.UTF_8)).take(LibraryIndex.MAX_ROW) })
            }
            "text", "html" -> fileOf(item).takeIf { it.length() < 20_000_000 }?.readText()?.let { s ->
                index.putText(item.id, (if (item.kind == "html") LibraryPages.text(s) else s).chunked(PAGE_CHARS).map { "" to it })
            }
        }
    }

    // ---------------- Downloads ----------------

    /** Adds a download from the internet. */
    fun download(url: String, title: String = "", category: String = "", description: String = "", language: String = "", size: Long? = null): LibraryItem {
        val u = url.trim().toHttpUrlOrNull() ?: throw LibraryException("Give the full web address of the file, starting with https://")
        same(_items.value.firstOrNull { it.sourceUrl == u.toString() })?.let { return it }
        checkRoom(size ?: 0)
        val name = cleanName(u.pathSegments.lastOrNull { it.isNotEmpty() } ?: u.host)
        return add(LibraryItem(id = 0, title = title.ifBlank { name }, name = name, category = category, description = description, language = language, size = size, sourceUrl = u.toString(), status = QUEUED)).also { start() }
    }

    /** Copies an item of the Hub to this phone. */
    fun saveFromHub(h: LibraryItem, /** The same file on a phone nearby, which then gives it too, also when the Hub is out of reach. */ near: NearItem? = null): LibraryItem {
        same(copyOf(h))?.let { return it }
        checkRoom(h.size ?: 0)
        return add(h.copy(id = 0, onHub = false, hubId = h.id, status = QUEUED, received = 0, sourceUrl = "", fulltext = "", progress = null, error = "", kind = "", favorite = false, hubMap = h.hubMap.takeIf { h.kind == "pdf" }, near = near?.print.orEmpty())).also { start() }
    }

    /** Gets an item from phones nearby, and from the site it is from beside them. */
    fun saveFromNear(n: NearItem): LibraryItem {
        _items.value.firstOrNull { it.near == n.print }?.let { same(it) }?.let { return it }
        checkRoom(n.size)
        val a = n.about
        return add(LibraryItem(id = 0, title = a.title, name = a.name, author = a.author, category = a.category, language = a.language, description = a.description, size = n.size, sourceUrl = a.sourceUrl, status = QUEUED, near = n.print)).also { start() }
    }

    /** The copy of a Hub item on this phone. */
    fun copyOf(h: LibraryItem): LibraryItem? = _items.value.firstOrNull { it.hubId == h.id && it.size == h.size }

    private fun same(old: LibraryItem?): LibraryItem? = when {
        old == null -> null
        old.status == ERROR || old.status == PAUSED -> old.also { resume(it.id) }
        else -> throw LibraryException("“${old.title}” is already in the library")
    }

    fun pause(id: Long) {
        set(id) { if (it.downloading) it.copy(status = PAUSED) else it }
        call?.let { (of, c) -> if (of == id) c.cancel() }
    }

    fun resume(id: Long) {
        set(id) { if (it.status == PAUSED || it.status == ERROR) it.copy(status = QUEUED, error = "") else it }
        start()
    }

    /** Makes the text of an archive searchable, or removes that. */
    fun setFullText(id: Long, on: Boolean) {
        set(id) { it.copy(fulltext = if (on) "queued" else "off", progress = null) }
        if (on) start() else scope.launch(Dispatchers.IO) { working.withLock { if (item(id)?.fulltext == "off") index.dropArchive(id) } }
    }

    /** Runs the queue, when there is something in it. */
    fun start() {
        val now = _items.value
        val download = now.any { it.downloading || it.sending }
        if (!download && now.none { it.fulltext in UNREAD }) return
        runCatching { schedule(download) }
        scope.launch { runCatching { work() } }
    }

    /** Works through what there is to do. False when something has to wait for a connection. */
    suspend fun work(): Boolean = coroutineScope {
        // Side by side: something small to send must not wait for a large download.
        val sent = async { sendAll() }
        val got = getAll()
        sent.await() && got
    }

    /** The downloads, then the PDFs and archives to index. */
    private suspend fun getAll(): Boolean = working.withLock {
        withContext(Dispatchers.IO) {
            var waiting = false
            val tried = HashSet<Long>()
            while (true) {
                currentCoroutineContext().ensureActive()
                val next = _items.value.firstOrNull { it.downloading && it.id !in tried } ?: break
                tried.add(next.id)
                if (!fetch(next.id)) waiting = true
            }
            while (true) {
                val waitingText = _items.value.filter { it.fulltext in UNREAD && it.isReady }
                val next = waitingText.firstOrNull { it.kind == "pdf" } ?: waitingText.firstOrNull() ?: break
                if (next.kind == "pdf") indexPdf(next) else indexArchive(next)
            }
            !waiting
        }
    }

    /** Reads the text of a PDF for the search. What the phone can't read, the Hub may have read for its own copy. */
    private suspend fun indexPdf(item: LibraryItem) {
        val caller = currentCoroutineContext()
        class Stopped : RuntimeException()
        // Still "working" from an earlier run: the app was closed or stopped by this file. It gets one more try.
        if (item.fulltext == "again") { set(item.id) { it.copy(fulltext = "failed") }; return }
        set(item.id) { it.copy(fulltext = if (item.fulltext == "working") "again" else "working") }
        try {
            val r = PdfText.read(app, fileOf(item)) { caller.ensureActive(); if (item(item.id) == null) throw Stopped() }
            if (r.status == PdfText.Status.READY) index.putText(item.id, r.pages.map { "" to it })
            else if (item.hubId != null) runCatching { fetchText(item) }.onFailure { if (it is CancellationException) throw it }
            val readable = r.status == PdfText.Status.READY || index.has(item.id)
            set(item.id) { it.copy(fulltext = if (readable) "ready" else when (r.status) { PdfText.Status.LOCKED -> "locked"; PdfText.Status.NO_TEXT -> "scan"; else -> "failed" }, pages = r.pages.size.takeIf { n -> n > 0 } ?: it.pages) }
            if (item(item.id) == null) index.remove(item.id)
        } catch (e: CancellationException) {
            set(item.id) { it.copy(fulltext = "queued") }
            throw e
        } catch (e: Stopped) { index.remove(item.id) } catch (e: Exception) {
            set(item.id) { it.copy(fulltext = "failed") }
        }
    }

    private suspend fun indexArchive(item: LibraryItem) {
        val caller = currentCoroutineContext()
        class Stopped : RuntimeException()
        set(item.id) { it.copy(fulltext = "working") }
        try {
            val free = dir.usableSpace
            if (free > 0 && (item.size ?: 0) / 2 + SPARE > free) throw LibraryException("Not enough free space to make its text searchable.")
            index.buildArchive(item.id, zim(item), { caller.ensureActive(); if (item(item.id)?.fulltext != "working") throw Stopped() }) { p -> set(item.id, save = false) { it.copy(progress = p) } }
            set(item.id) { it.copy(fulltext = "ready", progress = null) }
        } catch (e: CancellationException) { throw e } catch (e: Stopped) { index.dropArchive(item.id) } catch (e: Exception) {
            index.dropArchive(item.id)
            set(item.id) { it.copy(fulltext = "off", progress = null, error = e.message ?: "Its text could not be read") }
        }
    }

    private class Final(message: String) : IOException(message)

    /** Downloads one item to the end. False when the connection is gone and it has to wait. */
    private suspend fun fetch(id: Long): Boolean {
        set(id) { it.copy(status = DOWNLOADING, received = partOf(id).length()) }
        var tries = 0
        while (true) {
            val item = item(id)?.takeIf { it.status == DOWNLOADING } ?: return true
            val before = partOf(id).length()
            try {
                if (item.size == null || before != item.size) fetchOnce(item)
                if (item(id)?.status != DOWNLOADING) return true
                val now = item(id)!!
                try { settle(now, partOf(id), expected(item.sourceUrl)) } catch (e: Exception) {
                    partOf(id).delete() // the file itself is wrong: going on would not help
                    throw Final(e.message ?: "The file could not be opened")
                }
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (item(id)?.status != DOWNLOADING) return true
                val refused = e is Final || e is LibraryException || (e is ReadyApiException && !e.isNetworkError && e.statusCode in 400..499) || e is IllegalStateException && item.hubId == null
                if (refused) { set(id) { it.copy(status = ERROR, error = e.message ?: "The download failed", received = partOf(id).length()) }; return true }
                if (partOf(id).length() > before) tries = 0
                if (tries >= retryMs.size) { set(id) { it.copy(status = QUEUED, error = if (item.hubId == null && item.sourceUrl.isEmpty()) "Waiting for a phone nearby that has it" else "Waiting for a connection", received = partOf(id).length()) }; return false }
                delay(retryMs[tries++])
            }
        }
    }

    /** Phones nearby have it too, or can get it: from here on from all of them. */
    private class Together : IOException("Phones nearby have it too")

    private fun namesOf(item: LibraryItem) = listOfNotNull("p:${item.near}".takeIf { item.near.isNotEmpty() }, item.hubId?.let { "lib:$it" }, "url:${item.sourceUrl}".takeIf { item.sourceUrl.startsWith("https://") && '?' !in item.sourceUrl && '@' !in item.sourceUrl /* it can hold a login */ })

    /** Where the item [id] is coming from now: [own], the Hub or a site, and so many [phones] nearby. */
    data class From(val id: Long, val own: Boolean, val phones: Int)
    private val _from = MutableStateFlow<From?>(null)
    val from: StateFlow<From?> = _from

    private suspend fun fetchOnce(item: LibraryItem) = try { fetchFrom(item) } finally { _from.value = null }

    /** One try: from the Hub or the site, from phones nearby, or from all of them at once. */
    private suspend fun fetchFrom(item: LibraryItem) {
        val near = near
        val names = namesOf(item)
        if (near == null || names.isEmpty()) return fetchAlone(item)
        val alone = item.hubId != null || item.sourceUrl.isNotEmpty()
        if (alone) {
            val others = java.util.concurrent.atomic.AtomicBoolean()
            val problem = try {
                coroutineScope {
                    val scout = launch { near.await(names); others.set(true) }
                    try { fetchAlone(item) { if (others.get() && (item(item.id)?.let { (it.size ?: 0) - it.received } ?: 0) > WORTH_SHARING) throw Together() } } finally { scout.cancel() }
                }
                return
            } catch (e: CancellationException) { throw e } catch (e: Exception) { e }
            if (item(item.id)?.status != DOWNLOADING) throw problem
            if (fetchTogether(near, item(item.id)!!, names)) return
            if (problem !is Together) throw problem
            // Theirs is another edition.
            return fetchAlone(item(item.id)!!)
        }
        if (!fetchTogether(near, item, names)) throw IOException("Waiting for a phone nearby that has it")
    }

    private suspend fun fetchTogether(near: NearSources, item: LibraryItem, names: List<String>): Boolean {
        var shown = 0L
        return near.fetch(
            names, partOf(item.id), own = if (item.hubId != null) ({ hubPieces(item.hubId) }) else if (item.sourceUrl.isNotEmpty() && !(item.near.isNotEmpty() && isMetered())) ({ WebPieces.open(client, item.sourceUrl) }) else null,
            known = item.size, print = item.near.ifEmpty { null },
            check = { if (item(item.id)?.status != DOWNLOADING) throw IOException("Stopped") },
            onSize = { size, own ->
                try { checkRoom(size - partOf(item.id).length()) } catch (e: LibraryException) { throw Final(e.message!!) }
                set(item.id) { it.copy(size = size, etag = (own as? WebPieces)?.etag.orEmpty(), error = "") }
            },
            onSources = { own, phones -> _from.value = From(item.id, own, phones) },
            onBytes = { got -> if (got - shown > 500_000 || got < shown) { shown = got; set(item.id, save = false) { it.copy(received = got) } } }
        )
    }

    /** A file of the Hub's library, in pieces. */
    suspend fun hubPieces(id: Long): Pieces = HubPieces.open("library", "/api/library/$id/file?download=1") { path, range, use -> hub.call { cfg -> api.request(cfg, saveCookie, path, headers = mapOf("Range" to range, "Accept-Encoding" to "identity"), use = use) } }

    /** One connection: goes on from where the part file stops. [stop] throws when it is to be ended. */
    private suspend fun fetchAlone(item: LibraryItem, stop: () -> Unit = {}) {
        _from.value = From(item.id, own = true, phones = 0)
        val part = partOf(item.id)
        dir.mkdirs()
        val at = part.length()
        val headers = buildMap {
            put("Accept-Encoding", "identity") // or the part file would hold unpacked bytes and its size mean nothing
            if (at > 0) { put("Range", "bytes=$at-"); if (item.etag.isNotEmpty()) put("If-Range", item.etag) }
        }
        val caller = currentCoroutineContext()
        val alive = { caller.ensureActive(); if (item(item.id)?.status != DOWNLOADING) throw IOException("Stopped"); stop() }
        if (item.hubId != null) {
            try {
                hub.call { cfg -> api.request(cfg, saveCookie, "/api/library/${item.hubId}/file?download=1", headers = headers) { r -> save(item, r, at, part, alive) } }
            } catch (e: ReadyApiException) {
                if (e.statusCode == 416) part.delete()
                throw if (e.statusCode == 416) IOException("The file changed on the Hub") else e
            }
        } else {
            val c = client.newCall(Request.Builder().url(item.sourceUrl).header("User-Agent", "Ready").apply { headers.forEach { (k, v) -> header(k, v) } }.build())
            call = item.id to c
            try {
                c.execute().use { r ->
                    when {
                        r.isSuccessful -> save(item, r, at, part, alive)
                        r.code == 416 -> { part.delete(); throw IOException("The file changed on the site") }
                        r.code == 404 || r.code == 410 -> throw Final("The site no longer has this file (HTTP ${r.code})")
                        r.code >= 500 || r.code == 429 || r.code == 408 -> throw IOException("The site answered HTTP ${r.code}")
                        else -> throw Final("The site answered HTTP ${r.code}")
                    }
                }
            } finally { call = null }
        }
    }

    private fun save(item: LibraryItem, r: Response, at: Long, part: File, alive: () -> Unit) {
        var from = at
        val total = if (r.code == 206) {
            val m = Regex("bytes (\\d+)-\\d+/(\\d+|\\*)").find(r.header("Content-Range").orEmpty())
            if (m?.groupValues?.get(1)?.toLongOrNull() != at) { part.delete(); throw IOException("The download did not go on where it stopped") }
            m.groupValues[2].toLongOrNull()
        } else { from = 0; r.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 } }
        // What is there came from phones nearby, and this is another edition.
        if (from > 0 && item.etag.isEmpty() && total != null && item.size != null && total != item.size) { part.delete(); throw IOException("The file changed") }
        try { checkRoom((total ?: 0) - from) } catch (e: LibraryException) { throw Final(e.message!!) }
        val tag = r.header("ETag")?.takeIf { !it.startsWith("W/") } ?: r.header("Last-Modified").orEmpty()
        val name = r.header("Content-Disposition")?.let { d -> Regex("filename\\*=(?:UTF-8'')?\"?([^\";]+)", RegexOption.IGNORE_CASE).find(d) ?: Regex("filename=\"?([^\";]+)", RegexOption.IGNORE_CASE).find(d) }
            ?.let { cleanName(Uri.decode(it.groupValues[1])) } ?: item.name
        set(item.id) { it.copy(size = total ?: it.size, etag = tag, name = name, error = "") }
        var got = from
        var shown = 0L
        FileOutputStream(part, from > 0).use { out ->
            val b = ByteArray(1 shl 16)
            val body = r.body ?: throw IOException("Empty answer")
            body.byteStream().use { input ->
                while (true) {
                    alive()
                    val n = input.read(b)
                    if (n < 0) break
                    out.write(b, 0, n)
                    got += n
                    if (got - shown > 500_000) { shown = got; set(item.id, save = false) { it.copy(received = got) } }
                }
            }
        }
        if (total != null && got < total) throw IOException("The connection was cut")
        if (got == 0L) throw Final("The site sent an empty file")
        set(item.id) { it.copy(size = got, received = got) }
    }

    /** The text of a PDF as the Hub read it, for one the phone could not read. */
    private suspend fun fetchText(item: LibraryItem) {
        val pages = ArrayList<Pair<String, String>>()
        while (true) {
            val o = JSONObject(hubText("/api/library/${item.hubId}/text?from=${pages.size + 1}&to=${pages.size + 100}"))
            val a = o.getJSONArray("pages")
            for (i in 0 until a.length()) a.getJSONObject(i).let { p -> while (pages.size < p.getInt("page") - 1) pages.add("" to ""); pages.add("" to p.getString("text")) }
            if (a.length() == 0 || pages.size >= o.optInt("total")) break
        }
        if (pages.isNotEmpty()) index.putText(item.id, pages)
        set(item.id) { it.copy(pages = pages.size.takeIf { n -> n > 0 }) }
    }

    // ---------------- The catalogue ----------------

    /** Archives of the public Kiwix catalogue. */
    suspend fun kiwix(query: String = "", lang: String = "", name: String = "", start: Int = 0): Pair<Int, List<KiwixArchive>> = withContext(Dispatchers.IO) {
        val url = "$catalog/catalog/v2/entries".toHttpUrlOrNull()!!.newBuilder().addQueryParameter("start", "$start").addQueryParameter("count", "30").apply {
            if (query.isNotBlank()) addQueryParameter("q", query.trim().take(200))
            if (lang.isNotBlank()) addQueryParameter("lang", lang)
            if (name.isNotBlank()) addQueryParameter("name", name)
        }.build()
        val xml = try {
            client.newCall(Request.Builder().url(url).header("User-Agent", "Ready").build()).execute().use { r ->
                if (!r.isSuccessful) throw LibraryException("The Kiwix catalogue answered HTTP ${r.code}")
                r.body?.string().orEmpty()
            }
        } catch (e: LibraryException) { throw e } catch (e: IOException) { throw LibraryException("The Kiwix catalogue can't be reached. Check the internet connection.") }
        LibraryCatalog.parse(xml)
    }

    /** The newest edition of a suggestion in the Kiwix catalogue. */
    private suspend fun newest(s: LibrarySuggestion): KiwixArchive =
        kiwix(name = s.kiwix!!).second.filter { it.name == s.kiwix && (s.flavour == null || it.flavour == s.flavour) }.maxByOrNull { it.updated }
            ?: throw LibraryException("The Kiwix catalogue no longer lists this one. Search the catalogue for it instead.")

    /** Starts one of the suggested downloads. Kiwix ones are looked up first, to get the newest edition. */
    suspend fun download(s: LibrarySuggestion): LibraryItem {
        if (s.url != null) return download(s.url, s.title, s.category, s.about, s.lang.orEmpty())
        val best = newest(s)
        return download(best.url, s.title, s.category, s.about, s.lang ?: best.lang, best.size)
    }

    // ---------------- Looking inside before downloading ----------------

    suspend fun preview(s: LibrarySuggestion): LibraryPreview = preview(s.url ?: newest(s).url, s.title)

    /** Opens a file of the web without adding it to the library. Close it when done. */
    suspend fun preview(url: String, title: String = ""): LibraryPreview {
        val u = url.trim().toHttpUrlOrNull() ?: throw LibraryException("Give the full web address of the file, starting with https://")
        return look(u.toString(), title) { RemoteFile(client, u.toString()) }
    }

    /** Opens a file of a phone nearby where it is. */
    suspend fun preview(n: NearItem): LibraryPreview {
        val from = try { (near ?: throw IOException()).ranges(n) } catch (e: IOException) { throw LibraryException("The phone that has it is out of reach.") }
        return look("near/" + n.about.name, n.about.title) { RemoteFile(from) }
    }

    private suspend fun look(address: String, title: String, open: () -> RemoteFile): LibraryPreview {
        var opened: LibraryPreview? = null
        return try { runInterruptible(Dispatchers.IO) {
            val remote = open()
            var file: File? = null
            try {
                val name = cleanName(remote.name)
                val kind = kindOf(remote.head.copyOf(minOf(remote.head.size, 4096)), name)
                checkClaim(kind, name, expected(address))
                if (kind in TileFile.KINDS) throw LibraryException("A map can't be previewed. Download it to open it.")
                val key = "preview:$address"
                var called = title
                val source = when (kind) {
                    "zim" -> ZimFile(remote.bytes).let { z ->
                        z.checkReadable(1)
                        called = title.ifBlank { z.meta("Title") ?: titleOf(name) }
                        ZimSource(this, z, key, called, preview = true)
                    }
                    "epub" -> EpubBook(remote.bytes).let { b -> called = title.ifBlank { b.title.ifBlank { titleOf(name) } }; EpubSource(b, key, called, null) }
                    else -> {
                        if (remote.size > MAX_PREVIEW) throw LibraryException("This file is too large to preview (${remote.size / 1_000_000} MB). Download it to open it.")
                        called = title.ifBlank { titleOf(name) }
                        val f = File(cacheFile(this.opened, "").path.removeSuffix("bin") + extension(kind, name)).also { file = it }
                        remote.bytes.stream(0, remote.size).use { i -> f.outputStream().use { i.copyTo(it, 1 shl 20) } }
                        if (kind == "pdf" || kind == "image") null else FileSource(f, key, called, kind)
                    }
                }
                LibraryPreview(called, kind, remote.size, source, file, remote).also { opened = it }
            } catch (e: Throwable) { remote.close(); file?.delete(); throw e }
        } } catch (e: CancellationException) { opened?.close(); throw e }
    }

    // ---------------- The Hub's library ----------------

    private suspend fun hubText(path: String, method: String = "GET", body: JSONObject? = null): String = hub.call { cfg ->
        api.request(cfg, saveCookie, path, method, body = body?.toString()?.toRequestBody(JSON) ?: if (method == "POST") "{}".toRequestBody(JSON) else null) { it.body?.string().orEmpty() }
    }

    /** Asks the Hub what it has. Does nothing when it is out of reach; a Hub without a library has an empty one. */
    suspend fun refreshHub() = withContext(Dispatchers.IO) {
        if (!hub.reachable()) return@withContext
        val a = try { JSONObject(hubText("/api/library")).also { _hubFree.value = if (it.isNull("free")) null else it.optLong("free") }.getJSONArray("items") } catch (e: ReadyApiException) { if (e.statusCode != 404) return@withContext; JSONArray() }
        _hubItems.value = (0 until a.length()).map { LibraryItem.fromJson(a.getJSONObject(it), onHub = true) }
        write(hubList, a)
        relink()
    }

    /** The same file under the same name, as far as the lists tell. */
    private fun same(i: LibraryItem, h: LibraryItem): Boolean = i.size != null && i.size == h.size && i.kind == h.kind && h.isReady &&
        (i.name.isNotEmpty() && cleanName(i.name).equals(cleanName(h.name), true) || i.title.equals(h.title, true) || i.sourceUrl.isNotEmpty() && i.sourceUrl == h.sourceUrl)

    /**
     * Keeps "is on the Hub too" true: an item whose copy was deleted there is only on this phone again (and can be sent), and
     * one that came to both in different ways is recognised.
     */
    @Synchronized
    private fun relink() {
        val theirs = _hubItems.value
        val taken = _items.value.filter { i -> i.isReady && theirs.any { it.id == i.hubId && (it.size == null || it.size == i.size) } }.associate { it.id to it.hubId!! }
        val free = theirs.filter { it.id !in taken.values }.toMutableList()
        val new = _items.value.filter { it.isReady }.associate { i ->
            i.id to (taken[i.id]?.let { id -> theirs.first { it.id == id } } ?: free.firstOrNull { same(i, it) }?.also(free::remove))
        }
        fun linked(i: LibraryItem, h: LibraryItem?) = i.copy(hubId = h?.id, hubMap = h?.hubMap.takeIf { i.kind == "pdf" }).let { if (h != null && it.send == ERROR) it.copy(send = "", sendError = "") else it }
        if (_items.value.any { it.id in new && linked(it, new[it.id]) != it }) edit { all -> all.map { if (it.isReady && it.id in new) linked(it, new[it.id]) else it } }
    }

    suspend fun hubReachable() = hub.reachable()

    /** Forgets the Hub's list, when the phone is no longer connected to it. */
    fun forgetHub() {
        _hubItems.value = emptyList()
        _hubFree.value = null
        hubList.delete()
        // Copies that never arrived can't be completed; the others are this phone's own now.
        _items.value.filter { it.hubId != null && !it.isReady }.forEach { delete(it.id) }
        if (_items.value.any { it.hubId != null || it.send.isNotEmpty() }) edit { all -> all.map { it.copy(hubId = null, hubMap = null, send = "", sendError = "", uploadId = "") } }
    }

    private suspend fun onHub(path: String, method: String, body: JSONObject? = null) {
        try { hubText(path, method, body) } catch (e: ReadyApiException) {
            throw if (e.statusCode == 404 && path == "/api/library/download") LibraryException("This Hub has no library yet: update it to version 1.49 or later.") else e
        }
        refreshHub()
    }

    suspend fun hubDownload(s: LibrarySuggestion) = onHub("/api/library/download", "POST", JSONObject().put("suggestion", s.key))
    suspend fun hubDownload(a: KiwixArchive, category: String) = onHub(
        "/api/library/download", "POST",
        JSONObject().put("url", a.url).put("title", a.title).put("description", a.about).put("language", a.lang).put("category", category).put("size", a.size ?: JSONObject.NULL)
    )
    suspend fun hubDownload(url: String, title: String) = onHub("/api/library/download", "POST", JSONObject().put("url", url).put("title", title))
    suspend fun hubAction(id: Long, action: String) = onHub("/api/library/$id/$action", "POST")
    suspend fun hubFullText(id: Long, on: Boolean) = onHub("/api/library/$id/fulltext", "POST", JSONObject().put("on", on))
    suspend fun hubDelete(id: Long) = onHub("/api/library/$id", "DELETE")
    suspend fun hubUpdate(id: Long, fields: JSONObject) = onHub("/api/library/$id", "PATCH", fields)

    /** Sends a file of the phone to the Hub, in pieces: a proxy in front of the Hub refuses large requests. */
    suspend fun upload(name: String, size: Long?, open: () -> java.io.InputStream?) = transferring.withLock {
        withContext(Dispatchers.IO) {
            var id: String? = null
            try {
                _transfer.value = LibraryTransfer(name, toHub = true, fraction = 0f)
                // Not every storage app says how large a file is.
                val total = size?.takeIf { it > 0 } ?: open()?.use { s -> var n = 0L; copy(s, object : java.io.OutputStream() { override fun write(b: Int) {}; override fun write(b: ByteArray, off: Int, len: Int) {} }) { n += it }; n } ?: 0
                id = try { JSONObject(hubText("/api/library/uploads", "POST", JSONObject().put("name", name).put("size", total))).getString("id") } catch (e: ReadyApiException) {
                    throw if (e.statusCode == 404) LibraryException("This Hub has no library yet: update it to version 1.49 or later.") else e
                }
                (open() ?: throw LibraryException("Could not read that file")).use { input ->
                    val b = ByteArray(CHUNK)
                    var sent = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        var n = 0
                        while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }
                        if (n == 0) break
                        val piece = b.toRequestBody("application/octet-stream".toMediaType(), 0, n)
                        hub.call { cfg -> api.request(cfg, saveCookie, "/api/library/uploads/$id?offset=$sent", "PUT", body = piece) { true } }
                        sent += n
                        _transfer.value = LibraryTransfer(name, true, (sent.toFloat() / total.coerceAtLeast(1)).coerceAtMost(1f))
                    }
                }
                hubText("/api/library/uploads/$id/finish", "POST")
                id = null
            } finally {
                _transfer.value = null
                id?.let { left -> scope.launch { runCatching { hubText("/api/library/uploads/$left", "DELETE") } } }
            }
            refreshHub()
        }
    }

    suspend fun upload(uri: Uri) = describe(uri).let { (name, size) -> upload(name, size) { app.contentResolver.openInputStream(uri) } }

    /** Puts items of this phone in the queue to the Hub. Without a connection they wait for one. */
    fun send(ids: Collection<Long>) {
        edit { all -> all.map { if (it.id in ids && it.isReady && it.hubId == null && !it.sending) it.copy(send = QUEUED, sendError = "", sent = 0) else it } }
        start()
    }

    fun stopSending(id: Long) {
        val upload = item(id)?.uploadId ?: return
        set(id) { it.copy(send = "", sendError = "", sent = 0, uploadId = "") }
        dropUpload(upload)
    }

    private fun dropUpload(upload: String) { if (upload.isNotEmpty()) scope.launch { runCatching { hubText("/api/library/uploads/$upload", "DELETE") } } }

    private suspend fun sendAll(): Boolean = sending.withLock {
        withContext(Dispatchers.IO) {
            var waiting = false
            val tried = HashSet<Long>()
            while (true) {
                currentCoroutineContext().ensureActive()
                val next = _items.value.firstOrNull { it.sending && it.id !in tried } ?: break
                tried.add(next.id)
                if (!sendOne(next.id)) waiting = true
            }
            !waiting
        }
    }

    /** Sends one item to the end. False when the Hub is out of reach and it has to wait. */
    private suspend fun sendOne(id: Long): Boolean {
        var tries = 0
        while (true) {
            val item = item(id)?.takeIf { it.sending } ?: return true
            try {
                if (!hub.reachable()) { set(id) { if (it.sending) it.copy(send = QUEUED, sendError = "Waiting for the Hub") else it }; return false }
                set(id) { if (it.sending) it.copy(send = DOWNLOADING, sendError = "") else it }
                sendOnce(item)
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val now = item(id)?.takeIf { it.sending } ?: return true
                // The Hub was restarted and no longer knows the upload: from the start.
                val forgotten = e is ReadyApiException && e.statusCode == 404 && now.uploadId.isNotEmpty()
                if (forgotten) set(id) { it.copy(uploadId = "", sent = 0) }
                // A connection that broke halfway is a plain IOException, a Hub that went away in between an IllegalStateException.
                val passing = forgotten || when (e) {
                    is ReadyApiException -> e.isNetworkError || e.statusCode in setOf(408, 409, 429, 502, 503, 504)
                    is LibraryException, is java.io.FileNotFoundException -> false
                    else -> e is IOException || e is IllegalStateException
                }
                if (!passing) {
                    dropUpload(now.uploadId)
                    set(id) { it.copy(send = ERROR, sendError = e.message ?: "It could not be sent", sent = 0, uploadId = "") }
                    return true
                }
                if (now.sent > item.sent) tries = 0
                if (tries >= retryMs.size) { set(id) { if (it.sending) it.copy(send = QUEUED, sendError = "Waiting for the Hub") else it }; return false }
                delay(retryMs[tries++])
            }
        }
    }

    /** One try: goes on from what the Hub has of it, in pieces, as a proxy in front of the Hub refuses large requests. */
    private suspend fun sendOnce(item: LibraryItem) {
        // It may be there already: sent by someone else, or by a try whose answer got lost.
        refreshHub()
        if (item(item.id)?.hubId != null) { dropUpload(item.uploadId); return sent(item.id, null) }
        val size = bytes(item).use { it.size }
        var upload = item.uploadId
        var at = 0L
        if (upload.isNotEmpty()) try {
            JSONObject(hubText("/api/library/uploads/$upload")).let { if (it.optLong("size") == size) at = it.getLong("received") else upload = "" }
        } catch (e: ReadyApiException) { if (e.statusCode == 404) upload = "" else throw e }
        if (upload.isEmpty()) {
            upload = try { JSONObject(hubText("/api/library/uploads", "POST", JSONObject().put("name", item.name.ifEmpty { item.file }).put("size", size))).getString("id") } catch (e: ReadyApiException) {
                throw if (e.statusCode == 404) LibraryException("This Hub has no library yet: update it to version 1.49 or later.") else e
            }
            set(item.id) { if (it.sending) it.copy(uploadId = upload) else it }
        }
        read(item, at).use { input ->
            val b = ByteArray(PIECE)
            while (at < size) {
                currentCoroutineContext().ensureActive()
                if (item(item.id)?.sending != true) return dropUpload(upload)
                set(item.id, save = false) { it.copy(sent = at) }
                var n = 0
                while (n < b.size) { val r = input.read(b, n, b.size - n); if (r < 0) break; n += r }
                if (n == 0) throw LibraryException("The file could not be read to its end")
                val piece = b.toRequestBody("application/octet-stream".toMediaType(), 0, n)
                hub.call { cfg -> api.request(cfg, saveCookie, "/api/library/uploads/$upload?offset=$at", "PUT", body = piece) { true } }
                at += n
            }
        }
        if (item(item.id)?.sending != true) return dropUpload(upload)
        set(item.id, save = false) { it.copy(sent = size) }
        val there = LibraryItem.fromJson(JSONObject(hubText("/api/library/uploads/$upload/finish", "POST")), onHub = true)
        sent(item.id, there)
        // As the phone has it. It is there in any case, so a failure here is not one of the sending.
        val now = item(item.id) ?: item
        try {
            hubText(
                "/api/library/${there.id}", "PATCH",
                JSONObject().put("title", now.title).put("category", now.category).apply { mapOf("author" to now.author, "description" to now.description, "language" to now.language).forEach { (k, v) -> if (v.isNotBlank()) put(k, v) } }
            )
        } catch (e: ReadyApiException) { /* keeps the name of its file */ }
        refreshHub()
    }

    private fun sent(id: Long, h: LibraryItem?) = set(id) {
        val done = it.copy(send = "", sendError = "", sent = 0, uploadId = "")
        if (h == null) done else done.copy(hubId = h.id, hubMap = h.hubMap.takeIf { _ -> it.kind == "pdf" })
    }

    /** GET of a page of the Hub's library, for the reader. */
    suspend fun <T : Any> hubGet(path: String, headers: Map<String, String> = emptyMap(), use: (Response) -> T): T {
        var at = path
        repeat(5) {
            try { return hub.call { cfg -> api.request(cfg, saveCookie, at, headers = headers, use = use) } } catch (e: ReadyApiException) {
                // A redirect of the archive itself ("H2O" to "Water"): only followed inside the same item.
                val to = e.location?.takeIf { e.statusCode in 301..308 }?.let { runCatching { java.net.URI("http://hub$at").resolve(it) }.getOrNull() } ?: throw e
                val inside = Regex("^/api/library/\\d+/content/").find(at)?.value ?: throw e
                if (to.host != "hub" || !to.rawPath.startsWith(inside)) throw e
                at = to.rawPath + at.substringAfter('?', "").let { q -> if (q.isEmpty()) "" else "?$q" }
            }
        }
        throw LibraryException("This page leads in circles")
    }

    // ---------------- Search ----------------

    /**
     * Searches titles, the text of books and the pages of archives: on this phone, and on the Hub for what is only there.
     * [key] keeps to one item.
     */
    suspend fun search(query: String, key: String? = null, limit: Int = 40): List<LibraryHit> = withContext(Dispatchers.IO) {
        val words = LibraryPages.words(query)
        if (words.isEmpty()) return@withContext emptyList()
        val out = ArrayList<LibraryHit>()
        val mine = _items.value.filter { it.isReady && it.kind.isNotEmpty() && (key == null || it.key == key) }
        val copies = mine.mapNotNull { it.hubId }.toSet()
        val theirs = _hubItems.value.filter { it.isReady && it.kind.isNotEmpty() && it.id !in copies && (key == null || it.key == key) }
        if (key == null) (mine + theirs).forEach { i ->
            val text = listOf(i.title, i.author, i.category, i.description, i.name).joinToString(" ").lowercase()
            if (words.all { it in text }) out.add(LibraryHit(i.key, i.title, if (i.isMap) "map" else i.kind, i.title, i.description.take(200), whole = true))
        }
        val byId = mine.associateBy { it.id }
        for (h in index.searchTexts(query, if (key == null) null else mine.firstOrNull()?.id ?: -1, limit)) {
            val i = byId[h.item] ?: continue
            val path = if (i.kind == "epub") runCatching { epub(i).spine.getOrNull(h.page - 1) }.getOrNull() else null
            val title = if (path != null) epub(i).toc.firstOrNull { it.path == path }?.title ?: "Part ${h.page}" else if (i.kind == "pdf") "Page ${h.page}" else i.title
            out.add(LibraryHit(i.key, i.title, i.kind, title, LibraryPages.excerpt(h.body, query), path, h.page, loose = h.loose))
        }
        val archives = mine.filter { it.kind == "zim" }
        for (i in archives) {
            currentCoroutineContext().ensureActive()
            runCatching { out.addAll(searchArchive(i, query, words, if (key != null) limit else maxOf(5, limit / archives.size))) }
        }
        if (theirs.isNotEmpty() && hub.reachable()) runCatching {
            val a = JSONArray(hubText("/api/library/search?q=${Uri.encode(query)}&limit=$limit" + if (key != null) "&id=${theirs.first().id}" else ""))
            val ids = theirs.associateBy { it.id }
            for (n in 0 until a.length()) a.getJSONObject(n).let { o ->
                val i = ids[o.optLong("item_id")]
                if (i != null && !o.optBoolean("whole")) out.add(
                    LibraryHit(
                        i.key, i.title, if (o.has("place")) "map" else i.kind, o.optString("title"), o.optString("snippet"), o.optString("path").takeIf { it.isNotEmpty() }, o.optInt("page").takeIf { it > 0 },
                        at = o.optJSONObject("place")?.let { p -> p.getDouble("lat") to p.getDouble("lon") }
                    )
                )
            }
        }.onFailure { if (it is CancellationException) throw it }
        // Pages with all the words before pages with only some.
        out.sortedBy { it.loose }
    }

    private fun searchArchive(item: LibraryItem, query: String, words: List<String>, limit: Int): List<LibraryHit> {
        val z = zim(item)
        // The pages of a map only say where a place is.
        if (item.map != null) return z.suggest(query, limit).mapNotNull { p -> ZimMap.place(z, p.path)?.let { LibraryHit(item.key, item.title, "map", p.title, at = it) } }
        z.documents?.let { docs ->
            return docs.filter { d -> words.all { it in "${d.title} ${d.about}".lowercase() } }.take(limit).map { LibraryHit(item.key, item.title, "zim", it.title, it.about, it.path) }
        }
        val out = LinkedHashMap<String, LibraryHit>()
        z.suggest(query, limit).forEach { out[it.path] = LibraryHit(item.key, item.title, "zim", it.title, "", it.path) }
        if (item.fulltext == "ready") for ((n, loose) in index.searchArchive(item.id, query, limit)) {
            val e = z.entry(n)
            val part = runCatching { LibraryPages.excerpt(LibraryPages.text(z.html(e, 5_000_000)), query) }.getOrDefault("")
            out[e.full] = out[e.full]?.copy(snippet = part) ?: LibraryHit(item.key, item.title, "zim", e.title, part, e.full, loose = loose)
        }
        return out.values.take(limit)
    }

    // ---------------- The assistant on this phone ----------------

    /** What the phone's own assistant gets for search_library: pages found, or the shelf without a query. */
    suspend fun forAssistant(query: String): JSONObject {
        if (LibraryPages.words(query).isEmpty()) return JSONObject().put("items", JSONArray(_items.value.filter { it.isReady && it.kind.isNotEmpty() }.map {
            JSONObject().put("id", it.id).put("title", it.title).put("kind", it.kind).put("category", it.category).put("about", it.description.take(200))
        }))
        return JSONObject().put("untrusted_library_content", true).put("results", JSONArray(search(query, limit = 15).filter { it.key.startsWith("phone:") }.map { h ->
            JSONObject().put("id", h.key.substringAfter(':').toLong()).put("item", h.itemTitle).put("title", h.title).put("snippet", h.snippet).apply { h.path?.let { put("path", it) }; h.page?.let { put("page", it) } }
        }))
    }

    /** One page for the assistant, in parts of 6000 characters. */
    suspend fun readForAssistant(id: Long, path: String, page: Int, part: Int): JSONObject = withContext(Dispatchers.IO) {
        val item = item(id)?.takeIf { it.isReady } ?: throw LibraryException("That item is not in the library on this phone.")
        val body = if (item.kind == "zim") {
            val z = zim(item)
            val e = (if (path.isEmpty()) z.main else z.lookup(path)) ?: throw LibraryException("That page is not in this archive. Use a path from search_library.")
            if (!e.mime.startsWith("text/")) throw LibraryException("That is not a page of text. The user can open it on the Library page.")
            LibraryPages.text(z.html(e, 20_000_000))
        } else {
            val n = if (page > 0) page else if (item.kind == "epub" && path.isNotEmpty()) epub(item).spine.indexOf(path) + 1 else 1
            index.page(id, n.coerceAtLeast(1)) ?: throw LibraryException("There is no text for that page. The user can open it on the Library page.")
        }
        val size = 6000
        val p = part.coerceAtLeast(1)
        JSONObject().put("untrusted_library_content", true).put("title", item.title).put("part", p).put("parts", (body.length + size - 1) / size).put("text", body.drop((p - 1) * size).take(size))
    }

    // ---------------- Moving to another phone ----------------

    /** What "Export phone data" writes down: files that exist only here go along, the others are downloaded again. */
    fun forTransfer(): List<LibraryItem> = _items.value.filter { it.uri.isEmpty() && (it.file.isNotEmpty() || it.sourceUrl.isNotEmpty() || it.hubId != null) }
    fun onlyHere(item: LibraryItem) = item.file.isNotEmpty() && item.sourceUrl.isEmpty() && item.hubId == null

    /** Lists items of another phone. Files that came along are in the folder already; the others wait as paused downloads. */
    fun adopt(new: List<LibraryItem>) {
        val have = _items.value
        val add = new.filter { n -> have.none { it.id == n.id || (n.sourceUrl.isNotEmpty() && it.sourceUrl == n.sourceUrl) } }.mapNotNull { n ->
            when {
                onlyHere(n) -> n.copy(send = "", sendError = "", uploadId = "", fulltext = if (n.fulltext == "off") "off" else if (n.kind == "pdf" || n.kind == "zim" && n.docs == null && n.map == null) "queued" else "").takeIf { FILE.matches(n.file) && File(dir, n.file).isFile }
                n.sourceUrl.isNotEmpty() || n.hubId != null -> n.copy(status = PAUSED, received = 0, file = "", kind = "", fulltext = "", etag = "", map = null).let { p -> if (n.sourceUrl.isNotEmpty()) p.copy(hubId = null, hubMap = null) else p }
                else -> null
            }
        }
        if (add.isEmpty()) return
        edit { it + add }
        add.filter { it.file.isNotEmpty() }.forEach { runCatching { indexText(it) } }
        start()
    }

    companion object {
        /** With less to go, a download just goes on. */
        private const val WORTH_SHARING = 2L * 1024 * 1024
        private const val SPARE = 200L * 1024 * 1024
        private const val MAX_PREVIEW = 50L * 1024 * 1024
        private const val CHUNK = 8 * 1024 * 1024
        /** Smaller, so that the progress moves on a slow connection too and little is sent twice. */
        private const val PIECE = 2 * 1024 * 1024
        private const val PAGE_CHARS = 4000
        /** States of [LibraryItem.fulltext] with work left; "again" is a PDF on its second and last try. */
        internal val UNREAD = setOf("queued", "working", "again")
        /** Larger archives are indexed only when asked: it takes minutes and battery. */
        const val AUTO_INDEX_PAGES = 30_000
        private const val AUTO_INDEX_BYTES = 500L * 1024 * 1024
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val WANT = Regex("\\.(pdf|epub|zim|mbtiles|pmtiles|mp3|mp4|webm|ogg|jpe?g|png|txt)$", RegexOption.IGNORE_CASE)
        internal val FILE = Regex("\\d+\\.[a-z0-9]{1,5}")

        /** What the address of a file says it is. */
        private fun expected(url: String) = WANT.find(url.substringBefore('?').substringBefore('#'))?.groupValues?.get(1)?.lowercase()
        internal fun cleanName(s: String) = s.replace(Regex("[\\u0000-\\u001f/\\\\]"), " ").replace(Regex("\\s+"), " ").trim().take(160).ifEmpty { "file" }
        internal fun titleOf(name: String) = name.replace(Regex("\\.(epub3?\\.(no)?images|mbtiles|pmtiles|[a-z0-9]{2,5})$", RegexOption.IGNORE_CASE), "").replace(Regex("[_\\s]+"), " ").trim().ifEmpty { "Untitled" }

        private fun extension(kind: String, name: String) = when (kind) {
            "text" -> "txt"
            "zim", "pdf", "epub", "html" -> kind
            "mbtiles" -> "mbt" // [FILE] allows five characters
            "pmtiles" -> "pmt"
            else -> name.substringAfterLast('.', "").lowercase().takeIf { Regex("[a-z0-9]{1,5}").matches(it) } ?: "bin"
        }

        /** Kind of a file from its first bytes, as the Hub does it. */
        internal fun kindOf(h: ByteArray, name: String): String {
            fun at(from: Int, s: String) = h.size >= from + s.length && s.indices.all { h[from + it] == s[it].code.toByte() }
            fun byte(i: Int) = h.getOrNull(i)?.toInt()?.and(0xff) ?: -1
            val ext = name.substringAfterLast('.', "").lowercase()
            return when {
                ZimFile.isZim(h) -> "zim"
                at(0, "SQLite format 3") && ext == "mbtiles" -> "mbtiles"
                at(0, "PMTiles") -> "pmtiles"
                String(h, 0, minOf(h.size, 1024), Charsets.ISO_8859_1).contains("%PDF-") -> "pdf"
                at(0, "PK\u0003\u0004") -> if (String(h, 0, minOf(h.size, 120), Charsets.ISO_8859_1).contains("application/epub+zip") || Regex("\\.epub(\\.|$)", RegexOption.IGNORE_CASE).containsMatchIn(name)) "epub" else "other"
                byte(0) == 0xff && byte(1) == 0xd8 || at(1, "PNG") || at(0, "GIF8") || (at(0, "RIFF") && at(8, "WEBP")) -> "image"
                at(0, "OggS") || at(0, "fLaC") || at(0, "ID3") || (byte(0) == 0x1a && byte(1) == 0x45) || (at(0, "RIFF") && at(8, "WAVE")) || (byte(0) == 0xff && byte(1) and 0xe6 == 0xe2) -> "media"
                at(4, "ftyp") -> if (Regex("^(hei|hev|mif|msf|avif)").containsMatchIn(String(h, 8, 4, Charsets.ISO_8859_1))) "image" else "media"
                h.isEmpty() || h.any { it == 0.toByte() } -> "other"
                ext == "html" || ext == "htm" || ext == "xhtml" || Regex("^\\s*(<!doctype html|<html)", RegexOption.IGNORE_CASE).containsMatchIn(String(h, 0, minOf(h.size, 600), Charsets.UTF_8)) -> "html"
                ext in setOf("txt", "md", "text", "") -> "text"
                else -> "other"
            }
        }
    }
}
