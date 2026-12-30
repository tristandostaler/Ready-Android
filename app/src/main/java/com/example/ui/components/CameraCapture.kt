package com.example.ui.components

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat

/**
 * Returns an action that takes a photo with the phone's camera app.
 *
 * The camera app needs no permission in general, but because the manifest declares CAMERA (for the barcode scanner),
 * Android throws a SecurityException when it is opened before the user has granted it. So ask first.
 * [onDone] is called when the camera is closed, with or without a photo, or could not be opened.
 */
@Composable
fun rememberTakePhoto(onMessage: (String) -> Unit, onDone: () -> Unit = {}, onPhoto: (Bitmap) -> Unit): () -> Unit {
    val context = LocalContext.current
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        PhotoTrip.end()
        onDone()
        if (bitmap != null) onPhoto(bitmap)
    }

    fun openCamera() {
        PhotoTrip.start()
        try {
            camera.launch(null)
        } catch (_: ActivityNotFoundException) {
            PhotoTrip.end()
            onDone()
            onMessage("No camera app found on this device.")
        } catch (_: SecurityException) {
            PhotoTrip.end()
            onDone()
            onMessage("Android blocked the camera. Check Ready's camera permission in the phone's settings.")
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            openCamera()
        } else {
            onDone()
            onMessage("To take photos, allow the camera for Ready in the phone's settings.")
        }
    }

    return {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) openCamera() else permission.launch(Manifest.permission.CAMERA)
    }
}
