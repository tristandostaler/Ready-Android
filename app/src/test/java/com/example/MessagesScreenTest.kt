package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.onAllNodesWithTag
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
import com.example.data.repository.SharedPlace
import com.example.mesh.FakeAir
import com.example.mesh.FakeRadio
import com.example.nearby.FamilyKeyCode
import com.example.ui.screens.FamilyKey
import com.example.ui.screens.MessagesActions
import com.example.ui.screens.LocalOpenInAppMap
import com.example.ui.screens.MapFocus
import com.example.ui.screens.MessagesScreen
import com.example.ui.screens.MyNameDialog
import com.example.ui.screens.PlaceToSend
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
import org.junit.Assert.assertTrue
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
    fun messagesWaitWhileFamilySharingIsOff() {
        val on = MessagingSettings("Alex", "alex-1", "tcp:127.0.0.1:1", "Alex's radio", nearBluetooth = true, paused = true)
        // As the preferences give it.
        val settings = MutableStateFlow(on)
        val m = Messenger(
            context, scope, ReadyApiClient(),
            object : HubVault.Hub {
                override suspend fun reachable() = false
                override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = throw ReadyApiException("away", isNetworkError = true)
                override suspend fun saveCookie(cookie: String) = Unit
            },
            object : Messenger.Choices {
                override val settings = settings
                override suspend fun get() = settings.value
                override suspend fun hasHub() = false
                override suspend fun setRadio(address: String, name: String) = Unit
            },
            link = { error("not while it is off") }, store = MessageStore(context, folder.newFolder())
        )
        settings.value = on.copy(radio = "", radioName = "", nearBluetooth = false, kept = on)
        runBlocking { m.runRadio(); m.sendText(Chats.FAMILY, "See you at the cabin", Route.AUTO) }
        val sent = m.store.list(Chats.FAMILY, 10).single()
        assertEquals(listOf(com.example.data.local.Sent.WAITING, com.example.data.local.Sent.WAITING), listOf(sent.mesh, sent.near))
        val asked = mutableListOf<Boolean>()
        compose.setContent {
            FieldsteadTheme { MessagesScreen(m, false, emptyList(), MessagesActions(), {}, sharing = com.example.data.local.FamilySharing(true, position = true, radio = true, near = true), onSharing = { asked += it }) }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("family_sharing_switch").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, compose.onAllNodesWithText("PAUSED").fetchSemanticsNodes().size)
        compose.onNodeWithText("brings back your position, the MeshCore radio and nearby phones", substring = true).assertExists()
        saveScreen(compose, "messages_sharing_off")
        compose.onNodeWithTag("family_sharing_switch").performClick()
        compose.onNodeWithTag("chat_family").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithTag("family_sharing_resume").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(5000) { compose.onAllNodesWithText("See you at the cabin").fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "chat_sharing_off")
        compose.onNodeWithTag("family_sharing_resume").performClick()
        assertEquals(listOf(true, true), asked)
    }

    /** Chosen by hand, with a word that it is public; not offered without a radio of this kind. */
    @Test
    fun sendsByHandheldRadioOnlyWhenChosen() {
        val settings = MutableStateFlow(MessagingSettings("Alex", "alex-1", handheld = "ble:AA", handheldName = "UV5RKISS", callSign = "VA2ABC", bitchat = true))
        val m = phone(settings, FakeRadio(air, "x", 9), true)
        runBlocking { m.sendText(Chats.FAMILY, "By the Hub", Route.AUTO) }
        compose.setContent { FieldsteadTheme { MessagesScreen(m, true, emptyList(), MessagesActions(setRoute = { settings.value = settings.value.copy(messages = it) }), {}) } }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("chat_family").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("messages_handheld").performScrollTo()
        compose.onNodeWithText("UV5RKISS · VA2ABC").assertExists()
        saveScreen(compose, "messages_handheld")
        compose.onNodeWithTag("chat_family").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("By the Hub").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("handheld_note").assertDoesNotExist()
        compose.onNodeWithTag("route_PACKET").performScrollTo().performClick()
        compose.onNodeWithText("Not encrypted: anyone who listens can read it.").assertExists()
        compose.onNodeWithTag("message_text").performTextInput("By radio")
        compose.onNodeWithTag("message_send").performClick()
        compose.waitUntil(5000) { m.store.list(Chats.FAMILY, 10).size == 2 }
        val (hub, radio) = m.store.list(Chats.FAMILY, 10)
        assertEquals(listOf(com.example.data.local.Sent.NO, com.example.data.local.Sent.WAITING), listOf(hub.packet, radio.packet))
        assertEquals(List(4) { com.example.data.local.Sent.NO }, listOf(radio.hub, radio.mesh, radio.near, radio.bit))
        compose.waitUntil(5000) { compose.onAllNodesWithText("By radio").fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "chat_handheld")
    }

    /** Without a call sign nothing can be searched for, so nothing can be sent. */
    @Test
    fun asksForTheCallSignFirst() {
        val settings = MutableStateFlow(MessagingSettings("Alex", "alex-1"))
        val m = phone(settings, FakeRadio(air, "x", 9), true)
        compose.setContent { FieldsteadTheme { com.example.ui.screens.HandheldSheet(m, settings.collectAsState().value, false, MessagesActions(), {}, {}) {} } }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("handheld_search").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("handheld_search").assertIsNotEnabled()
        saveScreen(compose, "handheld_sheet_new")
        settings.value = settings.value.copy(handheld = "ble:AA", handheldName = "UV5RKISS", callSign = "VA2ABC")
        compose.waitUntil(5000) { compose.onAllNodesWithText("same family key", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("handheld_remove").assertExists()
        saveScreen(compose, "handheld_sheet")
    }

    @Test
    fun frsNeedsNoCallSign() {
        val settings = MutableStateFlow(MessagingSettings("Alex", "alex-1"))
        val m = phone(settings, FakeRadio(air, "x", 9), true)
        var sent = 0
        val sheet = mutableStateOf(true)
        compose.setContent {
            FieldsteadTheme {
                val s = settings.collectAsState().value
                if (sheet.value) com.example.ui.screens.HandheldSheet(m, s, false, MessagesActions(setFrs = { settings.value = settings.value.copy(frs = it) }, sendPositionByHandheld = { sent++ }), {}, {}) {}
                else com.example.ui.screens.HandheldNote(m, s, Chats.FAMILY, true, "word ".repeat(20)) {}
            }
        }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("handheld_frs").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("handheld_frs").performClick()
        compose.waitUntil(5000) { settings.value.frs }
        compose.onNodeWithTag("handheld_sheet").performScrollToNode(hasTestTag("handheld_search"))
        compose.onNodeWithTag("handheld_search").assertIsEnabled()
        compose.onNodeWithTag("call_sign").assertDoesNotExist()
        saveScreen(compose, "handheld_sheet_frs_new")
        settings.value = settings.value.copy(handheld = "ble:AA", handheldName = "UV5RKISS")
        compose.waitUntil(5000) { compose.onAllNodesWithTag("handheld_remove").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("handheld_sheet").performScrollToNode(hasTestTag("handheld_position_once"))
        for (gone in listOf("handheld_positions", "handheld_digipeat", "station_call")) compose.onNodeWithTag(gone).assertDoesNotExist()
        assertEquals("not by itself", 0, sent)
        saveScreen(compose, "handheld_sheet_frs")
        sheet.value = false
        compose.waitUntil(5000) { compose.onAllNodesWithText("It goes as 2 packets and takes about 1 min.", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    // A text field in a dialog never goes idle under Robolectric on the tall screen used above.
    @Test
    @Config(qualifiers = "w320dp-h470dp")
    fun changesTheName() {
        val saved = mutableListOf<String>()
        compose.setContent { FieldsteadTheme { MyNameDialog("Alex", listOf("Alex", "Sam"), { saved += it }, {}) } }
        compose.onNodeWithTag("my_name_save").assertIsNotEnabled()
        compose.onNodeWithTag("my_name").performTextReplacement(" Alexandra ")
        compose.onNodeWithTag("my_name_save").assertIsEnabled().performClick()
        assertEquals(listOf("Alexandra"), saved)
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
        compose.onNodeWithTag("messages_rename").assertExists()

        org.robolectric.Shadows.shadowOf(context.packageManager).setSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST, true)
        compose.onNodeWithTag("messages_nearby").performClick()
        compose.waitForIdle()
        saveScreen(compose, "messages_nearby_off")
        compose.onNodeWithTag("nearby_BLUETOOTH").performClick()
        compose.waitUntil(5000) { mine.value.nearBluetooth }
        assertFalse(mine.value.nearRelay)
        compose.waitForIdle()
        compose.onNodeWithTag("nearby_relay").performClick()
        compose.onNodeWithText("Share maps, documents and updates").assertExists()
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

    /** One person was written to and the other never: 1.82 and before closed here. */
    @Test
    fun listsPeopleWithAndWithoutMessages() {
        val m = phone(MutableStateFlow(MessagingSettings("Alex", "device-alex")), FakeRadio(air, "Alex radio", 1), hub = true)
        m.store["people"] = """[{"name":"Mia"},{"name":"Sam"},{"name":"Zoé"}]"""
        runBlocking { m.sendText(Chats.person("Sam"), "On my way", Route.HUB) }
        compose.setContent { FieldsteadTheme { MessagesScreen(m, true, emptyList(), MessagesActions(), {}) } }
        compose.waitUntil(5000) { compose.onAllNodesWithText("You: On my way").fetchSemanticsNodes().isNotEmpty() }
        val tops = listOf("Sam", "Mia", "Zoé").map { compose.onNodeWithTag("chat_${Chats.person(it)}").fetchSemanticsNode().positionInRoot.y }
        assertEquals("the latest conversation first, then by name", tops.sorted(), tops)
    }

    @Test
    fun aSentMessageGoesAnotherWay() {
        val m = phone(MutableStateFlow(MessagingSettings("Alex", "device-alex", nearBluetooth = true)), FakeRadio(air, "Alex radio", 1), hub = true)
        runBlocking { m.sendText(Chats.FAMILY, "Meet at the bridge", Route.NEARBY) }
        compose.setContent { FieldsteadTheme { MessagesScreen(m, true, emptyList(), MessagesActions(), {}) } }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("chat_family").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("chat_family").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("Meet at the bridge").fetchSemanticsNodes().isNotEmpty() }
        // The list scrolls to it first.
        Thread.sleep(300); compose.waitForIdle()
        compose.onNodeWithText("Meet at the bridge").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithTag("send_by_HUB").fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "messages_send_by")
        compose.onNodeWithTag("send_by_HUB").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("waiting for the Hub", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("send_by_HUB").assertDoesNotExist()
        val sent = m.store.list(Chats.FAMILY, 10).single()
        assertEquals(listOf(com.example.data.local.Sent.WAITING, com.example.data.local.Sent.NO, "HUB"), listOf(sent.hub, sent.near, sent.route))
    }

    /** The family and a stranger over Bitchat: what the page says, and that the stranger can be given a name. */
    @Test
    fun writesOverBitchat() {
        val mine = MutableStateFlow(MessagingSettings("Alex", "device-alex", bitchat = true))
        val a = phone(mine, FakeRadio(air, "Alex radio", 1), hub = false)
        val b = phone(MutableStateFlow(MessagingSettings("Zoé", "device-zoe", bitchat = true)), FakeRadio(air, "Zoé radio", 2), hub = false)
        val c = phone(MutableStateFlow(MessagingSettings("Someone", "device-c", bitchat = true, bitName = "grandma")), FakeRadio(air, "c", 3), hub = false).apply { store["channel"] = "cd".repeat(16) }
        val around = com.example.bitchat.FakeAirwaves(scope)
        for (m in listOf(a, b, c)) scope.launch { m.bitchat.run() }
        around.connect(a.bitchat.mesh, b.bitchat.mesh); around.connect(a.bitchat.mesh, c.bitchat.mesh)
        compose.setContent { FieldsteadTheme { MessagesScreen(a, false, emptyList(), MessagesActions(setBitchat = { mine.value = mine.value.copy(bitchat = it) }), {}) } }
        fun shown(text: String, part: Boolean = false) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = part).fetchSemanticsNodes().isNotEmpty() }
        shown("2 IN REACH")
        val stranger = Chats.bitchat(c.bitchat.mesh.me.fingerprint)
        runBlocking { c.sendText(Chats.bitchat(a.bitchat.mesh.me.fingerprint), "It is me, from the cabin", Route.BITCHAT); b.sendText(Chats.FAMILY, "Nearly home", Route.BITCHAT); c.sendText(Chats.PUBLIC, "Is the road open?", Route.BITCHAT) }
        shown("It is me, from the cabin"); shown("Nearly home", part = true); shown("Is the road open?", part = true)
        compose.waitForIdle(); saveScreen(compose, "bitchat_list")
        compose.onNodeWithTag("messages_bitchat").performClick()
        shown("In reach now"); shown("Your family, with Ready", part = true)
        compose.waitForIdle(); saveScreen(compose, "bitchat_sheet")
        compose.onNodeWithTag("bitchat_write_${c.bitchat.mesh.me.id}").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithTag("bitchat_link").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("message_text").performTextInput("Good to hear from you")
        compose.onNodeWithTag("message_send").performClick()
        shown("Bitchat, received", part = true)
        compose.waitForIdle(); saveScreen(compose, "bitchat_stranger")
        runBlocking { a.bitchat.link(c.bitchat.mesh.me.fingerprint, "Grandma") }
        assertEquals(listOf("It is me, from the cabin", "Good to hear from you"), a.store.list(Chats.person("Grandma"), 10).map { it.text })
        assertTrue(a.store.list(stranger, 10).isEmpty())
    }

    @Test
    fun partsOfTheListOpenAndClose() {
        val m = phone(MutableStateFlow(MessagingSettings("Alex", "device-alex", bitchat = true)), FakeRadio(air, "Alex radio", 1), hub = false)
        fun heard(chat: String, title: String, n: Int) { m.store.add(com.example.data.local.ChatMessage(0, chat, "$chat$n", false, title, 1_790_000_000L + n, "Hello $n", null, com.example.data.local.Sent.NO, com.example.data.local.Sent.NO, "", false, ""), title) }
        for (i in 1..12) heard("m:" + "%02x".format(i).repeat(6), "Contact $i", i)
        heard(Chats.PUBLIC, "Everyone around", 20); heard(Chats.bitchat("ab".repeat(32)), "anon1#abab", 21); heard("c:hikers", "Hikers", 30)
        val shown = mutableStateOf(true)
        compose.setContent { FieldsteadTheme { if (shown.value) MessagesScreen(m, false, emptyList(), MessagesActions(), {}) } }
        fun there(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        fun list() = compose.onNodeWithTag("messages_list")
        compose.waitUntil(5000) { there("messages_list") && there("part_meshcore") || runCatching { list().performScrollToNode(hasTestTag("part_meshcore")) }.isSuccess }
        // From far down, its title is still there to close it.
        list().performScrollToNode(hasTestTag("chat_m:" + "0c".repeat(6)))
        compose.waitForIdle(); saveScreen(compose, "messages_parts_open")
        compose.onNodeWithTag("part_meshcore").assertIsDisplayed().performClick()
        compose.waitUntil(5000) { m.store.folded() == setOf("meshcore") && !there("chat_m:" + "0c".repeat(6)) }
        list().performScrollToNode(hasTestTag("part_bitchat"))
        compose.onNodeWithTag("part_bitchat").performClick()
        compose.waitUntil(5000) { m.store.folded() == setOf("meshcore", "bitchat") && !there("chat_${Chats.PUBLIC}") }
        list().performScrollToNode(hasTestTag("chat_c:hikers"))
        compose.onNodeWithTag("part_meshcore").assert(hasAnyDescendant(hasText("12")) or hasText("12", substring = true))
        compose.waitForIdle(); saveScreen(compose, "messages_parts_closed")
        // The same after the page was left.
        shown.value = false; compose.waitForIdle(); shown.value = true
        compose.waitUntil(5000) { runCatching { list().performScrollToNode(hasTestTag("chat_c:hikers")) }.isSuccess }
        assertFalse(there("chat_${Chats.PUBLIC}"))
        compose.onNodeWithTag("part_bitchat").performClick()
        compose.waitUntil(5000) { runCatching { list().performScrollToNode(hasTestTag("chat_${Chats.PUBLIC}")) }.isSuccess }
        // And on a new phone.
        val copy = MessageStore(context, folder.newFolder()).apply { import(m.store.export()) }
        assertEquals(setOf("meshcore"), copy.folded()); copy.close()
    }

    @Test
    fun sendsPlacesAndReacts() {
        val mine = MutableStateFlow(MessagingSettings("Alex", "device-alex", "tcp:a:1", "", Route.MESH, Route.MESH))
        val a = phone(mine, FakeRadio(air, "Alex radio", 1), hub = false)
        val b = phone(MutableStateFlow(MessagingSettings("Zoé", "device-zoe", "tcp:b:1", "", Route.MESH, Route.MESH)), FakeRadio(air, "Zoé radio", 2), hub = false)
        scope.launch { a.runRadio(200) }; scope.launch { b.runRadio(200) }
        val shared = mutableStateOf<SharedPlace?>(SharedPlace(45.51, -73.57, "Dock"))
        var chooses = 0
        val saved = mutableListOf<SharedPlace>(); val opened = mutableListOf<MapFocus>()
        val cabin = PlaceToSend("wp7", "Waypoint", SharedPlace(45.5017, -73.5673, "Cabin"))
        compose.setContent {
            FieldsteadTheme {
                CompositionLocalProvider(LocalOpenInAppMap provides { opened += it }) {
                    MessagesScreen(
                        a, hubConfigured = false, names = listOf("Alex", "Zoé"), onBack = {}, actions = MessagesActions(), places = listOf(cabin),
                        toSend = shared.value, onTaken = { shared.value = null }, onChooseOnMap = { chooses++ }, onSaveWaypoint = { saved += it }
                    )
                }
            }
        }
        compose.waitUntil(5000) { a.radio.value.status == RadioState.Status.ON && b.radio.value.status == RadioState.Status.ON }
        fun texts(m: Messenger) = m.store.list(Chats.FAMILY, 20).map { it.text }

        // A place from the map: first to whom, then it waits in the message.
        compose.waitUntil(5000) { compose.onAllNodesWithText("Choose who to send Dock to.").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle(); saveScreen(compose, "messages_place_who")
        compose.onNodeWithTag("chat_family").performClick()
        compose.onNodeWithTag("message_place").assertExists()
        compose.onNodeWithTag("message_text").performTextInput("Hey all, join me at the dock")
        compose.onNodeWithTag("message_send").assertIsEnabled().performClick()
        compose.waitUntil(8000) { texts(b) == listOf("Hey all, join me at the dock\nm:45.510000,-73.570000|Dock|poi") }
        compose.onNodeWithTag("message_place").assertDoesNotExist()

        // One of the household's own places, with an emoji.
        compose.onNodeWithTag("message_attach").performClick()
        compose.onNodeWithTag("attach_place").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("place_search").performTextInput("45.6, -73.7")
        compose.onNodeWithTag("place_typed").assertExists()
        compose.onNodeWithTag("place_search").performTextClearance()
        compose.waitForIdle(); saveScreen(compose, "messages_place_choose")
        compose.onNodeWithTag("place_wp7").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("message_emojis").performClick()
        compose.onNodeWithTag("emoji_😀").performClick()
        compose.waitForIdle(); saveScreen(compose, "messages_compose")
        compose.onNodeWithTag("message_send").performClick()
        compose.waitUntil(8000) { texts(b).lastOrNull() == "😀\nm:45.501700,-73.567300|Cabin|poi" }

        runBlocking {
            b.sendText(Chats.FAMILY, "I am at 45.5200, -73.5800, see you", Route.MESH)
            b.react(b.store.list(Chats.FAMILY, 20).first(), "👍", Route.MESH)
        }
        compose.waitUntil(8000) { compose.onAllNodesWithTag("reaction_👍").fetchSemanticsNodes().isNotEmpty() && texts(a).size == 4 }
        // The same one again adds to it, then takes it back.
        compose.onNodeWithTag("reaction_👍").performScrollTo().performClick()
        compose.waitUntil(8000) { texts(b).count { it.startsWith("r:") && it.endsWith(":00") } == 2 }
        Thread.sleep(300); compose.waitForIdle(); saveScreen(compose, "messages_reactions")
        compose.onNodeWithTag("reaction_👍").performClick()
        compose.waitUntil(8000) { texts(b).last().endsWith(":ff") }

        compose.onAllNodesWithText("Show on the map")[1].performScrollTo().performClick()
        compose.onAllNodesWithText("Show on the map")[0].performScrollTo().performClick()
        assertEquals("its own marker for a place of the household", setOf("wp7" to "Cabin", null to "Dock"), opened.map { it.key to it.label }.toSet())
        compose.onNodeWithText("Save waypoint").performScrollTo().performClick()
        assertEquals(listOf(SharedPlace(45.51, -73.57, "Dock")), saved)
        compose.onNodeWithTag("message_attach").performClick()
        compose.onNodeWithTag("attach_place").performClick()
        compose.onNodeWithTag("place_on_map").performClick()
        assertEquals(1, chooses)
    }

    @Test
    fun scansTheFamilyKey() {
        val a = phone(MutableStateFlow(MessagingSettings()), FakeRadio(air, "Alex radio", 1), hub = false)
        val old = a.channelKey()
        val new = "0123456789abcdef".repeat(2)
        val said = mutableListOf<String>()
        var read: (String) -> Unit = {}
        compose.setContent { FieldsteadTheme { FamilyKey(a, MessagingSettings(), false, MessagesActions(onToast = { said += it })) { _, r -> read = r } } }
        fun scan(text: String) { compose.onNodeWithTag("family_key_scan").performClick(); compose.waitForIdle(); compose.runOnIdle { read(text) } }

        compose.onNodeWithTag("family_key_show").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText(old.chunked(4).joinToString(" ")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Code with the family's key").assertExists()
        saveScreen(compose, "messages_family_key")
        compose.onNodeWithText("Close").performClick()

        scan("https://example.com")
        compose.waitUntil(5000) { said.lastOrNull() == "That is not a family key of Ready" }
        scan(FamilyKeyCode.of(old))
        compose.waitUntil(5000) { said.lastOrNull() == "This phone already has that key" }

        scan(FamilyKeyCode.of(new))
        compose.waitUntil(5000) { compose.onAllNodesWithText("Use the scanned key?").fetchSemanticsNodes().isNotEmpty() }
        assertEquals("nothing changes before the user says so", old, a.channelKey())
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(old, a.channelKey())
        scan(FamilyKeyCode.of(new))
        compose.waitUntil(5000) { compose.onAllNodesWithText("Use the scanned key?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("family_key_use").performClick()
        compose.waitUntil(5000) { a.channelKey() == new }
    }

    @Test
    fun readsOnlyFamilyKeyCodes() {
        val key = "0123456789abcdef".repeat(2)
        assertEquals(key, FamilyKeyCode.parse(FamilyKeyCode.of(key)))
        assertEquals(key, FamilyKeyCode.parse(" READY-FAMILY:${key.uppercase()}\n"))
        for (other in listOf("", key, "ready-family:", "ready-family:${key}0", "ready-family:${"g".repeat(32)}", "http://192.168.1.2:47392/#c=ABCD")) assertEquals(other, null, FamilyKeyCode.parse(other))
        // What a camera would see.
        val squares = com.example.nearby.ShareLink.qr(FamilyKeyCode.of(key))
        val n = squares.size + 8
        val bits = com.google.zxing.common.BitMatrix(n * 4)
        for (y in squares.indices) for (x in squares.indices) if (squares[y][x]) bits.setRegion((x + 4) * 4, (y + 4) * 4, 4, 4)
        val pixels = IntArray(n * 4 * n * 4) { if (bits.get(it % (n * 4), it / (n * 4))) -0x1000000 else -1 }
        val seen = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(n * 4, n * 4, pixels)))
        assertEquals(key, FamilyKeyCode.parse(com.google.zxing.qrcode.QRCodeReader().decode(seen).text))
    }
}
