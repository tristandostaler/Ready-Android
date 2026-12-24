package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.local.VaultLockSettings
import com.example.data.repository.FieldsteadRepository
import com.example.ui.FieldsteadApp
import com.example.ui.FieldsteadViewModel
import com.example.ui.ROUTE_HOUSEHOLD
import com.example.ui.ROUTE_VAULT
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress

/** With the app's own lock on, the document vault still asks for one thing only. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h1600dp")
class VaultAppLockTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var hub: HttpServer
    private val route = mutableStateOf<String?>(null)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val answer = when (x.requestURI.path) {
                    "/api/vault/unlock" -> """{"token":"t"}"""
                    "/api/vault/files" -> "[]"
                    else -> "{}"
                }.toByteArray()
                x.sendResponseHeaders(200, answer.size.toLong())
                x.responseBody.use { it.write(answer) }
            }
            start()
        }
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        prefs = ThemePreferences(context)
        runBlocking {
            prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "passcode", "", "", false)
            prefs.saveVaultLockSettings(VaultLockSettings(enabled = true))
        }
        val repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
        val viewModel = FieldsteadViewModel(repo, prefs)
        compose.setContent { FieldsteadTheme { FieldsteadApp(viewModel, route.value, { route.value = null }) } }
        compose.waitUntil(10_000) { viewModel.vaultLockSettings.value.enabled && viewModel.serverConfig.value.isConfigured }
    }

    @After
    fun tearDown() {
        runBlocking {
            prefs.saveVaultLockSettings(VaultLockSettings())
            prefs.disconnectServer()
        }
        hub.stop(0)
        db.close()
    }

    private fun open(target: String) { route.value = target; compose.waitForIdle() }
    private fun appears(tag: String) = compose.waitUntilAtLeastOneExists(hasTestTag(tag), 10_000)

    @Test
    fun oneCheckOpensTheVaultAndOneReturnsToIt() {
        open(ROUTE_VAULT)
        appears("vault_password")
        compose.onNodeWithTag("vault_lock_gate_card").assertDoesNotExist()

        compose.onNodeWithTag("vault_password").performTextInput("correct horse")
        compose.onNodeWithTag("vault_submit").performClick()
        appears("vault_lock")
        compose.onNodeWithTag("vault_lock_gate_card").assertDoesNotExist()

        // Left the app and came straight back: the vault is still open, so the app's lock covers it.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        appears("vault_lock_gate_card")
        compose.onNodeWithTag("vault_lock").assertDoesNotExist()
    }

    @Test
    fun theVaultPasswordDoesNotOpenTheOtherProtectedPages() {
        open(ROUTE_VAULT)
        appears("vault_password")
        compose.onNodeWithTag("vault_password").performTextInput("correct horse")
        compose.onNodeWithTag("vault_submit").performClick()
        appears("vault_lock")
        open(ROUTE_HOUSEHOLD)
        appears("vault_lock_gate_card")
    }
}
