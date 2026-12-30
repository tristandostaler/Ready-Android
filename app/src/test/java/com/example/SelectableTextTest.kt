package com.example

import android.content.ClipboardManager
import android.content.Context
import android.widget.Magnifier
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.ReadyWaypoint
import com.example.ui.components.ReadyCard
import com.example.ui.components.SelectableColumn
import com.example.ui.components.copyOnLongPress
import com.example.ui.screens.OfflineMapScreen
import com.example.ui.screens.VehiclesRoutesScreen
import com.example.ui.theme.FieldsteadTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** A long press on coordinates copies them and starts a selection, which can grow over the rest of the place's text. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h850dp-xhdpi", shadows = [SelectableTextTest.NoMagnifier::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SelectableTextTest {
    @get:Rule
    val compose = createComposeRule()

    /** The magnifier over the finger needs a real surface to draw on, which Robolectric does not have. */
    @Implements(Magnifier::class)
    class NoMagnifier {
        @Implementation fun show(x: Float, y: Float) {}
        @Implementation fun show(x: Float, y: Float, magnifierX: Float, magnifierY: Float) {}
        @Implementation fun update() {}
        @Implementation fun dismiss() {}
    }

    /** Stands for the bar with "Copy" that Android shows over selected text. */
    private class Bar : TextToolbar {
        var copy: (() -> Unit)? = null
        override var status = TextToolbarStatus.Hidden
        override fun hide() { status = TextToolbarStatus.Hidden }
        override fun showMenu(rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?, onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?) {
            status = TextToolbarStatus.Shown
            copy = onCopyRequested
        }
    }
    private val bar = Bar()
    private val clipboard get() = ApplicationProvider.getApplicationContext<Context>().getSystemService(ClipboardManager::class.java)
    private fun copied() = clipboard.primaryClip?.getItemAt(0)?.text?.toString()

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        CompositionLocalProvider(LocalTextToolbar provides bar) { FieldsteadTheme { content() } }
    }

    private fun waypoints() = show {
        val wp = ReadyWaypoint.fromRecord(ReadyRecordEntity("waypoints", 1, JSONObject().put("id", 1).put("name", "Cabin").put("kind", "shelter")
            .put("address", "12 Lake road").put("lat", 45.5017).put("lon", -73.5673).put("notes", "Key under the stone").toString()))
        VehiclesRoutesScreen(
            vehicles = emptyList(), waypoints = listOf(wp), onBack = {},
            onSaveVehicle = { _, _, _, _, _, _, _, _, _, _, _ -> }, onUpdateVehicleFuel = { _, _ -> }, onDeleteVehicle = {},
            onSaveWaypoint = { _, _, _, _, _, _, _, _, _ -> }, onDeleteWaypoint = {}
        )
    }
    private fun openWaypoints() {
        waypoints()
        compose.onNodeWithText("Waypoints", substring = true).performClick()
        compose.waitForIdle()
    }

    /** A text itself, not the card it is on, which reads as one with all its texts. */
    private fun text(t: String) = compose.onNodeWithText(t, useUnmergedTree = true)

    @Test
    fun aLongPressOnAWaypointsCoordinatesCopiesAndSelects() {
        openWaypoints()
        text("GPS: 45.501700, -73.567300").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("45.501700, -73.567300", copied())
        assertEquals(TextToolbarStatus.Shown, bar.status)
        text("Copied").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(2_500)
        text("Copied").assertDoesNotExist()
        clipboard.clearPrimaryClip()
        compose.runOnIdle { bar.copy!!() }
        assertEquals("the whole position is selected, without the text before it", "45.501700, -73.567300", copied())
        compose.onNodeWithText("Edit Waypoint", substring = true, ignoreCase = true).assertDoesNotExist() // the long press is not a tap on the card
    }

    @Test
    fun theSelectionGrowsOverTheWaypointsText() {
        openWaypoints()
        val end = text("Key under the stone").fetchSemanticsNode().boundsInRoot
        val name = text("Cabin").fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput {
            down(Offset(name.left + 10f, name.center.y))
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            for (i in 1..10) moveTo(Offset(name.left + 10f, name.center.y).let { it + (Offset(end.right - 4f, end.center.y) - it) * (i / 10f) })
            up()
        }
        compose.waitForIdle()
        assertNull("only a long press on coordinates copies by itself", copied())
        compose.runOnIdle { bar.copy!!() }
        val text = copied()!!
        assertEquals("Cabin\n12 Lake road\nGPS: 45.501700, -73.567300\nKey under the stone", text)
    }

    @Test
    fun aLongPressOnCoordinatesCanGoOnToOtherLines() {
        openWaypoints()
        val from = text("GPS: 45.501700, -73.567300").fetchSemanticsNode().boundsInRoot.center
        val end = text("Key under the stone").fetchSemanticsNode().boundsInRoot
        compose.onRoot().performTouchInput {
            down(from)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            for (i in 1..10) moveTo(from + (Offset(end.right - 4f, end.center.y) - from) * (i / 10f))
            up()
        }
        compose.waitForIdle()
        compose.runOnIdle { bar.copy!!() }
        assertTrue(copied(), copied().orEmpty().endsWith("-73.567300\nKey under the stone"))
    }

    @Test
    fun aDragDoesNotCopy() {
        openWaypoints()
        val coordinates = text("GPS: 45.501700, -73.567300")
        coordinates.performTouchInput { down(center); moveBy(Offset(0f, -200f)); advanceEventTime(1_000); moveBy(Offset(0f, -10f)); up() }
        compose.waitForIdle()
        assertNull(copied())
        assertEquals(TextToolbarStatus.Hidden, bar.status)
    }

    @Test
    fun aTapOnTheTextStillOpensTheCard() {
        var taps = 0
        show { ReadyCard(onClick = { taps++ }) { SelectableColumn { Text("45.5, -73.5", Modifier.copyOnLongPress("45.5, -73.5")) } } }
        text("45.5, -73.5").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(1, taps)
        assertNull(copied())
        text("45.5, -73.5").performTouchInput { longClick() }
        compose.waitForIdle()
        assertEquals("a long press is not a tap", 1, taps)
        assertEquals("45.5, -73.5", copied())
    }

    private fun pinOnTheMap() {
        show {
            OfflineMapScreen(
                planSettings = ReadyPlanSettings(homeLat = 45.5, homeLon = -73.5), defaultMapPref = "osm",
                meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = emptyList(),
                onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
                isTileCached = { _, _, _, _ -> false }, loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
                tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = false, onBack = {}, onRefreshHubMaps = {},
                onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {}
            )
        }
        compose.onRoot().performTouchInput { longClick(Offset(width * 0.3f, height * 0.4f)) }
        compose.waitForIdle()
    }

    /** Everywhere between the first and the last line of the panel, beside the texts too, not only on their letters. */
    @Test
    fun aLongPressAnywhereOnTheTextOfThePinsPanelSelects() {
        pinOnTheMap()
        val top = compose.onNodeWithText("Dropped pin").fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNodeWithText("km from home", substring = true).fetchSemanticsNode().boundsInRoot.bottom
        val width = compose.onRoot().fetchSemanticsNode().size.width
        val missed = mutableListOf<Offset>()
        for (x in listOf(0.1f, 0.5f, 0.9f)) for (k in 0..24) {
            val at = Offset(width * x, top + 1 + (bottom - top - 2) * k / 24)
            bar.copy = null
            compose.onAllNodes(isRoot()).onFirst().performTouchInput { longClick(at) }
            compose.waitForIdle()
            if (bar.copy == null) missed += at
        }
        assertEquals(emptyList<Offset>(), missed)
        compose.onNodeWithText("Dropped pin").assertIsDisplayed()
    }

    /** A real finger is never still: it reports small moves all the time it is down. */
    @Test
    fun aLongPressOfAFingerThatTremblesCopiesAndSelects() {
        pinOnTheMap()
        val line = compose.onNodeWithText("45.", substring = true).fetchSemanticsNode().boundsInRoot
        for (x in listOf(line.left + 40f, line.right - 40f)) {
            bar.copy = null
            clipboard.clearPrimaryClip()
            compose.onAllNodes(isRoot()).onFirst().performTouchInput {
                val wobble = viewConfiguration.touchSlop * 0.4f
                val at = Offset(x, line.center.y)
                down(at)
                for (i in 1..80) moveTo(at + Offset(if (i % 2 == 0) wobble else -wobble, if (i % 3 == 0) wobble else 0f), delayMillis = 8)
                up()
            }
            compose.waitForIdle()
            assertTrue("$x: ${copied()}", copied().orEmpty().startsWith("45."))
            clipboard.clearPrimaryClip()
            compose.runOnIdle { bar.copy!!() }
            assertTrue("$x: selected ${copied()}", Regex("45\\.\\d{6}, -73\\.\\d{6}").matches(copied().orEmpty()))
        }
    }

    @Test
    fun aLongPressBesideThePinsCoordinatesCopiesThem() {
        pinOnTheMap()
        val y = compose.onNodeWithText("45.", substring = true).fetchSemanticsNode().boundsInRoot.center.y
        compose.onRoot().performTouchInput { longClick(Offset(width * 0.9f, y)) }
        compose.waitForIdle()
        assertTrue(copied(), Regex("45\\.\\d{6}, -73\\.\\d{6}").matches(copied().orEmpty()))
    }

    @Test
    fun aPinOnTheMapCanBeCopied() {
        pinOnTheMap()
        assertNull(copied())
        compose.onNodeWithText("Dropped pin").assertIsDisplayed()
        val coordinates = compose.onNodeWithText("45.", substring = true)
        coordinates.performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(copied(), Regex("45\\.\\d{6}, -73\\.\\d{6}").matches(copied().orEmpty()))
        assertEquals(TextToolbarStatus.Shown, bar.status)
        compose.onNodeWithText("MGRS ", substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        assertTrue(copied(), copied().orEmpty().startsWith("18T"))
    }
}
