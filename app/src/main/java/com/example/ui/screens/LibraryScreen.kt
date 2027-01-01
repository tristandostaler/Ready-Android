package com.example.ui.screens

import kotlinx.coroutines.flow.MutableStateFlow
import com.example.data.repository.NearSources
import com.example.data.repository.NearItem
import androidx.compose.foundation.lazy.LazyListScope
import com.example.ui.components.rememberFilePicker
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.EpubBook
import com.example.data.local.FileBytes
import com.example.data.local.KiwixArchive
import com.example.data.local.LibraryPages
import com.example.data.local.LibrarySuggestion
import com.example.data.local.LibrarySuggestions
import com.example.data.model.LibraryHit
import com.example.data.model.LibraryItem
import com.example.data.repository.EpubSource
import com.example.data.repository.LibraryPreview
import com.example.data.repository.LibrarySource
import com.example.data.repository.LibraryTarget
import com.example.data.repository.PhoneLibrary
import com.example.data.repository.source
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val KIND_ICONS = mapOf("zim" to "🌐", "pdf" to "📄", "epub" to "📖", "text" to "📝", "html" to "📃", "image" to "🖼️", "media" to "🎬", "map" to "🗺️")
/** Why the pages of a PDF can't be searched. */
internal val NOT_SEARCHABLE = mapOf(
    "scan" to "A scan: you can read it, but not search inside",
    "locked" to "Protected by a password: its text can't be searched",
    "failed" to "Its text could not be read, so it can't be searched"
)
private val KIND_NAMES = mapOf("zim" to "Kiwix archive", "pdf" to "PDF", "epub" to "Book", "text" to "Text", "html" to "Web page", "image" to "Picture", "media" to "Audio or video", "map" to "Map", "mbtiles" to "Map", "pmtiles" to "Map")
private val LibraryItem.look: String get() = if (isMap) "map" else kind

/** One line of the shelf: the same thing on this phone, on the Hub, or on both. */
internal class ShelfEntry(val phone: LibraryItem?, val hub: LibraryItem?, /** The same file on phones nearby, while it is not complete on this one. */ val near: NearItem? = null) {
    val main: LibraryItem = phone ?: hub!!
    val key: String get() = main.key
    /** Complete on this phone. */
    val here: Boolean get() = phone?.isReady == true
    val onHub: Boolean get() = hub != null
    val canSend: Boolean get() = here && phone!!.kind.isNotEmpty() && hub == null && !phone.sending
    val canCopy: Boolean get() = phone == null && hub!!.isReady && hub.kind.isNotEmpty()

    companion object {
        fun of(mine: List<LibraryItem>, hub: List<LibraryItem>, near: List<NearItem> = emptyList()): List<ShelfEntry> {
            val byId = hub.associateBy { it.id }
            val used = HashSet<Long>()
            val here = mine.map { p -> ShelfEntry(p, p.hubId?.let(byId::get)?.takeIf { (it.size == null || it.size == p.size) && used.add(it.id) }) }
            val all = here + hub.filter { it.id !in used }.map { ShelfEntry(null, it) }
            return if (near.isEmpty()) all else all.map { e -> if (e.here) e else near.firstOrNull { same(e.main, it) }?.let { ShelfEntry(e.phone, e.hub, it) } ?: e }
        }

        /** The Hub does not tell what is in a file. Two large ones of exactly the same size are the same; small ones need more. Copying compares them before it mixes them. */
        private fun same(i: LibraryItem, n: NearItem): Boolean = i.near == n.print ||
            i.size == n.size && (i.kind.isEmpty() || i.kind == n.about.kind) && (n.size > 1_000_000 || i.title == n.about.title || i.name.isNotEmpty() && i.name == n.about.name)
    }
}

/** Which part of the shelf is shown. */
private enum class Where(val label: String, val has: (ShelfEntry) -> Boolean) {
    ALL("All", { true }),
    PHONE("Phone only", { !it.onHub }),
    BOTH("Both", { it.onHub && it.phone != null }),
    HUB("Hub only", { it.phone == null }),
    NEAR("Phones nearby", { it.near != null })
}

/** What is about to be deleted, and from where. */
private class Deleting(val entries: List<ShelfEntry>, val phone: Boolean, val hub: Boolean)

/** A download that waits for a yes, because it is large and the phone is on mobile data. */
private class Asked(val title: String, val size: Long, val go: () -> Unit)

/** Something of the web or a nearby phone to look inside before downloading it, and how to download it from there. */
private class Look(val title: String, val open: suspend () -> LibraryPreview, /** On a phone nearby, not on the web. */ val near: Boolean = false, val get: (title: String) -> Unit)

/**
 * The Library: books, guides and offline sites to read without internet. It works without a Hub; with one, it also shows
 * what the Hub has, to read there or to copy to the phone.
 */
@Composable
fun LibraryScreen(
    library: PhoneLibrary,
    hubConnected: Boolean,
    isOnline: Boolean,
    onMobileData: () -> Boolean,
    /** Runs an action that outlives this page and shows how it ended: the message it returns, or its error. */
    act: (suspend () -> String?) -> Unit,
    onToast: (String) -> Unit,
    onBack: () -> Unit,
    startTab: Int = 0,
    /** An item to open at once, chosen elsewhere in the app. */
    startKey: String? = null,
    onStarted: () -> Unit = {},
    /** Shows a map of the library on the offline map, at a place found in it when there is one. False when it can't be shown there. */
    onOpenMap: (LibraryItem, place: LibraryHit?) -> Boolean = { _, _ -> false },
    /** What phones nearby have. */
    near: NearSources? = null,
    onOpenNearMap: (NearItem) -> Unit = {}
) {
    val mine by library.items.collectAsState()
    val hubItems by library.hubItems.collectAsState()
    val transfer by library.transfer.collectAsState()
    val nearItems by remember(near) { near?.items ?: MutableStateFlow(emptyList()) }.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var openPath by rememberSaveable { mutableStateOf<String?>(null) }
    var openPage by rememberSaveable { mutableStateOf<Int?>(null) }
    var openWhenReady by rememberSaveable { mutableStateOf<Long?>(null) }
    var pageWhenReady by rememberSaveable { mutableStateOf<Int?>(null) }
    var picked by remember { mutableStateOf<Triple<Uri, String, Long?>?>(null) }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var look by remember { mutableStateOf<Look?>(null) }

    LaunchedEffect(hubConnected, isOnline) { if (hubConnected && isOnline) runCatching { library.refreshHub() } }
    // A download on the Hub, or a new item being read there, changes without a word to the phone.
    val hubBusy = hubItems.any { it.downloading || it.status == "indexing" || it.fulltext == "queued" || it.fulltext == "indexing" }
    LaunchedEffect(hubBusy, isOnline) { while (hubBusy && isOnline) { delay(3000); runCatching { library.refreshHub() } } }
    LaunchedEffect(isOnline) { if (isOnline) library.start() }
    LaunchedEffect(mine, openWhenReady) {
        val i = openWhenReady?.let(library::item)
        if (openWhenReady != null && (i == null || i.status == LibraryItem.ERROR)) openWhenReady = null
        else if (i != null && i.isReady) { openWhenReady = null; if (openKey == null && !(i.isMap && pageWhenReady == null && onOpenMap(i, null))) { openKey = i.key; openPath = null; openPage = pageWhenReady } }
    }
    KeepScreenOn(transfer != null || mine.any { it.downloading || it.send == LibraryItem.DOWNLOADING })

    fun large(title: String, size: Long?, go: () -> Unit) {
        if ((size ?: 0) > 50_000_000 && onMobileData()) asked = Asked(title, size!!, go) else go()
    }
    fun tryTo(action: () -> Unit) { try { action() } catch (e: Exception) { onToast(e.message ?: "That did not work") } }
    fun copyToPhone(i: LibraryItem, open: Boolean, page: Int? = null) = large(i.title, i.size) { tryTo { val c = library.saveFromHub(i, ShelfEntry.of(emptyList(), listOf(i), nearItems).first().near); if (open) { pageWhenReady = page; openWhenReady = c.id } } }
    fun nameOf(items: List<LibraryItem>) = items.singleOrNull()?.title ?: "${items.size} items"
    fun copyAll(items: List<LibraryItem>) { if (items.isNotEmpty()) large(nameOf(items), items.sumOf { it.size ?: 0 }) { ShelfEntry.of(emptyList(), items, nearItems).forEach { e -> tryTo { library.saveFromHub(e.hub!!, e.near) } } } }
    fun sendAll(items: List<LibraryItem>) { if (items.isNotEmpty()) large(nameOf(items), items.sumOf { it.size ?: 0 }) { library.send(items.map { it.id }) } }

    fun open(i: LibraryItem, hit: LibraryHit? = null) {
        val path = hit?.path; val page = hit?.page
        when {
            !i.isReady -> onToast(if (i.downloading) "Still downloading" else i.error.ifEmpty { "Not downloaded yet" })
            // A page found in a PDF that is also a map is something to read.
            i.isMap && page == null && onOpenMap(library.copyOf(i) ?: i, hit?.takeIf { it.at != null }) -> {}
            !i.onHub || i.kind in setOf("zim", "epub", "html") -> { openPath = path; openPage = page; openKey = i.key }
            // Files with their own viewer are read from the phone.
            library.copyOf(i) != null -> open(library.copyOf(i)!!, hit)
            else -> { onToast("Copying it to this phone to open it"); copyToPhone(i, open = true, page = page) }
        }
    }
    LaunchedEffect(startKey) {
        if (startKey == null) return@LaunchedEffect
        openKey = null; openPath = null; openPage = null
        library.byKey(startKey)?.let { open(it) }
        onStarted()
    }

    val picker = rememberFilePicker(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) library.describe(uri).let { (name, size) -> picked = Triple(uri, name, size) } }

    openKey?.let { key ->
        val item = library.byKey(key)
        if (item == null) LaunchedEffect(key) { openKey = null }
        else if (startKey == null) OpenItem(library, item, openPath ?: item.place.takeIf { it.isNotEmpty() && item.kind != "pdf" }, openPage ?: item.place.toIntOrNull(), onPlace = { openPath = it }, onPage = { openPage = it }, onToast = onToast) { openKey = null }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize().readyAmbientBackground(),
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = { SubPageTopBar("Library", onBack) }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 840.dp)) {
                TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
                    Tab(tab == 0, { tab = 0 }, text = { Text("My library") }, modifier = Modifier.testTag("library_tab_mine"))
                    Tab(tab == 1, { tab = 1 }, text = { Text("Get more") }, modifier = Modifier.testTag("library_tab_more"))
                }
                transfer?.let { t ->
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text((if (t.toHub) "Sending to the Hub: " else "Copying: ") + t.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        t.fraction?.let { f -> LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth()) } ?: LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                if (tab == 0) MyLibrary(
                    library, mine, hubItems, hubConnected, hubConnected && isOnline, act, ::open,
                    onAdd = { picker.launch(arrayOf("*/*")) }, onMore = { tab = 1 }, onCopy = ::copyAll, onSend = ::sendAll, onToast = onToast,
                    near = nearItems, onNear = { n, save ->
                        if (save) tryTo { library.saveFromNear(n) }
                        else if (n.about.map != null) onOpenNearMap(n)
                        else look = Look(n.about.title, { library.preview(n) }, near = true) { tryTo { library.saveFromNear(n) } }
                    }
                )
                else GetMore(library, mine, hubItems, hubConnected && isOnline, isOnline, act, ::large, onAdd = { picker.launch(arrayOf("*/*")) }, tryTo = ::tryTo, onLook = { look = it })
            }
        }
    }

    picked?.let { (uri, name, size) ->
        val zim = name.endsWith(".zim", true)
        fun add(inPlace: Boolean, send: Boolean = false) {
            picked = null
            act { library.import(uri, inPlace).let { if (send) library.send(listOf(it.id)); "Added “${it.title}”" + if (send) ". Sending it to the Hub" else "" } }
        }
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text("Add to the library") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name + (size?.let { " · ${fileSize(it)}" } ?: ""))
                    if (hubConnected) Text("Where should it be?", style = MaterialTheme.typography.labelLarge)
                    if (zim) Text("Ready can read a Kiwix archive where it is, on an SD card for example, without using more space. Keep the file there: if it is moved or deleted, Ready can no longer open it.", style = MaterialTheme.typography.bodySmall)
                    if (zim) Button(onClick = { add(true) }, modifier = Modifier.fillMaxWidth().testTag("library_in_place")) { Text("Read it where it is") }
                    if (hubConnected) {
                        val both: @Composable () -> Unit = { Text("This phone and the Hub") }
                        val go = { large(name, size) { add(false, send = true) } }
                        if (zim) OutlinedButton(onClick = go, modifier = Modifier.fillMaxWidth().testTag("library_add_both")) { both() } else Button(onClick = go, modifier = Modifier.fillMaxWidth().testTag("library_add_both")) { both() }
                    }
                    val copy: @Composable () -> Unit = { Text(if (hubConnected) "Only this phone" else "Copy it into Ready") }
                    if (zim || hubConnected) OutlinedButton(onClick = { add(false) }, modifier = Modifier.fillMaxWidth().testTag("library_add_phone")) { copy() } else Button(onClick = { add(false) }, modifier = Modifier.fillMaxWidth().testTag("library_add_phone")) { copy() }
                    if (hubConnected) OutlinedButton(enabled = isOnline, onClick = { picked = null; large(name, size) { act { library.upload(uri); "Sent to the Hub" } } }, modifier = Modifier.fillMaxWidth().testTag("library_add_hub")) { Text("Only the Hub") }
                }
            },
            confirmButton = { TextButton(onClick = { picked = null }) { Text("Cancel") } }
        )
    }
    look?.let { l -> key(l) { PreviewItem(l, onToast) { look = null } } }
    asked?.let { a ->
        AlertDialog(
            onDismissRequest = { asked = null }, title = { Text("Use mobile data?") },
            text = { Text("“${a.title}” is ${fileSize(a.size)} and this phone is on mobile data, or on a connection with a limit.") },
            confirmButton = { TextButton(onClick = { asked = null; a.go() }) { Text("Use mobile data") } },
            dismissButton = { TextButton(onClick = { asked = null }) { Text("Not now") } }
        )
    }
}

/** The right viewer for an item, over the whole page. */
@Composable
private fun OpenItem(library: PhoneLibrary, item: LibraryItem, path: String?, page: Int?, onPlace: (String) -> Unit, onPage: (Int) -> Unit, onToast: (String) -> Unit, onClose: () -> Unit) {
    var source by remember(item.key) { mutableStateOf<LibrarySource?>(null) }
    var file by remember(item.key) { mutableStateOf<File?>(null) }
    val ownViewer = item.kind == "pdf" || item.kind == "image"

    LaunchedEffect(item.key) {
        if (ownViewer) {
            if (library.fileOf(item).isFile) file = library.fileOf(item) else { onToast("The file is no longer on this phone. Delete the item and add it again."); onClose() }
        } else try { source = withContext(Dispatchers.IO) { library.source(item) } } catch (e: CancellationException) { throw e } catch (e: Exception) { onToast(e.message ?: "It can't be opened"); onClose() }
    }
    source?.let { s -> Pages(s, path, onPlace = { library.rememberPlace(item.key, it); onPlace(it) }, page = page, onToast = onToast, onClose = onClose) }
    file?.let { f -> HubFileViewerDialog(item.title, f, initialPage = page ?: 1, onPage = { library.rememberPlace(item.key, it.toString()); onPage(it) }, onDismiss = onClose) }
}

/** An archive, book or page in the reader, and the files in it with their own viewer. */
@Composable
private fun Pages(source: LibrarySource, path: String?, onPlace: (String) -> Unit, page: Int? = null, onToast: (String) -> Unit, footer: @Composable () -> Unit = {}, onClose: () -> Unit) {
    var file by remember(source) { mutableStateOf<Pair<String, File>?>(null) }
    var inner by remember(source) { mutableStateOf<LibrarySource?>(null) }
    val scope = rememberCoroutineScope()
    fun openDocument(from: LibrarySource, d: LibraryTarget.Document) {
        scope.launch {
            try {
                when {
                    "pdf" in d.mime -> file = d.title to withContext(Dispatchers.IO) { from.extract(d) }
                    "epub" in d.mime -> inner = withContext(Dispatchers.IO) { EpubSource(EpubBook(FileBytes.of(from.extract(d))), "", d.title, null) }
                    else -> onToast("Ready can't show that kind of file")
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { onToast(e.message ?: "It can't be opened") }
        }
    }

    if (inner == null) LibraryReader(source, path, onPlace = onPlace, onDocument = { openDocument(source, it) }, onToast = onToast, footer = footer, onClose = onClose)
    inner?.let { s -> LibraryReader(s, null, onPlace = {}, onDocument = {}, onToast = onToast, footer = footer, onClose = { inner = null }) }
    file?.let { (title, f) ->
        // The page of a file inside an archive found by a search is not known on the phone.
        HubFileViewerDialog(title, f, initialPage = page ?: 1, footer = footer) { file = null }
    }
}

/** An item of the web, before it is downloaded: in the same reader, with a way to get it. */
@Composable
private fun PreviewItem(look: Look, onToast: (String) -> Unit, onClose: () -> Unit) {
    var preview by remember { mutableStateOf<LibraryPreview?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try { preview = look.open() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message ?: "It can't be opened" }
    }
    DisposableEffect(Unit) { onDispose { preview?.close() } }
    val footer: @Composable () -> Unit = {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text((if (look.near) "On a phone nearby, not saved" else "Preview from the internet, not saved") + (preview?.let { " · ${fileSize(it.size)}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Button(onClick = { val title = preview?.title.orEmpty(); onClose(); look.get(title) }, modifier = Modifier.testTag("preview_get")) { Text("Get") }
        }
    }
    val p = preview
    when {
        p?.source != null -> Pages(p.source, null, onPlace = {}, onToast = onToast, footer = footer, onClose = onClose)
        p?.file != null -> HubFileViewerDialog(p.title, p.file, footer = footer, onDismiss = onClose)
        else -> AlertDialog(
            onDismissRequest = onClose, title = { Text(look.title) },
            text = {
                if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
                else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (look.near) "Opening it on the other phone. Over Bluetooth this can take a while." else "Opening it on its site. A large archive can take a few seconds.")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = onClose) { Text(if (error != null) "Close" else "Cancel") } }
        )
    }
}

private fun LibraryItem.about(): String = listOfNotNull(
    KIND_NAMES[look], size?.takeIf { it > 0 }?.let(::fileSize), docs?.let { "$it documents" } ?: pages?.takeIf { kind == "zim" && !isMap }?.let { "%,d pages".format(it) },
    author.takeIf { it.isNotBlank() && kind != "zim" }, category.takeIf { it.isNotBlank() }
).joinToString(" · ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MyLibrary(
    library: PhoneLibrary, mine: List<LibraryItem>, hubItems: List<LibraryItem>, hubConnected: Boolean, hubReady: Boolean, act: (suspend () -> String?) -> Unit,
    open: (LibraryItem, LibraryHit?) -> Unit, onAdd: () -> Unit, onMore: () -> Unit, onCopy: (List<LibraryItem>) -> Unit, onSend: (List<LibraryItem>) -> Unit, onToast: (String) -> Unit,
    near: List<NearItem>, onNear: (NearItem, save: Boolean) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<LibraryHit>?>(null) }
    var category by rememberSaveable { mutableStateOf("") }
    var where by rememberSaveable { mutableStateOf(Where.ALL) }
    var bySize by rememberSaveable { mutableStateOf(false) }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var ticked by remember { mutableStateOf(emptySet<String>()) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ShelfEntry?>(null) }
    var deleting by remember { mutableStateOf<Deleting?>(null) }
    val hubFree by library.hubFree.collectAsState()
    val all = remember(mine, hubItems, near, bySize) {
        ShelfEntry.of(mine, hubItems, near).sortedWith(if (bySize) compareByDescending { it.main.size ?: 0 } else compareBy({ !it.main.favorite }, { it.main.title.lowercase() }))
    }
    // Places only matter with a Hub: without one, everything is on this phone.
    val places = hubConnected || hubItems.isNotEmpty()
    // What only they have has its own part of the list.
    val onlyNear = remember(all, near) { val known = all.mapNotNull { it.near?.print }.toSet() + all.mapNotNull { it.phone?.near }; near.filter { it.print !in known } }
    val at = if (where == Where.NEAR) (if (near.isEmpty()) Where.ALL else where) else if (places) where else Where.ALL
    val categories = all.map { it.main.category }.filter { it.isNotBlank() }.distinct().sorted()
    val shown = all.filter { at.has(it) && (category.isEmpty() || it.main.category == category || category !in categories) }
    val chosen = shown.filter { it.key in ticked }
    fun leave() { selecting = false; ticked = emptySet() }
    val nearHere = if (at == Where.ALL || at == Where.NEAR) onlyNear.filter { category.isEmpty() || category !in categories || it.about.category == category } else emptyList()
    fun openEntry(e: ShelfEntry) = if (!e.here && e.near != null && !(hubReady && e.hub?.isReady == true)) onNear(e.near, false) else open(if (e.here) e.phone!! else e.hub?.takeIf { it.isReady } ?: e.main, null)

    BackHandler(selecting) { leave() }
    LaunchedEffect(query) {
        if (LibraryPages.words(query).isEmpty()) { hits = null; return@LaunchedEffect }
        delay(300)
        hits = try { library.search(query) } catch (e: CancellationException) { throw e } catch (e: Exception) { onToast(e.message ?: "The search failed"); emptyList() }
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting) SelectionBar(
            chosen, places, hubReady, onAll = { ticked = if (chosen.size == shown.size) emptySet() else shown.map { it.key }.toSet() }, onClose = ::leave,
            onSend = { onSend(it); leave() }, onCopy = { onCopy(it); leave() }, onDelete = { deleting = it }
        )
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f).fillMaxWidth().testTag("library_list")) {
            item(key = "search") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, leadingIcon = { Icon(Icons.Filled.Search, null) }, placeholder = { Text("Search titles and pages…") }, singleLine = true, modifier = Modifier.weight(1f).testTag("library_query"))
                    IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, "Add a file") }
                }
            }
            val found = hits
            if (found != null) {
                if (found.isEmpty()) item { Text("Nothing found.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (mine.any { it.kind == "zim" && it.docs == null && !it.isMap && it.fulltext != "ready" }) item(key = "titles_only") {
                    Text("Some archives are searched by title only. Open an archive's menu to make its text searchable.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(found) { h ->
                    ReadyCard(onClick = { library.byKey(h.key)?.let { open(it, h) } }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${KIND_ICONS[h.kind].orEmpty()} ${h.title}", style = MaterialTheme.typography.titleSmall)
                            if (!h.whole && h.itemTitle != h.title) Text(h.itemTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            if (h.snippet.isNotBlank()) Text(boldStars(h.snippet), style = MaterialTheme.typography.bodySmall)
                            if (h.key.startsWith("hub:")) HubBadge(hubReady)
                        }
                    }
                }
                return@LazyColumn
            }
            if (all.isEmpty()) item(key = "empty") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Books, guides and offline sites to read when there is no internet: a medical encyclopedia, repair guides, or your own PDFs and EPUBs. Manuals of your own equipment have their own page.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onMore) { Text("See suggestions") }
                        OutlinedButton(onClick = onAdd) { Text("Add a file") }
                    }
                }
            }
            if (all.isEmpty()) { nearShelf(onlyNear, onNear); return@LazyColumn }
            if (places || near.isNotEmpty()) item(key = "where") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Where.entries.filter { if (it == Where.NEAR) near.isNotEmpty() else places || it == Where.ALL }.forEach { w -> FilterChip(at == w, { where = w }, label = { Text("${w.label} · ${all.count(w.has) + if (w == Where.ALL || w == Where.NEAR) onlyNear.size else 0}") }, modifier = Modifier.testTag("library_where_${w.name}")) }
                }
            }
            if (categories.size > 1) item(key = "categories") {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(category.isEmpty() || category !in categories, { category = "" }, label = { Text("All categories") })
                    categories.forEach { c -> FilterChip(category == c, { category = c }, label = { Text(c) }) }
                }
            }
            item(key = "summary") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        // A file read where it is takes no space of Ready's.
                        val used = mine.filter { it.uri.isEmpty() }.sumOf { if (it.isReady) it.size ?: 0 else it.received }
                        Text("This phone: ${fileSize(used)} used · ${fileSize(library.dir.usableSpace)} free", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (places) Text(
                            "The Hub: ${fileSize(hubItems.sumOf { it.size ?: 0 })} used" + if (!hubReady) " · not in reach, as last seen" else hubFree?.let { " · ${fileSize(it)} free" }.orEmpty(),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { bySize = !bySize }) { Text(if (bySize) "Largest first" else "A to Z") }
                    if (!selecting) TextButton(onClick = { selecting = true }, modifier = Modifier.testTag("library_select")) { Text("Select") }
                }
            }
            if (shown.isEmpty() && nearHere.isEmpty()) item(key = "none") {
                Text(
                    when (at) {
                        Where.PHONE -> "Nothing is only on this phone: the Hub has all of it."
                        Where.HUB -> "Nothing is only on the Hub: this phone has all of it."
                        Where.BOTH -> "Nothing is on both yet. Send something to the Hub, or copy something from it."
                        Where.ALL, Where.NEAR -> "Nothing here."
                    }, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(shown, key = { it.key }) { e ->
                fun tick() { ticked = if (e.key in ticked) ticked - e.key else ticked + e.key }
                ItemCard(
                    library, e, places, hubReady, act, ticked = if (selecting) e.key in ticked else null, onOpen = { if (selecting) tick() else openEntry(e) },
                    onHold = { selecting = true; tick() }, onCopy = { onCopy(listOf(e.hub!!)) }, onSend = { onSend(listOf(e.phone!!)) }, onMore = { detail = e.key }
                )
            }
            if (!selecting) nearShelf(nearHere, onNear)
        }
    }

    detail?.let { key ->
        val e = all.firstOrNull { it.key == key }
        if (e == null) LaunchedEffect(key) { detail = null }
        else ItemSheet(
            library, e, places, hubReady, act, onOpen = { detail = null; openEntry(e) }, onCopy = { onCopy(listOf(e.hub!!)); detail = null }, onSend = { onSend(listOf(e.phone!!)); detail = null },
            onEdit = { detail = null; editing = e }, onDelete = { phone, hub -> detail = null; deleting = Deleting(listOf(e), phone, hub) }, onDismiss = { detail = null }
        )
    }
    editing?.let { e ->
        val i = e.main
        var title by remember(e) { mutableStateOf(i.title) }
        var cat by remember(e) { mutableStateOf(i.category) }
        var both by remember(e) { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { editing = null }, title = { Text("Rename or change category") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth().testTag("library_name"))
                    OutlinedTextField(cat, { cat = it }, label = { Text("Category") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (LibrarySuggestions.CATEGORIES + categories).distinct().forEach { c -> FilterChip(cat == c, { cat = c }, label = { Text(c) }) } }
                    if (e.phone != null && e.hub != null) {
                        if (hubReady) Row(Modifier.fillMaxWidth().clickable { both = !both }, verticalAlignment = Alignment.CenterVertically) { Checkbox(both, { both = it }); Text("Change it on the Hub too") }
                        else Text("The Hub is not in reach: this changes it on this phone only.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    editing = null
                    e.phone?.let { library.update(it.id, title, cat) }
                    e.hub?.takeIf { hubReady && (e.phone == null || both) }?.let { h -> act { library.hubUpdate(h.id, JSONObject().put("title", title.trim()).put("category", cat.trim())); null } }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
    deleting?.let { d ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(if (d.phone && d.hub) "Delete from this phone and the Hub?" else if (d.hub) "Delete from the Hub?" else "Remove from this phone?") },
            text = { Text(consequences(d, hubReady)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    leave()
                    val hub = if (d.hub) d.entries.mapNotNull { it.hub?.id } else emptyList()
                    val phone = if (d.phone) d.entries.mapNotNull { it.phone?.id } else emptyList()
                    // The Hub first: if it refuses, the copy on this phone is still there.
                    if (hub.isEmpty()) phone.forEach(library::delete) else act { hub.forEach { library.hubDelete(it) }; phone.forEach(library::delete); null }
                }, modifier = Modifier.testTag("library_delete")) { Text(if (d.hub) "Delete" else "Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

/** Books, guides and maps that only phones nearby have. */
private fun LazyListScope.nearShelf(items: List<NearItem>, onItem: (NearItem, save: Boolean) -> Unit) {
    if (items.isEmpty()) return
    item(key = "near") {
        Column(Modifier.padding(top = 8.dp)) {
            Text("On phones nearby", style = MaterialTheme.typography.titleMedium)
            Text("Open them there, or copy them to this phone to keep them. No internet needed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    items(items, key = { "near" + it.print }) { n ->
        ReadyCard(onClick = { onItem(n, false) }, modifier = Modifier.fillMaxWidth().testTag("library_near_${n.print}")) {
            Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${KIND_ICONS[n.about.look].orEmpty()} ${n.about.title}", style = MaterialTheme.typography.titleSmall)
                    Text(n.about.about() + if (n.phones.size > 1) " · ${n.phones.size} phones" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { onItem(n, true) }, modifier = Modifier.testTag("library_near_save_${n.print}")) { Icon(Icons.Filled.Download, "Copy ${n.about.title} to this phone") }
            }
        }
    }
}

/** What deleting does, and what is left afterwards. */
private fun consequences(d: Deleting, hubReady: Boolean): String {
    val one = d.entries.singleOrNull()
    val what = one?.let { "“${it.main.title}”" } ?: "${d.entries.size} items"
    val parts = ArrayList<String>()
    if (d.hub) {
        parts += "$what ${if (one != null) "is" else "are"} deleted for everyone who uses the Hub."
        val left = d.entries.count { it.here }
        parts += when {
            d.phone -> "Nothing is left on this phone either. This can't be undone."
            left == d.entries.size -> "This phone keeps its own copy."
            left == 0 -> "There is no copy on this phone, so this can't be undone."
            else -> "This phone has a copy of $left of them. The others are gone for good."
        }
    } else {
        val stays = d.entries.count { it.phone?.uri?.isNotEmpty() == true }
        val lost = d.entries.count { !it.onHub && it.phone?.uri.isNullOrEmpty() }
        parts += "$what ${if (one != null) "leaves" else "leave"} this phone."
        if (lost < d.entries.size - stays) parts += (if (one != null) "The Hub keeps it" else "The Hub keeps what it has") + (if (hubReady) "" else ", as far as this phone knows: it is not in reach now") + ", and you can copy it back later."
        if (stays > 0) parts += if (one != null) "The file itself stays where it is." else "Files read from where they are stay there."
        if (lost > 0) parts += if (one != null) "It is nowhere else in Ready, so this can't be undone." else "$lost of them ${if (lost == 1) "is" else "are"} nowhere else in Ready. This can't be undone."
    }
    return parts.joinToString(" ")
}

@Composable
private fun PhoneBadge(modifier: Modifier = Modifier) = ReadyBadge("On this phone", ReadyTone.GREEN, Icons.Filled.PhoneAndroid, modifier)

@Composable
private fun HubBadge(hubReady: Boolean, modifier: Modifier = Modifier) = ReadyBadge(if (hubReady) "On the Hub" else "On the Hub · not in reach", ReadyTone.BLUE, Icons.Filled.Dns, modifier)

@Composable
private fun NearBadge(near: NearItem, modifier: Modifier = Modifier) = ReadyBadge(if (near.phones.size > 1) "On ${near.phones.size} phones nearby" else "On a phone nearby", ReadyTone.ACCENT, Icons.Filled.Devices, modifier)

/** What a download says of where it comes from. */
internal fun comingFrom(i: LibraryItem, from: PhoneLibrary.From?): String {
    val own = if (i.hubId != null) "the Hub" else "the internet"
    val phones = from?.takeIf { it.id == i.id }?.phones ?: 0
    val near = if (phones == 1) "a phone nearby" else "$phones phones nearby"
    return if (phones == 0) (if (i.hubId != null) "Copying from the Hub" else "Downloading") else if (from!!.own) "Copying from $own and $near" else "Copying from $near"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SelectionBar(
    chosen: List<ShelfEntry>, places: Boolean, hubReady: Boolean, onAll: () -> Unit, onClose: () -> Unit,
    onSend: (List<LibraryItem>) -> Unit, onCopy: (List<LibraryItem>) -> Unit, onDelete: (Deleting) -> Unit
) {
    val send = chosen.filter { it.canSend }
    val copy = chosen.filter { it.canCopy }
    val here = chosen.filter { it.phone != null }
    val there = chosen.filter { it.onHub }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().testTag("library_selection")) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Stop selecting") }
                Text(if (chosen.isEmpty()) "Tap items to select them" else "${chosen.size} selected · ${fileSize(chosen.sumOf { it.main.size ?: 0 })}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onAll) { Text("All") }
            }
            if (chosen.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (places && send.isNotEmpty()) TextButton(onClick = { onSend(send.map { it.phone!! }) }, modifier = Modifier.testTag("selection_send")) { Text("Send to the Hub (${send.size})") }
                if (copy.isNotEmpty()) TextButton(onClick = { onCopy(copy.map { it.hub!! }) }, modifier = Modifier.testTag("selection_copy")) { Text("Copy to this phone (${copy.size})") }
                if (here.isNotEmpty()) TextButton(onClick = { onDelete(Deleting(here, phone = true, hub = false)) }, modifier = Modifier.testTag("selection_remove")) { Text("Remove from this phone (${here.size})", color = MaterialTheme.colorScheme.error) }
                if (there.isNotEmpty() && hubReady) TextButton(onClick = { onDelete(Deleting(there, phone = false, hub = true)) }) { Text("Delete from the Hub (${there.size})", color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

private fun part(done: Long, total: Long) = if (total > 0) " · ${fileSize(done)} of ${fileSize(total)}" else if (done > 0) " · ${fileSize(done)}" else ""

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ItemCard(
    library: PhoneLibrary, e: ShelfEntry, places: Boolean, hubReady: Boolean, act: (suspend () -> String?) -> Unit, ticked: Boolean?,
    onOpen: () -> Unit, onHold: () -> Unit, onCopy: () -> Unit, onSend: () -> Unit, onMore: () -> Unit
) {
    val i = e.main
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("library_${i.key}"), borderColor = if (ticked == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant) {
        Column(Modifier.combinedClickable(onClick = onOpen, onLongClick = onHold, onLongClickLabel = "Select").padding(start = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (ticked != null) Checkbox(ticked, { onOpen() }) else Text(KIND_ICONS[i.look] ?: "⬇️", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (i.favorite) { Icon(Icons.Filled.Star, "Favourite", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                        Text(i.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(i.about(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (ticked == null) IconButton(onClick = onMore, modifier = Modifier.testTag("library_menu_${i.key}")) { Icon(Icons.Filled.MoreVert, "More for ${i.title}") } else Spacer(Modifier.width(12.dp))
            }
            // Where it is, and the way to the place where it is missing.
            if (places || e.near != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val middle = Modifier.align(Alignment.CenterVertically)
                if (e.here) PhoneBadge(middle)
                if (e.onHub) HubBadge(hubReady, middle)
                if (e.near != null) NearBadge(e.near, middle)
                if (i.uri.isNotEmpty()) ReadyBadge("Read from where it is", ReadyTone.NEUTRAL, modifier = middle)
                if (ticked == null && e.canSend && e.phone?.send != LibraryItem.ERROR) SmallAction("Send to the Hub", Icons.Filled.Upload, "library_send_${i.key}", onSend)
                if (ticked == null && e.canCopy) SmallAction("Copy to this phone", Icons.Filled.Download, "library_copy_${i.key}", onCopy)
            } else if (i.uri.isNotEmpty()) ReadyBadge("Read from where it is", ReadyTone.NEUTRAL)
            if (e.phone != null && e.hub == null && e.phone.send.isNotEmpty()) {
                val p = e.phone
                val failed = p.send == LibraryItem.ERROR
                val total = p.size ?: 0
                Text(
                    if (failed) "Not sent to the Hub: ${p.sendError}" else if (p.send == LibraryItem.QUEUED) p.sendError.ifEmpty { "Waiting to be sent" } else "Sending to the Hub" + part(p.sent, total),
                    style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                if (!failed && total > 0) LinearProgressIndicator(progress = { (p.sent.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
                Row {
                    if (failed) TextButton(onClick = onSend) { Text("Try again") }
                    TextButton(onClick = { library.stopSending(p.id) }) { Text(if (failed) "Dismiss" else "Stop") }
                }
            }
            if (i.downloading || i.status == LibraryItem.PAUSED || i.status == LibraryItem.ERROR) {
                val total = i.size ?: 0
                val from by library.from.collectAsState()
                val doing = if (i.onHub) "The Hub is downloading it" else comingFrom(i, from)
                Text(
                    when (i.status) {
                        LibraryItem.QUEUED -> i.error.ifEmpty { if (i.hubId != null) "Waiting to be copied" else "Waiting to download" } + part(i.received, total)
                        LibraryItem.PAUSED -> "Paused" + part(i.received, total)
                        LibraryItem.ERROR -> i.error.ifEmpty { "The download failed" }
                        else -> doing + part(i.received, total)
                    },
                    style = MaterialTheme.typography.bodySmall, color = if (i.status == LibraryItem.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                if (total > 0 && i.status != LibraryItem.ERROR) LinearProgressIndicator(progress = { (i.received.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
                if (!i.onHub || hubReady) {
                    fun change(what: String) { if (i.onHub) act { library.hubAction(i.id, what); null } else if (what == "pause") library.pause(i.id) else library.resume(i.id) }
                    if (i.downloading) TextButton(onClick = { change("pause") }) { Text("Pause") } else TextButton(onClick = { change("resume") }) { Text(if (i.status == LibraryItem.ERROR) "Try again" else "Resume") }
                }
            } else if (i.fulltext in PhoneLibrary.UNREAD || i.fulltext == "indexing") {
                Text("Making its text searchable" + (i.progress?.let { " · ${(it * 100).toInt()}%" } ?: "…"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (!i.onHub && i.fulltext in NOT_SEARCHABLE) {
                Text(NOT_SEARCHABLE.getValue(i.fulltext), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (i.error.isNotEmpty()) Text(i.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SmallAction(text: String, icon: ImageVector, tag: String, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.height(32.dp).testTag(tag)) {
        Icon(icon, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(text, style = MaterialTheme.typography.labelMedium)
    }

/** All about one item: where it is, with what can be done in each place, and its other actions. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemSheet(
    library: PhoneLibrary, e: ShelfEntry, places: Boolean, hubReady: Boolean, act: (suspend () -> String?) -> Unit, onOpen: () -> Unit, onCopy: () -> Unit, onSend: () -> Unit,
    onEdit: () -> Unit, onDelete: (phone: Boolean, hub: Boolean) -> Unit, onDismiss: () -> Unit
) {
    val i = e.main
    val p = e.phone
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("library_sheet"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(i.title, style = MaterialTheme.typography.titleLarge)
            Text(i.about(), style = MaterialTheme.typography.bodySmall, color = muted)
            if (i.description.isNotBlank()) Text(i.description, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (e.here || e.hub?.isReady == true) Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open") }

            Place(
                "This phone", Icons.Filled.PhoneAndroid, e.here,
                when {
                    p == null -> if (e.near != null) "Not here: it is read from the Hub or a phone nearby" else "Not here: it can't be read without the Hub"
                    !p.isReady -> if (p.downloading) "On its way" + part(p.received, p.size ?: 0) else if (p.status == LibraryItem.PAUSED) "Paused" + part(p.received, p.size ?: 0) else p.error.ifEmpty { "The download failed" }
                    p.uri.isNotEmpty() -> "Read from where its file is, without using more space"
                    else -> "Saved, works offline" + (p.size?.let { " · ${fileSize(it)}" } ?: "")
                }
            ) {
                if (e.canCopy) TextButton(onClick = onCopy, modifier = Modifier.testTag("sheet_copy")) { Text("Copy to this phone") }
                if (p != null) TextButton(onClick = { onDelete(true, false) }, modifier = Modifier.testTag("sheet_remove")) { Text("Remove from this phone", color = MaterialTheme.colorScheme.error) }
            }
            if (places) Place(
                "The Hub", Icons.Filled.Dns, e.onHub,
                when {
                    e.hub != null -> if (!hubReady) "Saved, as last seen. The Hub is not in reach now" else if (e.hub.isReady) "Saved, for everyone who uses the Hub" else if (e.hub.downloading) "The Hub is downloading it" else "Not complete there"
                    p?.sending == true -> p.sendError.ifEmpty { "On its way" + part(p.sent, p.size ?: 0) }
                    p?.send == LibraryItem.ERROR -> "Not sent: ${p.sendError}"
                    p?.isReady != true -> "Not there. It can be sent once it is complete on this phone"
                    else -> "Not there: only this phone has it"
                }
            ) {
                if (e.canSend) TextButton(onClick = onSend, modifier = Modifier.testTag("sheet_send")) { Text("Send to the Hub") }
                if (p?.sending == true) TextButton(onClick = { library.stopSending(p.id) }) { Text("Stop sending") }
                if (e.onHub) TextButton(enabled = hubReady, onClick = { onDelete(false, true) }, modifier = Modifier.testTag("sheet_delete_hub")) { Text("Delete from the Hub", color = if (hubReady) MaterialTheme.colorScheme.error else Color.Unspecified) }
            }
            e.near?.let { n -> Place(if (n.phones.size > 1) "${n.phones.size} phones nearby" else "A phone nearby", Icons.Filled.Devices, true, "Saved there. A copy to this phone also comes from there, without internet") {} }

            HorizontalDivider()
            val change = p != null || hubReady
            Action(if (i.favorite) "Remove from favourites" else "Add to favourites", Icons.Filled.Star, change) {
                if (p != null) library.toggleFavorite(p.id) else act { library.hubUpdate(i.id, JSONObject().put("favorite", !i.favorite)); null }
                onDismiss()
            }
            Action("Rename or change category", Icons.Filled.Edit, change, "sheet_edit", onEdit)
            if (p != null && p.kind == "zim" && p.docs == null && !p.isMap && p.isReady) {
                if (p.fulltext == "off") Action("Make its text searchable", Icons.Filled.Search) { library.setFullText(p.id, true); onDismiss() }
                if (p.fulltext == "ready") Action("Search titles only (frees space)", Icons.Filled.Search) { library.setFullText(p.id, false); onDismiss() }
            }
            if (p != null && e.onHub && hubReady) Action("Delete from both", Icons.Filled.Delete, tag = "sheet_delete_both") { onDelete(true, true) }
            if (!change) Text("Connect to the Hub to change this.", style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Place(name: String, icon: ImageVector, there: Boolean, state: String, actions: @Composable () -> Unit) {
    ReadyCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = if (there) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleSmall)
                    Text(state, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (there) Icon(Icons.Filled.CheckCircle, "It is here", tint = MaterialTheme.colorScheme.primary)
            }
            FlowRow(Modifier.padding(start = 24.dp).heightIn(min = 12.dp)) { actions() }
        }
    }
}

@Composable
private fun Action(text: String, icon: ImageVector, enabled: Boolean = true, tag: String = "", onClick: () -> Unit) {
    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 10.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = color); Spacer(Modifier.width(16.dp)); Text(text, color = color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GetMore(
    library: PhoneLibrary, mine: List<LibraryItem>, hubItems: List<LibraryItem>, hubReady: Boolean, isOnline: Boolean, act: (suspend () -> String?) -> Unit,
    large: (String, Long?, () -> Unit) -> Unit, onAdd: () -> Unit, tryTo: (() -> Unit) -> Unit, onLook: (Look) -> Unit
) {
    var toHub by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var searched by remember { mutableStateOf<Pair<String, List<KiwixArchive>>?>(null) }
    var total by remember { mutableIntStateOf(0) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val hub = toHub && hubReady
    val shelf = if (hub) hubItems else mine
    fun has(title: String) = shelf.any { it.title == title && it.status != LibraryItem.ERROR }
    /** Said of something the other place has already. */
    fun elsewhere(title: String): String? = if (!hub && hubItems.any { it.title == title && it.isReady }) "Already on the Hub: you can copy it from My library" else if (hub && mine.any { it.title == title && it.isReady }) "Already on this phone: you can send it from My library" else null

    fun search(more: Boolean) {
        val q = query.trim()
        searching = true
        scope.launch {
            try {
                val before = searched?.takeIf { more && it.first == q }?.second.orEmpty()
                val (n, found) = library.kiwix(q, start = before.size)
                total = n; searched = q to (before + found).distinctBy { it.url }; error = null
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message } finally { searching = false }
        }
    }
    fun get(s: LibrarySuggestion) {
        val size = s.mb?.let { it * 1_000_000L }
        fun go() { busy = s.key; act { try { if (hub) library.hubDownload(s) else library.download(s); null } finally { busy = null } } }
        if (hub) go() else large(s.title, size, ::go)
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize().testTag("library_more_list")) {
        item(key = "where") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isOnline) Text("You're offline. Downloads need the internet; files already on this phone can be added.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (hubReady) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Save to", style = MaterialTheme.typography.labelLarge)
                    FilterChip(!hub, { toHub = false }, label = { Text("This phone") })
                    FilterChip(hub, { toHub = true }, label = { Text("The Hub") })
                }
                OutlinedButton(onClick = onAdd) { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Add a file from this phone") }
                OutlinedTextField(address, { address = it }, label = { Text("Web address of a PDF, EPUB, .zim or map file") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (address.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val a = address.trim()
                    fun download(title: String = "") {
                        if (hub) act { library.hubDownload(a, title); "The Hub is downloading it" } else tryTo { library.download(a, title) }
                        address = ""
                    }
                    Button(enabled = isOnline || !hub && library.near?.around?.value?.isNotEmpty() == true, onClick = { download() }) { Text("Download") }
                    OutlinedButton(enabled = isOnline, onClick = { onLook(Look("Preview", { library.preview(a) }) { download(it) }) }, modifier = Modifier.testTag("library_preview_address")) { Text("Preview") }
                }
            }
        }
        item(key = "kiwix") {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Kiwix catalogue", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Text("Thousands of offline sites: Wikipedia in every language, medicine, repair, schoolbooks. Free, from the Kiwix project.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(query, { query = it }, placeholder = { Text("wikipedia, medicine, gardening…") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { search(false) }, enabled = isOnline && query.isNotBlank() && !searching) { Text(if (searching) "…" else "Search") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                searched?.let { if (it.second.isEmpty()) Text("Nothing found for “${it.first}”.", style = MaterialTheme.typography.bodySmall) }
            }
        }
        items(searched?.second.orEmpty(), key = { "k" + it.url }) { a ->
            fun get() {
                if (hub) act { library.hubDownload(a, ""); "The Hub is downloading it" }
                else large(a.title, a.size) { tryTo { library.download(a.url, a.title, "", a.about, a.lang, a.size) } }
            }
            Offer("🌐", a.title, a.about, listOfNotNull(a.lang.takeIf { it.isNotEmpty() }, a.flavour.takeIf { it.isNotEmpty() }, a.size?.let(::fileSize), a.articles?.let { "%,d articles".format(it) }, a.updated).joinToString(" · "), if (has(a.title) && shelf.any { it.sourceUrl == a.url }) (if (hub) "On the Hub" else "On this phone") else null, elsewhere(a.title), isOnline, onLook = { onLook(Look(a.title, { library.preview(a.url, a.title) }) { get() }) }, onGet = ::get)
        }
        if ((searched?.second?.size ?: total) < total) item { TextButton(onClick = { search(true) }, enabled = !searching) { Text("Show more of $total") } }
        LibrarySuggestions.ALL.groupBy { it.category }.forEach { (category, list) ->
            item(key = "c$category") { Text(category, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            items(list, key = { "s" + it.key }) { s -> Offer(s.icon, s.title, s.about, s.mb?.let { fileSize(it * 1_000_000L) }.orEmpty(), if (has(s.title)) (if (hub) "On the Hub" else "On this phone") else null, elsewhere(s.title), isOnline && busy != s.key, onLook = { onLook(Look(s.title, { library.preview(s) }) { get(s) }) }) { get(s) } }
        }
    }
}

@Composable
private fun Offer(icon: String, title: String, about: String, details: String, have: String?, elsewhere: String?, enabled: Boolean, onLook: () -> Unit, onGet: () -> Unit) {
    ReadyCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(icon, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(details, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (have == null && elsewhere != null) Text(elsewhere, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(8.dp))
            if (have != null) ReadyBadge(have, ReadyTone.GREEN) else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                OutlinedButton(onClick = onGet, enabled = enabled) { Text("Get") }
                TextButton(onClick = onLook, enabled = enabled, modifier = Modifier.semantics { contentDescription = "Preview $title" }) { Text("Preview") }
            }
        }
    }
}
