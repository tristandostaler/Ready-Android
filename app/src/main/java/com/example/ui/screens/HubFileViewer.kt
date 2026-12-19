package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Full-screen offline viewer for files kept from the Hub (manual PDFs, receipt photos, saved emails).
 * PDFs open at [initialPage] (1-based), like the web viewer's ?page=N.
 */
@Composable
fun HubFileViewerDialog(
    title: String,
    file: File,
    initialPage: Int = 1,
    onDismiss: () -> Unit
) {
    val ext = file.extension.lowercase()
    val isPdf = ext == "pdf"
    val isImage = ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic")
    var pageIndex by remember(file) { mutableIntStateOf((initialPage - 1).coerceAtLeast(0)) }
    var pageCount by remember(file) { mutableIntStateOf(0) }
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    var text by remember(file) { mutableStateOf<String?>(null) }
    var error by remember(file) { mutableStateOf<String?>(null) }
    var pageInput by remember(file) { mutableStateOf("") }

    LaunchedEffect(file, pageIndex) {
        error = null
        withContext(Dispatchers.IO) {
            runCatching {
                when {
                    isPdf -> ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { r ->
                            pageCount = r.pageCount
                            if (r.pageCount == 0) { error = "This PDF has no pages."; return@use }
                            val idx = pageIndex.coerceIn(0, r.pageCount - 1)
                            r.openPage(idx).use { page ->
                                val scale = 2
                                val w = (page.width * scale).coerceAtMost(2000)
                                val h = (page.height * w / page.width.coerceAtLeast(1)).coerceAtMost(2800)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                Canvas(bmp).drawColor(AndroidColor.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bitmap = bmp
                            }
                        }
                    }
                    isImage -> {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(file.absolutePath, opts)
                        val maxDim = maxOf(opts.outWidth, opts.outHeight)
                        val sample = if (maxDim > 2000) (maxDim / 2000).coerceAtLeast(1) else 1
                        bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                            ?: run { error = "This image can't be shown on this device."; null }
                    }
                    else -> text = file.readText().let { raw ->
                        if (ext == "html") raw.replace(Regex("<[^>]+>"), " ").replace(Regex("[ \\t]+"), " ") else raw
                    }.take(200_000)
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(horizontal = 12.dp)) {
                        IconButton(onClick = { if (pageIndex > 0) pageIndex-- }, enabled = pageIndex > 0) {
                            Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous page")
                        }
                        Text("Page ${pageIndex + 1} / $pageCount", style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = { if (pageIndex < pageCount - 1) pageIndex++ }, enabled = pageIndex < pageCount - 1) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Next page")
                        }
                        OutlinedTextField(
                            value = pageInput,
                            onValueChange = { v ->
                                pageInput = v.filter { it.isDigit() }.take(5)
                                pageInput.toIntOrNull()?.let { p -> if (p in 1..pageCount) pageIndex = p - 1 }
                            },
                            label = { Text("Go to") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(96.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val bmp = bitmap
                    when {
                        error != null -> Text(error ?: "", color = MaterialTheme.colorScheme.error)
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
    }
}
