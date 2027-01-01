package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import com.example.ui.screens.HubFileViewerDialog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Duration

/**
 * The viewer of saved files zooms pictures and texts. Without Compose's test rule: that one goes on in the background after
 * a file was read there, and then sometimes misses it. Here it comes back on the main thread, as on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileViewerTest {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val looper = shadowOf(Looper.getMainLooper())

    private fun nodes(): List<SemanticsNode> {
        fun find(v: View?): ViewRootForTest? = v as? ViewRootForTest ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        return find(ShadowDialog.getLatestDialog()?.window?.decorView)?.semanticsOwner?.getAllSemanticsNodes(mergingEnabled = true).orEmpty()
    }
    private fun button(name: String) = nodes().find { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true }
    private fun enabled(name: String) = button(name)!!.config.getOrNull(SemanticsProperties.Disabled) == null
    private fun press(name: String) { button(name)!!.config[SemanticsActions.OnClick].action!!(); looper.idleFor(Duration.ofMillis(300)) }
    /** Drawn first: that is when a new size takes effect, and nothing here draws by itself. */
    private fun textHeight() = colours().let { nodes() }.first { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { "valve" in it.text } == true }.size.height

    private fun open(file: File) {
        activity.setContent { HubFileViewerDialog("Title", file) {} }
        val end = System.currentTimeMillis() + 15_000
        while (button("Zoom in") == null && System.currentTimeMillis() < end) { looper.idleFor(Duration.ofMillis(50)); Thread.sleep(10) }
    }

    /** Nothing is drawn over and over once it is shown. */
    private fun assertRests() { looper.idleFor(Duration.ofSeconds(2)); assertTrue(looper.isIdle) }

    /** How many of the picture's two halves are on the screen. */
    private fun colours(): Set<Int> {
        val v = ShadowDialog.getLatestDialog().window!!.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        return (0 until b.height step 4).map { b.getPixel(b.width / 2, it) }.filter { it == RED || it == BLUE }.toSet()
    }

    @Test
    fun zoomsPictures() {
        val file = File(activity.cacheDir, "receipt.png")
        file.outputStream().use { out ->
            Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).apply {
                eraseColor(RED)
                for (y in 0 until 60) for (x in 0 until 300) setPixel(x, y, BLUE)
            }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        open(file)
        assertRests()
        assertTrue(colours() == setOf(RED, BLUE))
        assertFalse(enabled("Zoom out"))
        repeat(6) { press("Zoom in") }
        assertRests()
        assertTrue("only the middle is left", colours() == setOf(RED))
        assertFalse("as far as it goes", enabled("Zoom in"))
        assertTrue(enabled("Zoom out"))
        repeat(6) { press("Zoom out") }
        assertTrue(colours() == setOf(RED, BLUE))
    }

    @Test
    fun makesTextsLarger() {
        open(File(activity.cacheDir, "note.txt").apply { writeText("Turn the valve to the left.") })
        val before = textHeight()
        press("Zoom in")
        assertTrue(textHeight() > before)
        assertRests()
    }

    private companion object { const val RED = 0xFFCC2222.toInt(); const val BLUE = 0xFF2222CC.toInt() }
}
