package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onLast
import java.io.File

/** Draws the screen (or the dialog over it) into `$READY_SHOTS/<name>.png` to look at; does nothing unless that variable is set. */
fun saveScreen(compose: ComposeContentTestRule, name: String) {
    val dir = System.getenv("READY_SHOTS") ?: return
    val view = (compose.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as ViewRootForTest).view
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    compose.runOnUiThread { view.draw(Canvas(bitmap)) }
    File(dir).mkdirs()
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
