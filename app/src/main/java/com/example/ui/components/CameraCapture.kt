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
 */
@Composable
fun rememberTakePhoto(onMessage: (String) -> Unit, onPhoto: (Bitmap) -> Unit): () -> Unit {
    val context = LocalContext.current
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) onPhoto(bitmap)
    }

    fun openCamera() {
        try {
            camera.launch(null)
        } catch (_: ActivityNotFoundException) {
            onMessage("No camera app found on this device.")
        } catch (_: SecurityException) {
            onMessage("Android blocked the camera. Check Ready's camera permission in the phone's settings.")
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera()
        else onMessage("To take photos, allow the camera for Ready in the phone's settings.")
    }

    return {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) openCamera() else permission.launch(Manifest.permission.CAMERA)
    }
}
