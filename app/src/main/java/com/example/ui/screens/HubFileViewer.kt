package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.example.data.local.DocumentText
import java.io.File

/**
 * Full-screen offline viewer for files kept from the Hub (manual PDFs, receipt photos, saved emails).
 * PDFs open at [initialPage] (1-based), like the web viewer's ?page=N, and turn pages with a swipe.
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
    var pageInput by remember(file) { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    // PDFs: one renderer for the whole viewing; it renders one page at a time, so pages take turns.
    var renderer by remember(file) { mutableStateOf<PdfRenderer?>(null) }
    var pageCount by remember(file) { mutableIntStateOf(0) }
    val renderLock = remember(file) { Mutex() }
    DisposableEffect(file) {
        var pfd: ParcelFileDescriptor? = null
        var r: PdfRenderer? = null
        if (isPdf) {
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
        if (isPdf) return@LaunchedEffect
        error = null
        withContext(Dispatchers.IO) {
            runCatching {
                when {
                    isImage -> {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(file.absolutePath, opts)
                        val maxDim = maxOf(opts.outWidth, opts.outHeight)
                        val sample = if (maxDim > 2000) (maxDim / 2000).coerceAtLeast(1) else 1
                        bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                            ?: run { error = "This image can't be shown on this device."; null }
                    }
                    else -> text = (DocumentText.of(file.readBytes(), ext, asIs = true) ?: file.readText()).take(200_000)
                }
            }.onFailure { error = "Could not open the file: ${it.message}" }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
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
                            Box(
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                val bmp = page
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "$title, page ${index + 1}",
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                } else {
                                    Text("Loading page ${index + 1}…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        else -> Box(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            val bmp = bitmap
                            when {
                                text != null -> Text(text ?: "", style = MaterialTheme.typography.bodySmall)
                                bmp != null -> Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = title,
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                                )
                                else -> Text("Opening…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                footer()
            }
        }
    }
}

/** Draws one PDF page (0-based) on white at about twice its size, capped for memory. */
private fun renderPdfPage(r: PdfRenderer, index: Int): Bitmap? {
    if (index !in 0 until r.pageCount) return null
    return r.openPage(index).use { page ->
        val w = (page.width * 2).coerceAtMost(2000)
        val h = (page.height * w / page.width.coerceAtLeast(1)).coerceAtMost(2800)
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
            Canvas(bmp).drawColor(AndroidColor.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }
}
