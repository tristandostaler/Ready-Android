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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.DocumentAttachmentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DocumentAttachmentViewerDialog(
    attachment: DocumentAttachmentEntity,
    file: File,
    onDismiss: () -> Unit,
    onDelete: () -> Unit
) {
    val isPdf = attachment.mimeType.contains("pdf", ignoreCase = true) ||
        attachment.localFileName.endsWith(".pdf", ignoreCase = true)
    var bitmap by remember(attachment.id) { mutableStateOf<Bitmap?>(null) }
    var pageIndex by remember(attachment.id) { mutableIntStateOf(0) }
    var pageCount by remember(attachment.id) { mutableIntStateOf(0) }
    var errorMsg by remember(attachment.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(attachment.id, pageIndex) {
        errorMsg = null
        withContext(Dispatchers.IO) {
            if (!file.exists()) {
                errorMsg = "Offline attachment file could not be found on this device."
                return@withContext
            }
            if (isPdf) {
                runCatching {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            val total = renderer.pageCount
                            pageCount = total
                            if (total == 0) {
                                errorMsg = "PDF has no pages."
                                return@runCatching
                            }
                            val clamped = pageIndex.coerceIn(0, total - 1)
                            renderer.openPage(clamped).use { page ->
                                val scale = 2
                                val w = (page.width * scale).coerceAtMost(1800)
                                val h = (page.height * scale).coerceAtMost(2400)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                Canvas(bmp).drawColor(AndroidColor.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bitmap = bmp
                            }
                        }
                    }
                }.onFailure { err ->
                    errorMsg = "Could not render PDF: ${err.message}"
                }
            } else {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, opts)
                    val maxDim = maxOf(opts.outWidth, opts.outHeight)
                    val sample = if (maxDim > 1800) (maxDim / 1800).coerceAtLeast(1) else 1
                    val decoded = BitmapFactory.decodeFile(
                        file.absolutePath,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                    if (decoded == null) {
                        errorMsg = "Could not decode image file."
                    } else {
                        bitmap = decoded
                    }
                }.onFailure { err ->
                    errorMsg = "Could not open image: ${err.message}"
                }
            }
        }
    }

    DisposableEffect(attachment.id) {
        onDispose { bitmap = null }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = if (isPdf) Icons.Filled.Description else Icons.Filled.Image,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = attachment.displayName,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close viewer")
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val bmp = bitmap
                when {
                    errorMsg != null -> {
                        Text(errorMsg ?: "", color = MaterialTheme.colorScheme.error)
                    }
                    bmp != null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 420.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = attachment.displayName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    else -> {
                        Text("Loading offline copy…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (isPdf && pageCount > 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        IconButton(
                            onClick = { if (pageIndex > 0) pageIndex -= 1 },
                            enabled = pageIndex > 0
                        ) {
                            Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous page")
                        }
                        Text("Page ${pageIndex + 1} / $pageCount", style = MaterialTheme.typography.labelMedium)
                        IconButton(
                            onClick = { if (pageIndex < pageCount - 1) pageIndex += 1 },
                            enabled = pageIndex < pageCount - 1
                        ) {
                            Icon(Icons.Filled.ChevronRight, contentDescription = "Next page")
                        }
                    }
                }
                val kb = (attachment.sizeBytes / 1024L).coerceAtLeast(1L)
                Text(
                    text = "Stored offline in private vault · $kb KB",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done") }
        },
        dismissButton = {
            TextButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Remove")
            }
        }
    )
}
