package com.example.ui.components

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Opens one of Android's pages for choosing a file or a place to save one: [rememberFilePicker]. */
class FilePicker<I>(private val open: (I) -> Unit) {
    fun launch(input: I) = open(input)
}

/**
 * For Android's file pages, in place of `rememberLauncherForActivityResult`. The app lock does not close while the user is there
 * (see [PhotoTrip]): it would take away the page that waits for the file, and the file with it.
 */
@Composable
fun <I, O> rememberFilePicker(contract: ActivityResultContract<I, O>, onResult: (O) -> Unit): FilePicker<I> {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(contract) { PhotoTrip.end(); onResult(it) }
    return remember(launcher, context) {
        FilePicker { input ->
            PhotoTrip.start()
            try {
                launcher.launch(input)
            } catch (_: ActivityNotFoundException) {
                PhotoTrip.end()
                Toast.makeText(context, "This phone has no app for that", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
