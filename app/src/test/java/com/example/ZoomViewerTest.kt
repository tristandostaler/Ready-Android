package com.example

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import com.example.ui.components.ZoomPicture
import com.example.ui.components.ZoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Manuals and documents can be zoomed in, and a PDF's pages still turn with a swipe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ZoomViewerTest {
    @get:Rule
    val compose = createComposeRule()
    private val zooms = List(3) { ZoomState() }
    private val parts = mutableListOf<Pair<Rect, IntSize>>()
    private lateinit var pager: PagerState

    private fun pages() {
        val bitmap = Bitmap.createBitmap(200, 260, Bitmap.Config.ARGB_8888)
        compose.setContent {
            pager = rememberPagerState { 3 }
            HorizontalPager(pager, Modifier.fillMaxSize()) { i ->
                ZoomPicture(bitmap, "page ${i + 1}", Modifier.fillMaxSize(), zoom = zooms[i], sharp = { part, size -> parts += part to size; null })
            }
        }
    }

    private fun swipeLeft(page: Int) {
        compose.onNodeWithContentDescription("page $page").performTouchInput { swipe(Offset(width * 0.9f, height / 2f), Offset(width * 0.1f, height / 2f), 150) }
        compose.waitForIdle()
    }

    @Test
    fun twoFingersZoomAndOneMoves() {
        pages()
        compose.onNodeWithContentDescription("page 1").performTouchInput {
            pinch(center - Offset(40f, 0f), center - Offset(120f, 0f), center + Offset(40f, 0f), center + Offset(120f, 0f))
        }
        compose.waitForIdle()
        assertTrue("${zooms[0].scale}", zooms[0].scale in 2f..3.1f)
        assertEquals("zooming does not turn the page", 0, pager.currentPage)
        // The part on the screen is drawn again with its own detail, at the size of the screen.
        compose.mainClock.advanceTimeBy(500); compose.waitForIdle()
        val (part, size) = parts.last()
        assertEquals(1 / zooms[0].scale, part.width, 0.01f)
        assertTrue("$part", part.left > 0f && part.right < 1f)
        assertTrue("$size", size.width > 200)

        swipeLeft(1)
        assertEquals("the first swipe moves over the page", 0, pager.currentPage)
        repeat(3) { if (pager.currentPage == 0) swipeLeft(1) }
        assertEquals("at the edge it turns the page", 1, pager.currentPage)
        assertEquals(1f, zooms[1].scale)
    }

    @Test
    fun doubleTapZoomsInAndOut() {
        pages()
        swipeLeft(1)
        assertEquals("a page that is not zoomed turns at once", 1, pager.currentPage)
        compose.onNodeWithContentDescription("page 2").performTouchInput { doubleClick() }
        compose.waitForIdle()
        assertEquals(2.5f, zooms[1].scale, 0.01f)
        compose.onNodeWithContentDescription("page 2").performTouchInput { doubleClick() }
        compose.waitForIdle()
        assertEquals(1f, zooms[1].scale, 0.01f)
    }

    @Test
    fun aTapStillCloses() {
        var taps = 0
        compose.setContent { ZoomPicture(Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888), "photo", Modifier.fillMaxSize(), whole = true) { taps++ } }
        compose.onNodeWithContentDescription("photo").performTouchInput { click() }
        compose.mainClock.advanceTimeBy(1000); compose.waitForIdle()
        assertEquals(1, taps)
    }
}
