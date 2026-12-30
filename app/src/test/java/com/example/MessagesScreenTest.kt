package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MessageStore
import com.example.data.local.MessagingSettings
import com.example.data.local.ServerConfig
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import com.example.data.repository.Chats
import com.example.data.repository.HubVault
import com.example.data.repository.Messenger
import com.example.data.repository.RadioState
import com.example.data.repository.Route
import com.example.mesh.FakeAir
import com.example.mesh.FakeRadio
import com.example.ui.screens.MessagesActions
import com.example.ui.screens.MessagesScreen
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Messages page of a phone with a radio, whose Hub is out of reach. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessagesScreenTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val air = FakeAir()
    @After fun end() = scope.cancel()

    private fun phone(settings: MutableStateFlow<MessagingSettings>, radio: FakeRadio, hub: Boolean) = Messenger(
        context, scope, ReadyApiClient(),
        object : HubVault.Hub {
            override suspend fun reachable() = false
            override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = throw ReadyApiException("away", isNetworkError = true)
            override suspend fun saveCookie(cookie: String) = Unit
        },
        object : Messenger.Choices {
            override val settings = settings
            override suspend fun get() = settings.value
            override suspend fun hasHub() = hub
            override suspend fun setRadio(address: String, name: String) { settings.value = settings.value.copy(radio = address, radioName = name) }
        },
        link = { radio.link() }, pieceEvery = 5, askAfter = 1000, store = MessageStore(context, folder.newFolder())
    ).apply { store["channel"] = "ab".repeat(16) }

    private fun picture(): Uri {
        val b = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        for (y in 0 until 600) for (x in 0 until 800) b.setPixel(x, y, -0x1000000 or ((x / 4) shl 16) or ((y / 3) shl 8) or 0x60)
        return Uri.fromFile(File(folder.root, "camp.png").apply { outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } })
    }

    @Test
    fun writesToTheFamilyByRadio() {
        val mine = MutableStateFlow(MessagingSettings())
        val a = phone(mine, FakeRadio(air, "Alex radio", 1), hub = true)
        val b = phone(MutableStateFlow(MessagingSettings("Zoé", "device-zoe", "tcp:b:1", "", Route.MESH, Route.MESH)), FakeRadio(air, "Zoé radio", 2), hub = false)
        var route: Route? = null
        compose.setContent {
            FieldsteadTheme {
                MessagesScreen(
                    a, hubConfigured = true, names = listOf("Alex", "Zoé"), onBack = {},
                    actions = MessagesActions(
                        setName = { mine.value = mine.value.copy(name = it, deviceId = "device-alex") },
                        setRadio = { address, name -> mine.value = mine.value.copy(radio = address, radioName = name) },
                        setNearby = { b, w -> mine.value = mine.value.copy(nearBluetooth = b, nearWifi = w) },
                        setNearRelay = { mine.value = mine.value.copy(nearRelay = it) },
                        setRoute = { route = it; mine.value = mine.value.copy(messages = it) }
                    )
                )
            }
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).apply {
            setSystemFeature(android.content.pm.PackageManager.FEATURE_BLUETOOTH_LE, true); setSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_DIRECT, true)
        }
        org.robolectric.Shadows.shadowOf(context as android.app.Application).grantPermissions(*com.example.nearby.NearSupport.permissions(com.example.nearby.Way.BLUETOOTH).toTypedArray())
        compose.onNodeWithTag("messages_start").assertIsNotEnabled()
        compose.onNodeWithText("Alex").performClick()
        compose.onNodeWithTag("messages_start").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Connect a radio").fetchSemanticsNodes().isNotEmpty() }

        org.robolectric.Shadows.shadowOf(context.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST, true)
        compose.onNodeWithTag("messages_nearby").performClick()
        compose.waitForIdle()
        saveScreen(compose, "messages_nearby_off")
        compose.onNodeWithTag("nearby_BLUETOOTH").performClick()
        compose.waitUntil(5000) { mine.value.nearBluetooth }
        assertFalse(mine.value.nearRelay)
        compose.waitForIdle()
        compose.onNodeWithTag("nearby_relay").performClick()
        compose.waitUntil(5000) { mine.value.relays }
        a.nearby.problem(com.example.nearby.Way.BLUETOOTH, "Bluetooth is turned off.")
        a.nearby.sawOtherKey()
        compose.waitUntil(5000) { compose.onAllNodesWithText("it has another family key", substring = true).fetchSemanticsNodes().size == 2 }
        compose.waitForIdle()
        saveScreen(compose, "messages_nearby")
        a.nearby.problem(com.example.nearby.Way.BLUETOOTH, "")
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
        compose.onNodeWithTag("messages_radio").performClick()
        compose.waitForIdle()
        saveScreen(compose, "messages_radio_new")
        compose.onNodeWithTag("radio_wifi_search").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Wi-Fi network first", substring = true).fetchSemanticsNodes().isNotEmpty() || compose.onAllNodesWithText("No radio found", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("radio_address").performTextInput("radio.local:5000")
        compose.onNodeWithTag("radio_connect").performClick()
        compose.waitUntil(5000) { mine.value.radio == "tcp:radio.local:5000" }
        scope.launch { a.runRadio(200) }; scope.launch { b.runRadio(200) }
        compose.waitUntil(5000) { a.radio.value.status == RadioState.Status.ON && b.radio.value.status == RadioState.Status.ON }
        compose.waitUntil(15_000) { a.store["people"].orEmpty().contains("Zoé radio") && b.store["people"].orEmpty().contains("Alex radio") }
        compose.waitForIdle()
        saveScreen(compose, "messages_radio")
        // Off-grid and back; the other radio stays where it is.
        compose.onNodeWithTag("preset_Off-grid 918").performScrollTo().performClick()
        compose.waitForIdle()
        saveScreen(compose, "messages_preset_use")
        compose.onNodeWithTag("preset_confirm").performClick()
        compose.waitUntil(5000) { a.radio.value.tuning?.freqKhz == 918000L && compose.onAllNodesWithText("Before the last change").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("preset_new").performScrollTo()
        compose.waitForIdle()
        saveScreen(compose, "messages_presets")
        compose.onNodeWithTag("preset_new").performClick()
        compose.onNodeWithTag("preset_name").performTextInput("Cabin")
        compose.waitForIdle()
        saveScreen(compose, "messages_preset_new")
        compose.onNodeWithTag("preset_save").performScrollTo().performClick()
        compose.waitUntil(5000) { a.store.radioPresets().any { it.name == "Cabin" && it.tuning.repeat } }
        compose.onNodeWithTag("preset_Before the last change").performScrollTo().performClick()
        compose.onNodeWithTag("preset_confirm").performClick()
        compose.waitUntil(5000) { a.radio.value.tuning?.freqKhz == 910525L }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()

        compose.onNodeWithTag("chat_family").performClick()
        compose.onNodeWithTag("message_send").assertIsNotEnabled()
        compose.onNodeWithTag("message_text").performTextInput("The power is out, are you ok?")
        compose.onNodeWithTag("message_send").assertIsEnabled().performClick()
        compose.waitUntil(5000) { b.store.list(Chats.FAMILY, 10).size == 1 }
        runBlocking { b.sendText(Chats.FAMILY, "Yes! We are at the camp", Route.MESH); b.sendText(Chats.FAMILY, "m:45.5017,-73.5673|Camp|", Route.MESH); b.sendFile(Chats.FAMILY, picture(), Route.MESH).getOrThrow() }
        compose.waitUntil(20_000) { a.store.list(Chats.FAMILY, 10).any { it.file != null } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Show on the map").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Yes! We are at the camp").assertExists()
        Thread.sleep(300); compose.waitForIdle()
        saveScreen(compose, "messages_chat")
        compose.onNodeWithTag("route_BOTH").performClick()
        compose.waitUntil(5000) { route == Route.BOTH }
        compose.onNodeWithText("The power is out, are you ok?").performClick()
        compose.waitForIdle()
        saveScreen(compose, "messages_about")
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        runBlocking { b.sendText(Chats.person("Alex"), "Call me by radio", Route.MESH) }
        compose.waitUntil(10_000) { a.store.chats().any { it.chat == Chats.person("Zoé") && it.unread == 1 } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Call me by radio").fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "messages_list")
        assertEquals(1, a.store.chats().sumOf { it.unread })
    }
}
