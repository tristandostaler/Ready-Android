package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

private val KIND_ICONS = mapOf("zim" to "🌐", "pdf" to "📄", "epub" to "📖", "text" to "📝", "html" to "📃", "image" to "🖼️", "media" to "🎬", "map" to "🗺️")
/** Why the pages of a PDF can't be searched. */
internal val NOT_SEARCHABLE = mapOf(
    "scan" to "A scan: you can read it, but not search inside",
    "locked" to "Protected by a password: its text can't be searched",
    "failed" to "Its text could not be read, so it can't be searched"
)
private val KIND_NAMES = mapOf("zim" to "Kiwix archive", "pdf" to "PDF", "epub" to "Book", "text" to "Text", "html" to "Web page", "image" to "Picture", "media" to "Audio or video", "map" to "Map")
private val LibraryItem.look: String get() = if (isMap) "map" else kind

/** A download that waits for a yes, because it is large and the phone is on mobile data. */
private class Asked(val title: String, val size: Long, val go: () -> Unit)

/** Something of the web to look inside before downloading it, and how to download it from there. */
private class Look(val title: String, val open: suspend () -> LibraryPreview, val get: (title: String) -> Unit)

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
    onOpenMap: (LibraryItem, place: LibraryHit?) -> Boolean = { _, _ -> false }
) {
    val mine by library.items.collectAsState()
    val hubItems by library.hubItems.collectAsState()
    val transfer by library.transfer.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    var openKey by rememberSaveable { mutableStateOf<String?>(null) }
    var openPath by rememberSaveable { mutableStateOf<String?>(null) }
    var openPage by rememberSaveable { mutableStateOf<Int?>(null) }
    var openWhenReady by rememberSaveable { mutableStateOf<Long?>(null) }
    var picked by remember { mutableStateOf<Triple<Uri, String, Long?>?>(null) }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var look by remember { mutableStateOf<Look?>(null) }

    LaunchedEffect(hubConnected, isOnline) { if (hubConnected && isOnline) runCatching { library.refreshHub() } }
    LaunchedEffect(startKey) {
        if (startKey == null) return@LaunchedEffect
        openPath = null; openPage = null
        val i = library.byKey(startKey)
        openKey = startKey.takeUnless { i != null && i.isMap && i.isReady && onOpenMap(i, null) }
        onStarted()
    }
    // A download on the Hub, or a new item being read there, changes without a word to the phone.
    val hubBusy = hubItems.any { it.downloading || it.status == "indexing" || it.fulltext == "queued" || it.fulltext == "indexing" }
    LaunchedEffect(hubBusy, isOnline) { while (hubBusy && isOnline) { delay(3000); runCatching { library.refreshHub() } } }
    LaunchedEffect(isOnline) { if (isOnline) library.start() }
    LaunchedEffect(mine, openWhenReady) {
        val i = openWhenReady?.let(library::item)
        if (openWhenReady != null && (i == null || i.status == LibraryItem.ERROR)) openWhenReady = null
        else if (i != null && i.isReady) { openWhenReady = null; if (openKey == null && !(i.isMap && onOpenMap(i, null))) { openKey = i.key; openPath = null; openPage = null } }
    }
    KeepScreenOn(transfer != null || mine.any { it.downloading })

    fun large(title: String, size: Long?, go: () -> Unit) {
        if ((size ?: 0) > 50_000_000 && onMobileData()) asked = Asked(title, size!!, go) else go()
    }
    fun tryTo(action: () -> Unit) { try { action() } catch (e: Exception) { onToast(e.message ?: "That did not work") } }
    fun copyToPhone(i: LibraryItem, open: Boolean) = large(i.title, i.size) { tryTo { val c = library.saveFromHub(i); if (open) openWhenReady = c.id } }

    fun open(i: LibraryItem, hit: LibraryHit? = null) {
        val path = hit?.path; val page = hit?.page
        when {
            !i.isReady -> onToast(if (i.downloading) "Still downloading" else i.error.ifEmpty { "Not downloaded yet" })
            // A page found in a PDF that is also a map is something to read.
            i.isMap && page == null && onOpenMap(library.copyOf(i) ?: i, hit?.takeIf { it.at != null }) -> {}
            !i.onHub || i.kind in setOf("zim", "epub", "html") -> { openPath = path; openPage = page; openKey = i.key }
            // Files with their own viewer are read from the phone.
            library.copyOf(i) != null -> open(library.copyOf(i)!!, hit)
            else -> { onToast("Copying it to this phone to open it"); copyToPhone(i, open = true) }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) library.describe(uri).let { (name, size) -> picked = Triple(uri, name, size) } }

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
                    library, mine, hubItems.filter { library.copyOf(it) == null }, hubConnected && isOnline, act, ::open,
                    onAdd = { picker.launch(arrayOf("*/*")) }, onMore = { tab = 1 }, onCopy = { copyToPhone(it, open = false) }, onToast = onToast
                )
                else GetMore(library, mine, hubItems, hubConnected && isOnline, isOnline, act, ::large, onAdd = { picker.launch(arrayOf("*/*")) }, tryTo = ::tryTo, onLook = { look = it })
            }
        }
    }

    picked?.let { (uri, name, size) ->
        val zim = name.endsWith(".zim", true)
        fun add(inPlace: Boolean) { picked = null; act { library.import(uri, inPlace).let { "Added “${it.title}”" } } }
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text("Add to the library") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name + (size?.let { " · ${fileSize(it)}" } ?: ""))
                    if (zim) Text("Ready can read a Kiwix archive where it is, on an SD card for example, without using more space. Keep the file there: if it is moved or deleted, Ready can no longer open it.", style = MaterialTheme.typography.bodySmall)
                    if (zim) Button(onClick = { add(true) }, modifier = Modifier.fillMaxWidth().testTag("library_in_place")) { Text("Read it where it is") }
                    val copy: @Composable () -> Unit = { Text("Copy it into Ready") }
                    if (zim) OutlinedButton(onClick = { add(false) }, modifier = Modifier.fillMaxWidth()) { copy() } else Button(onClick = { add(false) }, modifier = Modifier.fillMaxWidth()) { copy() }
                    if (hubConnected && isOnline) OutlinedButton(onClick = { picked = null; large(name, size) { act { library.upload(uri); "Sent to the Hub" } } }, modifier = Modifier.fillMaxWidth()) { Text("Send it to the Hub") }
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
            Text("Preview from the internet, not saved" + (preview?.let { " · ${fileSize(it.size)}" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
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
                    Text("Opening it on its site. A large archive can take a few seconds.")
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
    library: PhoneLibrary, mine: List<LibraryItem>, onHub: List<LibraryItem>, hubReady: Boolean, act: (suspend () -> String?) -> Unit,
    open: (LibraryItem, LibraryHit?) -> Unit, onAdd: () -> Unit, onMore: () -> Unit, onCopy: (LibraryItem) -> Unit, onToast: (String) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<LibraryHit>?>(null) }
    var category by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<LibraryItem?>(null) }
    var deleting by remember { mutableStateOf<LibraryItem?>(null) }
    val all = (mine + onHub).sortedWith(compareBy({ !it.favorite }, { it.title.lowercase() }))
    val categories = all.map { it.category }.filter { it.isNotBlank() }.distinct().sorted()
    val shown = all.filter { category.isEmpty() || it.category == category || category !in categories }

    LaunchedEffect(query) {
        if (LibraryPages.words(query).isEmpty()) { hits = null; return@LaunchedEffect }
        delay(300)
        hits = try { library.search(query) } catch (e: CancellationException) { throw e } catch (e: Exception) { onToast(e.message ?: "The search failed"); emptyList() }
    }

    LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize().testTag("library_list")) {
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
                    Column(Modifier.padding(12.dp)) {
                        Text("${KIND_ICONS[h.kind].orEmpty()} ${h.title}", style = MaterialTheme.typography.titleSmall)
                        if (!h.whole && h.itemTitle != h.title) Text(h.itemTitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        if (h.snippet.isNotBlank()) Text(boldStars(h.snippet), style = MaterialTheme.typography.bodySmall)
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
        if (categories.size > 1) item(key = "categories") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(category.isEmpty() || category !in categories, { category = "" }, label = { Text("All") })
                categories.forEach { c -> FilterChip(category == c, { category = c }, label = { Text(c) }) }
            }
        }
        items(shown, key = { it.key }) { i ->
            ItemCard(library, i, hubReady, act, onOpen = { open(i, null) }, onCopy = { onCopy(i) }, onEdit = { editing = i }, onDelete = { deleting = i })
        }
    }

    editing?.let { i ->
        var title by remember(i) { mutableStateOf(i.title) }
        var cat by remember(i) { mutableStateOf(i.category) }
        AlertDialog(
            onDismissRequest = { editing = null }, title = { Text("Edit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(cat, { cat = it }, label = { Text("Category") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { (LibrarySuggestions.CATEGORIES + categories).distinct().forEach { c -> FilterChip(cat == c, { cat = c }, label = { Text(c) }) } }
                }
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = {
                    editing = null
                    if (i.onHub) act { library.hubUpdate(i.id, JSONObject().put("title", title.trim()).put("category", cat.trim())); null } else library.update(i.id, title, cat)
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } }
        )
    }
    deleting?.let { i ->
        AlertDialog(
            onDismissRequest = { deleting = null }, title = { Text(if (i.onHub) "Delete from the Hub?" else "Delete from this phone?") },
            text = {
                Text(
                    when {
                        i.onHub -> "“${i.title}” is deleted for everyone who uses the Hub. This can't be undone."
                        i.uri.isNotEmpty() -> "“${i.title}” leaves the library. The file itself stays where it is."
                        i.hubId != null -> "“${i.title}” is deleted from this phone. The Hub keeps it."
                        else -> "“${i.title}” is deleted from this phone. This can't be undone."
                    }
                )
            },
            confirmButton = { TextButton(onClick = { deleting = null; if (i.onHub) act { library.hubDelete(i.id); null } else library.delete(i.id) }, modifier = Modifier.testTag("library_delete")) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ItemCard(library: PhoneLibrary, i: LibraryItem, hubReady: Boolean, act: (suspend () -> String?) -> Unit, onOpen: () -> Unit, onCopy: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("library_${i.key}")) {
        Column(Modifier.clickable(onClick = onOpen).padding(start = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(KIND_ICONS[i.look] ?: "⬇️", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (i.favorite) { Icon(Icons.Filled.Star, "Favourite", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                        Text(i.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(i.about(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    IconButton(onClick = { menu = true }, modifier = Modifier.testTag("library_menu_${i.key}")) { Icon(Icons.Filled.MoreVert, "More for ${i.title}") }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun entry(text: String, action: () -> Unit) = DropdownMenuItem(text = { Text(text) }, onClick = { menu = false; action() })
                        val archive = i.kind == "zim" && i.docs == null && !i.isMap && i.isReady
                        val searchable = i.fulltext == "ready"
                        if (i.onHub) {
                            if (hubReady) {
                                if (i.isReady && i.kind !in setOf("mbtiles", "pmtiles")) entry("Copy to this phone", onCopy)
                                entry(if (i.favorite) "Remove from favourites" else "Add to favourites") { act { library.hubUpdate(i.id, JSONObject().put("favorite", !i.favorite)); null } }
                                entry("Edit", onEdit)
                                entry("Delete from the Hub", onDelete)
                            } else DropdownMenuItem(text = { Text("Connect to the Hub to change this") }, enabled = false, onClick = {})
                        } else {
                            entry(if (i.favorite) "Remove from favourites" else "Add to favourites") { library.toggleFavorite(i.id) }
                            entry("Edit", onEdit)
                            if (archive && !searchable && i.fulltext == "off") entry("Make its text searchable") { library.setFullText(i.id, true) }
                            if (archive && searchable) entry("Search titles only (frees space)") { library.setFullText(i.id, false) }
                            if (i.isReady && i.kind.isNotEmpty() && i.hubId == null && hubReady) entry("Send to the Hub") { act { library.sendToHub(i.id); "Sent to the Hub" } }
                            entry("Delete", onDelete)
                        }
                    }
                }
            }
            if (i.onHub) ReadyBadge(if (hubReady) "On the Hub" else "On the Hub · not in reach", ReadyTone.BLUE)
            if (i.uri.isNotEmpty()) ReadyBadge("Read from where it is", ReadyTone.NEUTRAL)
            if (i.downloading || i.status == LibraryItem.PAUSED || i.status == LibraryItem.ERROR) {
                val total = i.size ?: 0
                val part = if (total > 0) " · ${fileSize(i.received)} of ${fileSize(total)}" else if (i.received > 0) " · ${fileSize(i.received)}" else ""
                Text(
                    when (i.status) {
                        LibraryItem.QUEUED -> i.error.ifEmpty { "Waiting to download" } + part
                        LibraryItem.PAUSED -> "Paused$part"
                        LibraryItem.ERROR -> i.error.ifEmpty { "The download failed" }
                        else -> "Downloading$part"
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
                OutlinedTextField(address, { address = it }, label = { Text("Web address of a PDF, EPUB or .zim file") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (address.isNotBlank()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val a = address.trim()
                    fun download(title: String = "") {
                        if (hub) act { library.hubDownload(a, title); "The Hub is downloading it" } else tryTo { library.download(a, title) }
                        address = ""
                    }
                    Button(enabled = isOnline, onClick = { download() }) { Text("Download") }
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
            Offer("🌐", a.title, a.about, listOfNotNull(a.lang.takeIf { it.isNotEmpty() }, a.flavour.takeIf { it.isNotEmpty() }, a.size?.let(::fileSize), a.articles?.let { "%,d articles".format(it) }, a.updated).joinToString(" · "), has(a.title) && shelf.any { it.sourceUrl == a.url }, isOnline, onLook = { onLook(Look(a.title, { library.preview(a.url, a.title) }) { get() }) }, onGet = ::get)
        }
        if ((searched?.second?.size ?: total) < total) item { TextButton(onClick = { search(true) }, enabled = !searching) { Text("Show more of $total") } }
        LibrarySuggestions.ALL.groupBy { it.category }.forEach { (category, list) ->
            item(key = "c$category") { Text(category, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            items(list, key = { "s" + it.key }) { s -> Offer(s.icon, s.title, s.about, s.mb?.let { fileSize(it * 1_000_000L) }.orEmpty(), has(s.title), isOnline && busy != s.key, onLook = { onLook(Look(s.title, { library.preview(s) }) { get(s) }) }) { get(s) } }
        }
    }
}

@Composable
private fun Offer(icon: String, title: String, about: String, details: String, have: Boolean, enabled: Boolean, onLook: () -> Unit, onGet: () -> Unit) {
    ReadyCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(icon, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(details, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(8.dp))
            if (have) ReadyBadge("In library", ReadyTone.GREEN) else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                OutlinedButton(onClick = onGet, enabled = enabled) { Text("Get") }
                TextButton(onClick = onLook, enabled = enabled, modifier = Modifier.semantics { contentDescription = "Preview $title" }) { Text("Preview") }
            }
        }
    }
}
