package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.LibraryPages
import com.example.data.local.ZimFile
import com.example.data.local.decodePath
import com.example.data.model.LibraryHit
import com.example.data.repository.LibrarySource
import com.example.data.repository.LibraryTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/** The address the reader gives to pages. ".invalid" exists nowhere, so nothing can ever answer in place of the library. */
internal const val LIBRARY_ORIGIN = "https://library.ready.invalid/"

private fun answer(status: Int, reason: String) = WebResourceResponse("text/plain", "utf-8", status, reason, emptyMap(), ByteArrayInputStream(ByteArray(0)))

/**
 * What the reader gets for an address. Everything is answered here: pages come from the library, and any other address is
 * refused, so a page can never reach the internet. Called on the reader's own threads.
 */
internal fun libraryResponse(source: LibrarySource, url: Uri, range: String?, dark: Boolean): WebResourceResponse {
    if (!url.toString().startsWith(LIBRARY_ORIGIN)) return answer(403, "Blocked")
    val path = decodePath(url.encodedPath.orEmpty().removePrefix("/"))
    val m = range?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
    return try {
        val from = m?.groupValues?.get(1)?.toLongOrNull()
        val to = m?.groupValues?.get(2)?.toLongOrNull()
        // Some archives keep the question mark of the original address in the page's name.
        val c = source.load(path, from, to, dark) ?: url.encodedQuery?.let { source.load("$path?${decodePath(it)}", from, to, dark) } ?: return answer(404, "Not found")
        val headers = buildMap {
            put("Content-Security-Policy", LibraryPages.POLICY)
            put("Accept-Ranges", "bytes")
            c.size?.let { put("Content-Length", it.toString()) }
            if (c.from != null && c.total != null) put("Content-Range", "bytes ${c.from}-${c.from + (c.size ?: 0) - 1}/${c.total}")
        }
        val partial = "Content-Range" in headers
        WebResourceResponse(c.mime.substringBefore(';').trim(), if (c.mime.startsWith("text/")) "utf-8" else null, if (partial) 206 else 200, if (partial) "Partial" else "OK", headers, c.stream)
    } catch (e: Exception) { answer(500, "Error") }
}

/** Reads an archive, a book or a page. [onPlace] is told each page shown; [onDocument] opens files with their own viewer. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LibraryReader(
    source: LibrarySource,
    startPath: String?,
    onPlace: (String) -> Unit,
    onDocument: (LibraryTarget.Document) -> Unit,
    onToast: (String) -> Unit,
    newWebView: (Context) -> WebView = ::WebView,
    /** Shown under the page: what a preview says and offers. */
    footer: @Composable () -> Unit = {},
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nightTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val background = MaterialTheme.colorScheme.background
    var dark by rememberSaveable { mutableStateOf(nightTheme) }
    var zoom by rememberSaveable { mutableIntStateOf(100) }
    var path by remember(source) { mutableStateOf(startPath) }
    var title by remember(source) { mutableStateOf(source.title) }
    var loading by remember(source) { mutableStateOf(true) }
    var panel by remember(source) { mutableStateOf<String?>(null) }
    var finding by remember(source) { mutableStateOf<String?>(null) }
    var error by remember(source) { mutableStateOf<String?>(null) }

    class Shared { @Volatile var dark = false; var go: (String, String, String?) -> Unit = { _, _, _ -> }; var place: (String) -> Unit = {} }
    val shared = remember(source) { Shared() }
    shared.dark = dark
    shared.place = { p -> path = p; onPlace(p) }

    val web = remember(source) {
        newWebView(context).apply {
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setGeolocationEnabled(false)
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                    libraryResponse(source, request.url, request.requestHeaders.entries.firstOrNull { it.key.equals("range", true) }?.value, shared.dark)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    if (u.toString().startsWith(LIBRARY_ORIGIN)) {
                        shared.go(decodePath(u.encodedPath.orEmpty().removePrefix("/")), u.encodedFragment?.let { "#$it" }.orEmpty(), u.encodedQuery?.let(::decodePath))
                    } else if (u.scheme == "https" || u.scheme == "http") {
                        // A link to the web: only when tapped, and in the browser.
                        if (request.hasGesture()) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, u)) }.onFailure { onToast("No browser to open that link") }
                    }
                    return true
                }

                override fun onPageFinished(view: WebView, url: String) {
                    loading = false
                    title = view.title?.takeIf { it.isNotBlank() && !it.startsWith("http") && !it.startsWith("library.ready") } ?: source.title
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    if (url.startsWith(LIBRARY_ORIGIN)) shared.place(decodePath(Uri.parse(url).encodedPath.orEmpty().removePrefix("/")))
                }
            }
        }
    }
    shared.go = { to, hash, query ->
        scope.launch {
            loading = true
            error = null
            try {
                val target = withContext(Dispatchers.IO) {
                    try { source.find(to) } catch (e: Exception) { if (query == null || e is CancellationException) throw e; source.find("$to?$query") }
                }
                when (target) {
                    is LibraryTarget.Page -> web.loadUrl(LIBRARY_ORIGIN + LibraryPages.encodePath(target.path) + hash)
                    is LibraryTarget.Document -> { loading = false; onDocument(target) }
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                loading = false
                if (web.url == null) error = e.message ?: "This page can't be opened" else onToast(e.message ?: "This page can't be opened")
            }
        }
    }
    fun home() { scope.launch { runCatching { withContext(Dispatchers.IO) { source.home() } }.onSuccess { shared.go(it, "", null) }.onFailure { loading = false; error = it.message } } }

    LaunchedEffect(source) { if (startPath != null) shared.go(startPath.substringBefore('#'), startPath.indexOf('#').let { if (it < 0) "" else startPath.substring(it) }, null) else home() }
    LaunchedEffect(zoom) { web.settings.textZoom = zoom }
    LaunchedEffect(dark) { web.setBackgroundColor(if (dark) android.graphics.Color.rgb(23, 23, 23) else android.graphics.Color.WHITE); if (web.url != null) web.reload() }
    DisposableEffect(web) { onDispose { web.stopLoading(); web.destroy() } }

    fun back() {
        when {
            panel != null -> panel = null
            finding != null -> { finding = null; web.clearMatches() }
            web.canGoBack() -> web.goBack()
            else -> onClose()
        }
    }

    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
    Surface(modifier = Modifier.fillMaxSize().testTag("library_reader"), color = background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                IconButton(onClick = onClose, modifier = Modifier.testTag("reader_close")) { Icon(Icons.Filled.Close, "Close") }
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(onClick = { zoom = when { zoom < 115 -> 125; zoom < 140 -> 150; zoom < 170 -> 200; else -> 100 } }) { Icon(Icons.Filled.FormatSize, "Text size, now $zoom%") }
                IconButton(onClick = { dark = !dark }) { Icon(Icons.Filled.Contrast, if (dark) "Light page" else "Dark page") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                IconButton(onClick = { if (web.canGoBack()) web.goBack() else onClose() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Previous page") }
                IconButton(onClick = ::home) { Icon(Icons.Filled.Home, "First page") }
                if (source.kind == "zim" || source.toc.isNotEmpty()) IconButton(onClick = { panel = "contents" }, modifier = Modifier.testTag("reader_contents")) { Icon(Icons.AutoMirrored.Filled.List, "Contents") }
                IconButton(onClick = { panel = "search" }, modifier = Modifier.testTag("reader_search")) { Icon(Icons.Filled.Search, "Search") }
                Spacer(Modifier.weight(1f))
                val at = source.spine.indexOf(path?.substringBefore('#'))
                if (at >= 0) {
                    TextButton(onClick = { shared.go(source.spine[at - 1], "", null) }, enabled = at > 0) { Text("Back") }
                    Text("${at + 1}/${source.spine.size}", style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = { shared.go(source.spine[at + 1], "", null) }, enabled = at < source.spine.size - 1) { Text("Next") }
                }
            }
            finding?.let { f ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 16.dp)) {
                    Text("“$f” on this page", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { web.findNext(false) }) { Text("Previous") }
                    TextButton(onClick = { web.findNext(true) }) { Text("Next") }
                    IconButton(onClick = { finding = null; web.clearMatches() }) { Icon(Icons.Filled.Close, "Stop finding") }
                }
            }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider()
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(factory = { web }, modifier = Modifier.fillMaxSize())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
                when (panel) {
                    "contents" -> ContentsPanel(source, onOpen = { p, h -> panel = null; shared.go(p, h, null) }, onClose = { panel = null })
                    "search" -> SearchPanel(
                        source, onOpen = { hit -> panel = null; hit.path?.let { shared.go(it, "", null) } },
                        onFind = { q -> panel = null; finding = q; web.findAllAsync(q) }, onClose = { panel = null }
                    )
                }
            }
            footer()
        }
    }
    }
}

@Composable
private fun Panel(onClose: () -> Unit, field: @Composable () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                Box(Modifier.weight(1f)) { field() }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Back to the page") }
            }
            content()
        }
    }
}

@Composable
private fun ContentsPanel(source: LibrarySource, onOpen: (String, String) -> Unit, onClose: () -> Unit) {
    var from by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<ZimFile.PageRef>>(emptyList()) }
    var next by remember { mutableStateOf<Int?>(null) }
    var total by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val book = source.toc.isNotEmpty()
    suspend fun load(offset: Int?) {
        runCatching { withContext(Dispatchers.IO) { source.titles(from.trim().replaceFirstChar { it.uppercase() }, offset) } }
            .onSuccess { p -> items = if (offset == null) p.items else items + p.items; next = p.next; total = p.total; error = null }
            .onFailure { if (it is CancellationException) throw it; error = it.message }
    }
    if (!book) LaunchedEffect(from) { if (from.isNotEmpty()) delay(250); load(null) }
    Panel(onClose, field = {
        if (book) Text("Contents", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp))
        else OutlinedTextField(from, { from = it }, label = { Text("Go to titles starting with") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }) {
        LazyColumn(Modifier.fillMaxSize()) {
            if (book) items(source.toc) { t -> Line(t.title, indent = t.level - 1) { onOpen(t.path, t.hash) } }
            else {
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) } }
                if (total > 0) item { Text("$total ${if (total == 1) "title" else "titles"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp)) }
                items(items) { p -> Line(p.title) { onOpen(p.path, "") } }
                next?.let { n -> item { TextButton(onClick = { scope.launch { load(n) } }, modifier = Modifier.padding(8.dp)) { Text("Show more") } } }
            }
        }
    }
}

@Composable
private fun Line(title: String, indent: Int = 0, snippet: String = "", onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = (16 + 16 * indent.coerceIn(0, 4)).dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (snippet.isNotBlank()) Text(boldStars(snippet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@Composable
private fun SearchPanel(source: LibrarySource, onOpen: (LibraryHit) -> Unit, onFind: (String) -> Unit, onClose: () -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<LibraryHit>?>(null) }
    LaunchedEffect(q) {
        if (LibraryPages.words(q).isEmpty()) { hits = null; return@LaunchedEffect }
        delay(300)
        hits = try { source.search(q).filter { it.path != null } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
    }
    Panel(onClose, field = {
        OutlinedTextField(
            q, { q = it }, label = { Text(if (source.kind == "zim") "Search this archive" else if (source.kind == "epub") "Search this book" else "Find on this page") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { if (hits.isNullOrEmpty() && q.isNotBlank()) onFind(q.trim()) }),
            modifier = Modifier.fillMaxWidth().testTag("reader_query")
        )
    }) {
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Top) {
            if (q.isNotBlank()) item { TextButton(onClick = { onFind(q.trim()) }, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Find on this page") } }
            if (hits?.isEmpty() == true && source.kind in setOf("zim", "epub")) item { Text("No page found.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp)) }
            items(hits.orEmpty()) { h -> Line(h.title, snippet = h.snippet) { onOpen(h) } }
        }
    }
}
