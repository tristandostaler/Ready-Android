package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.SyncConflictEntity
import com.example.data.repository.FieldsteadRepository
import com.example.ui.FieldsteadApp
import com.example.ui.FieldsteadViewModel
import com.example.ui.ROUTE_ALERTS
import com.example.ui.ROUTE_CHECKLISTS
import com.example.ui.ROUTE_DASHBOARD
import com.example.ui.ROUTE_INVENTORY
import com.example.ui.ROUTE_LIBRARY
import com.example.ui.ROUTE_MESSAGES
import com.example.ui.ROUTE_SCENARIOS
import com.example.ui.ROUTE_SHARE
import com.example.ui.ROUTE_SKILLS
import com.example.ui.ROUTE_STAND_IN
import com.example.ui.ROUTE_TASKS
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A page picked in the menu always opens, whatever was opened before it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MenuNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: FieldsteadDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        val prefs = ThemePreferences(context)
        val repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
        val viewModel = FieldsteadViewModel(repo, prefs)
        compose.setContent { FieldsteadTheme { FieldsteadApp(viewModel) } }
    }

    @After
    fun tearDown() = db.close()

    private fun sidebar(route: String) {
        compose.onNodeWithTag("sidebar_menu").performScrollToNode(hasTestTag("sidebar_$route"))
        compose.onNodeWithTag("sidebar_$route").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("sidebar_$route").assertIsSelected()
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun tabletGoesBackToTheDashboard() {
        sidebar(ROUTE_TASKS)
        sidebar(ROUTE_DASHBOARD)
        sidebar(ROUTE_SCENARIOS)
        sidebar(ROUTE_DASHBOARD)
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun tabletOpensSuppliesAfterAPageOpenedFromIt() {
        sidebar(ROUTE_INVENTORY)
        sidebar(ROUTE_SKILLS)
        sidebar(ROUTE_CHECKLISTS)
        sidebar(ROUTE_INVENTORY)
        sidebar(ROUTE_DASHBOARD)
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun theDashboardOpensWithASyncConflict() {
        sidebar(ROUTE_ALERTS)
        runBlocking { db.syncConflictDao().upsert(SyncConflictEntity(collection = "tasks", recordId = 1, recordTitle = "Rotate water", mutationId = 1, localOp = "UPDATE")) }
        sidebar(ROUTE_DASHBOARD)
        compose.onNodeWithTag("dashboard_conflicts_banner").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun messagesHaveTheirPage() {
        sidebar(ROUTE_MESSAGES)
        compose.onNodeWithTag("messages_name").assertIsDisplayed()
        sidebar(ROUTE_DASHBOARD)
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun theLibraryHasItsPage() {
        sidebar(ROUTE_LIBRARY)
        compose.onNodeWithTag("library_query").assertIsDisplayed()
        sidebar(ROUTE_DASHBOARD)
    }

    @Test
    @Config(qualifiers = "w1280dp-h1000dp")
    fun sharingAndStandingInHaveTheirPages() {
        sidebar(ROUTE_SHARE)
        compose.onNodeWithTag("share_tab_receive").performClick()
        compose.onNodeWithTag("share_scan").assertIsDisplayed()
        sidebar(ROUTE_STAND_IN)
        compose.onNodeWithText("No Hub on this phone").assertIsDisplayed()
        sidebar(ROUTE_DASHBOARD)
    }

    @Test
    @Config(qualifiers = "w400dp-h1600dp")
    fun phoneLeavesScenariosForMoreAndHome() {
        tap("nav_tab_hub")
        tap("more_$ROUTE_SCENARIOS")
        tap("nav_tab_hub")
        compose.onNodeWithTag("more_$ROUTE_SCENARIOS").assertIsDisplayed()
        tap("more_$ROUTE_SCENARIOS")
        tap("nav_tab_dashboard")
        compose.onNodeWithTag("nav_tab_dashboard").assertIsDisplayed()
        compose.onNodeWithTag("more_$ROUTE_SCENARIOS").assertDoesNotExist()
        tap("nav_tab_hub")
        compose.onNodeWithTag("more_$ROUTE_SCENARIOS").assertIsDisplayed()
    }
}
