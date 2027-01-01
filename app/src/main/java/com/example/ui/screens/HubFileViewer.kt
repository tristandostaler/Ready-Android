package com.example.ui.screens

import com.example.data.local.ReadyPhotos
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.example.data.local.DocumentText
import com.example.ui.components.ZoomButtons
import com.example.ui.components.ZoomPicture
import com.example.ui.components.ZoomState
import com.example.ui.components.pinch
import java.io.File
import kotlin.math.roundToInt

/**
 * Full-screen offline viewer for files kept from the Hub (manual PDFs, receipt photos, saved emails).
 * PDFs open at [initialPage] (1-based), like the web viewer's ?page=N, and turn pages with a swipe.
 * Everything zooms with two fingers, a double tap or the buttons: pages and pictures get larger, texts get larger letters.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HubFileViewerDialog(
    title: String,
    file: File,
    initialPage: Int = 1,
    /** The page being read, to come back to it later. */
    onPage: (Int) -> Unit = {},
    /** Shown under the page: what a preview says and offers. */
    footer: @Composable () -> Unit = {},
    onDismiss: () -> Unit
) {
    val ext = file.extension.lowercase()
    val isPdf = ext == "pdf"
    val isImage = ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic")
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var text by remember(file) { mutableStateOf<String?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    val zooms = remember(file) { HashMap<Int, ZoomState>() } // one for each page; a picture has only the first
    var textScale by remember(file) { mutableFloatStateOf(1f) }
    var pageInput by remember(file) { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    // PDFs: one renderer for the whole viewing; it renders one page at a time, so pages take turns.
    var renderer by remember(file) { mutableStateOf<PdfRenderer?>(null) }
    var pageCount by remember(file) { mutableIntStateOf(0) }
    val renderLock = remember(file) { Mutex() }
    DisposableEffect(file) {
        var pfd: ParcelFileDescriptor? = null
        var r: PdfRenderer? = null
        if (!file.exists()) error = "This file is no longer on this phone."
        else if (isPdf) {
            runCatching {
                pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                r = PdfRenderer(pfd!!)
                renderer = r
                pageCount = r!!.pageCount
                if (r!!.pageCount == 0) error = "This PDF has no pages."
            }.onFailure { error = "Could not open the file: ${it.message}" }
        }
        onDispose {
            renderer = null
            // Wait for a page being drawn before closing the renderer under it.
            runCatching { kotlinx.coroutines.runBlocking { renderLock.withLock { r?.close() } } }
            runCatching { pfd?.close() }
        }
    }
    val pagerState = rememberPagerState(initialPage = (initialPage - 1).coerceAtLeast(0)) { pageCount }
    // Opening at a page past the end (an outdated search hit) shows the last page.
    LaunchedEffect(pageCount) {
        if (pageCount > 0 && pagerState.currentPage > pageCount - 1) pagerState.scrollToPage(pageCount - 1)
    }

    LaunchedEffect(pagerState.settledPage, pageCount) { if (pageCount > 0) onPage(pagerState.settledPage + 1) }

    LaunchedEffect(file) {
        if (isPdf || !file.exists()) return@LaunchedEffect
        error = null
        try {
            if (isImage) {
                bitmap = withContext(Dispatchers.IO) { ReadyPhotos.load(context.contentResolver, android.net.Uri.fromFile(file), 3000) }
                if (bitmap == null) error = "This image can't be shown on this device."
            } else text = withContext(Dispatchers.IO) { (DocumentText.of(file.readBytes(), ext, asIs = true) ?: file.readText()).take(200_000) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { error = "Could not open the file: ${e.message}" }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (error == null) {
                        if (text != null) ZoomButtons(textScale, TEXT_MAX) { textScale = (textScale * it).coerceIn(1f, TEXT_MAX) }
                        else if (bitmap != null || pageCount > 0) zooms.getOrPut(if (isPdf) pagerState.currentPage else 0) { ZoomState() }.let { z -> ZoomButtons(z.scale, ZoomState.MAX) { z.zoomTo(z.scale * it) } }
                    }
                }
                if (isPdf && pageCount > 0) {
                    val current = pagerState.currentPage
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
                        IconButton(onClick = { scope.launch { pagerState.animateScrollToPage(current - 1) } }, enabled = current > 0) {
                            Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous page")
                        }
                        Text("Page ${current + 1} / $pageCount", style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { scope.launch { pagerState.animateScrollToPage(current + 1) } }, enabled = current < pageCount - 1) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Next page")
                        }
                        OutlinedTextField(
                            value = pageInput,
                            onValueChange = { v ->
                                pageInput = v.filter { it.isDigit() }.take(5)
                                pageInput.toIntOrNull()?.let { p -> if (p in 1..pageCount) scope.launch { pagerState.scrollToPage(p - 1) } }
                            },
                            label = { Text("Go to") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(96.dp)
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        error != null -> Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopCenter) {
                            Text(error ?: "", color = MaterialTheme.colorScheme.error)
                        }
                        isPdf && pageCount > 0 -> HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                            key = { it }
                        ) { index ->
                            val page by produceState<Bitmap?>(null, renderer, index) {
                                val r = renderer ?: return@produceState
                                value = withContext(Dispatchers.IO) {
                                    renderLock.withLock { runCatching { renderPdfPage(r, index) }.getOrNull() }
                                }
                            }
                            val bmp = page
                            if (bmp != null) ZoomPicture(
                                bmp, "$title, page ${index + 1}", Modifier.fillMaxSize(),
                                zoom = zooms.getOrPut(index) { ZoomState() },
                                sharp = { part, size ->
                                    renderer?.let { r -> withContext(Dispatchers.IO) { renderLock.withLock { runCatching { renderPdfPart(r, index, part, size) }.getOrNull() } } }
                                }
                            )
                            else Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopCenter) {
                                Text("Loading page ${index + 1}…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        text != null -> Box(Modifier.fillMaxSize().pinch { textScale = (textScale * it).coerceIn(1f, TEXT_MAX) }.verticalScroll(rememberScrollState()).padding(8.dp)) {
                            val style = MaterialTheme.typography.bodySmall
                            Text(text ?: "", style = style.copy(fontSize = style.fontSize * textScale, lineHeight = style.lineHeight * textScale))
                        }
                        bitmap != null -> bitmap?.let { ZoomPicture(it, title, Modifier.fillMaxSize(), zoom = zooms.getOrPut(0) { ZoomState() }) }
                        else -> Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.TopCenter) { Text("Opening…", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                footer()
            }
        }
    }
}

/** How much larger the letters of a text can get. */
private const val TEXT_MAX = 4f

/** Draws one PDF page (0-based) on white at about twice its size, capped for memory. */
private fun renderPdfPage(r: PdfRenderer, index: Int): Bitmap? {
    if (index !in 0 until r.pageCount) return null
    return r.openPage(index).use { page ->
        val scale = minOf(2f, 2000f / page.width.coerceAtLeast(1), 2800f / page.height.coerceAtLeast(1))
        val w = (page.width * scale).roundToInt().coerceAtLeast(1)
        val h = (page.height * scale).roundToInt().coerceAtLeast(1)
        onWhite(w, h).also { page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
    }
}

/** Draws a part of a page (0..1 on both sides) at [size] pixels, so that small print is sharp when zoomed in. */
private fun renderPdfPart(r: PdfRenderer, index: Int, part: Rect, size: IntSize): Bitmap? {
    if (index !in 0 until r.pageCount) return null
    return r.openPage(index).use { page ->
        val sx = size.width / (part.width * page.width)
        val sy = size.height / (part.height * page.height)
        val place = Matrix().apply { setScale(sx, sy); postTranslate(-part.left * page.width * sx, -part.top * page.height * sy) }
        onWhite(size.width, size.height).also { page.render(it, null, place, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
    }
}

private fun onWhite(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(AndroidColor.WHITE) }
