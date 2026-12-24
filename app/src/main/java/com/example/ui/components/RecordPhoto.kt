package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.data.local.ReadyPhotos
import com.example.data.repository.HubPhotos
import com.example.data.repository.PhotoChange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

/** Where the photos of records are; null in previews and tests that show none. */
val LocalHubPhotos = staticCompositionLocalOf<HubPhotos?> { null }

/**
 * The way to the camera or the photo picker and back. The app lock closes the page when the app leaves the screen, and
 * with it the editor that waits for the photo, so it lets a short trip pass.
 */
object PhotoTrip {
    private const val MAX_MS = 2 * 60_000L
    private var startedAt = 0L

    fun start() { startedAt = System.currentTimeMillis() }
    fun end() { startedAt = 0L }

    /** Whether the user is away for a photo, and not for too long. */
    fun isOn(): Boolean = System.currentTimeMillis() - startedAt in 0..MAX_MS
}

private const val SMALL = 200
private const val LARGE = 1000

/** Small pictures already read, so that lists scroll smoothly. */
private val small = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount
}

private fun read(file: File, maxDim: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2
    BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

@Composable
private fun rememberPhoto(id: Long?, maxDim: Int): Bitmap? {
    val photos = LocalHubPhotos.current ?: return null
    val version by photos.version.collectAsState()
    val key = "${photos.generation}:$id"
    val start = if (maxDim == SMALL) small.get(key) else null
    // Keyed by the photo only, so a picture on screen stays while another one arrives.
    val state = remember(key) { mutableStateOf(start) }
    LaunchedEffect(key, version) {
        if (id != null && state.value == null) {
            state.value = withContext(Dispatchers.IO) { photos.file(id)?.let { read(it, maxDim) } }
                ?.also { if (maxDim == SMALL) small.put(key, it) }
        }
    }
    return state.value
}

/** A record's photo cropped to fill its place, or [placeholder] when there is none on the phone. */
@Composable
fun RecordPhoto(id: Long?, description: String, modifier: Modifier = Modifier, placeholder: @Composable () -> Unit) {
    val bitmap = rememberPhoto(id, SMALL)
    Box(modifier, contentAlignment = Alignment.Center) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = description, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            placeholder()
        }
    }
}

/** The photo in an editor, with buttons to take, choose or remove one. Nothing changes until the editor is saved. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoEditor(photoId: Long?, change: PhotoChange?, onChange: (PhotoChange?) -> Unit) {
    val photos = LocalHubPhotos.current ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val shown = if (change != null) change.id else photoId

    fun keep(load: () -> Bitmap?) {
        busy = true
        message = null
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { load() }
                if (bitmap == null) message = "This phone can't open that picture. Try a JPG or PNG."
                else onChange(PhotoChange(photos.add(bitmap)))
            } catch (e: java.io.IOException) {
                message = "The photo could not be saved. Is the phone out of space?"
            } catch (e: IllegalStateException) {
                message = e.message
            } finally {
                busy = false
            }
        }
    }

    val take = rememberTakePhoto(onMessage = { message = it }, onDone = PhotoTrip::end) { bitmap -> keep { bitmap } }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        PhotoTrip.end()
        if (uri != null) keep { ReadyPhotos.load(context.contentResolver, uri, 1600) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (shown != null) {
            val bitmap = rememberPhoto(shown, LARGE)
            if (bitmap != null) {
                Image(
                    bitmap.asImageBitmap(),
                    contentDescription = "Photo",
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(10.dp))
                )
            } else {
                Text(
                    "The photo is on your Hub and not on this phone yet. It downloads after the next sync.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { PhotoTrip.start(); take() }, enabled = !busy) { Text("Take photo") }
            OutlinedButton(
                onClick = { PhotoTrip.start(); choose.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                enabled = !busy
            ) { Text("Choose photo") }
            if (shown != null) {
                TextButton(onClick = { onChange(if (photoId == null) null else PhotoChange(null)) }, enabled = !busy) { Text("Remove photo") }
            }
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}
