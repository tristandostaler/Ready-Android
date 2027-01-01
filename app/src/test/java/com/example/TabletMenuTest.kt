package com.example

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.data.local.HouseholdSettings
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.ROUTE_COMMS
import com.example.ui.ROUTE_SCENARIOS
import com.example.ui.ReadyDesktopSidebar
import com.example.ui.ReadyMenuCounts
import com.example.ui.theme.FieldsteadTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The menu on the side of a tablet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w900dp-h1200dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TabletMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun `the menu shows its pages and opens them`() {
        var opened = ""
        compose.setContent {
            FieldsteadTheme {
                ReadyDesktopSidebar(
                    householdSettings = HouseholdSettings(),
                    currentRoute = ROUTE_COMMS,
                    menuCounts = ReadyMenuCounts(alerts = 2),
                    syncStatus = SyncStatusSnapshot(),
                    onNavigate = { opened = it },
                    onOpenSyncStatus = {}
                )
            }
        }
        compose.onNodeWithTag("sidebar_$ROUTE_COMMS").assertIsDisplayed().assertIsSelected()
        saveScreen(compose, "tablet-menu")
        compose.onNodeWithTag("sidebar_$ROUTE_SCENARIOS").performClick()
        assertEquals(ROUTE_SCENARIOS, opened)
    }
}
