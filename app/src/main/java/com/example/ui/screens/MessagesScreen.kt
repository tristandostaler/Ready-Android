package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Surface
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.data.local.ChatInfo
import com.example.data.local.ChatMessage
import com.example.data.local.FamilySharing
import com.example.data.local.MessagingSettings
import com.example.data.local.Sent
import com.example.data.repository.Chats
import com.example.data.repository.HubMessaging
import com.example.data.repository.Conversation
import com.example.data.repository.Messenger
import com.example.data.repository.Person
import com.example.data.repository.RadioState
import com.example.data.repository.Reaction
import com.example.data.repository.RichMessages
import com.example.data.repository.SharedPlace
import com.example.data.repository.Route
import com.example.mesh.BleLink
import com.example.mesh.RadioAddress
import com.example.mesh.RadioPreset
import com.example.mesh.RadioPresets
import com.example.mesh.RadioTuning
import com.example.mesh.UsbRadios
import com.example.mesh.WifiRadios
import com.example.nearby.FamilyKeyCode
import com.example.nearby.NearPeer
import com.example.nearby.NearSupport
import com.example.nearby.ShareLink
import com.example.nearby.Way
import com.example.notifications.MessageNotifier
import com.example.ui.components.ZoomPicture
import com.example.ui.components.PhotoTrip
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.copyOnLongPress
import com.example.ui.components.readyAmbientBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

/** What the page can change besides messages. */
class MessagesActions(
    val setName: suspend (String) -> Unit = {},
    /** Address and name; empty for none. */
    val setRadio: suspend (String, String) -> Unit = { _, _ -> },
    val setRoute: suspend (Route) -> Unit = {},
    /** Bluetooth, Wi-Fi Direct. */
    val setNearby: suspend (Boolean, Boolean) -> Unit = { _, _ -> },
    /** Address and name; empty for none. */
    val setHandheld: suspend (String, String) -> Unit = { _, _ -> },
    val setCallSign: suspend (String) -> Unit = {},
    val setDigipeat: suspend (Boolean) -> Unit = {},
    val setHandheldPositions: (Boolean) -> Unit = {},
    /** FRS or GMRS instead of amateur radio. */
    val setFrs: suspend (Boolean) -> Unit = {},
    val sendPositionByHandheld: () -> Unit = {},
    val setNearRelay: suspend (Boolean) -> Unit = {},
    val setNearFiles: suspend (Boolean) -> Unit = {},
    val setBitchat: suspend (Boolean) -> Unit = {},
    /** The name everyone with Bitchat sees; empty for a made-up one. */
    val setBitName: suspend (String) -> Unit = {},
    val onToast: (String) -> Unit = {}
)

private const val OTHER_KEY = "A phone with Ready is near, but it has another family key. If it is your family's, open Nearby phones on both: show the key on one and scan it with the other."

private fun clock(time: Long): String {
    val day = DateFormat.getDateInstance(DateFormat.MEDIUM)
    val d = Date(time * 1000)
    return (if (day.format(d) == day.format(Date())) "" else day.format(d) + " ") + DateFormat.getTimeInstance(DateFormat.SHORT).format(d)
}

private fun failed(m: ChatMessage) = m.mine && listOf(m.hub, m.mesh, m.near, m.bit, m.packet).let { all -> Sent.FAILED in all && Sent.CONFIRMED !in all }

/** Android's page of the app's notifications; it also works after the question was refused, when Android no longer asks. */
private fun notificationSettings(context: Context) =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

/** What happened to a message this phone sent. */
internal fun sentText(m: ChatMessage): String {
    val parts = listOfNotNull(
        when (m.hub) { Sent.CONFIRMED -> "Hub ✓"; Sent.WAITING -> "waiting for the Hub"; Sent.FAILED -> "not sent by the Hub"; else -> null },
        when (m.mesh) { Sent.CONFIRMED -> "MeshCore, received"; Sent.SENT -> if (m.chat == Chats.FAMILY || m.chat.startsWith("c:")) "MeshCore, sent" else "MeshCore, waiting for confirmation"; Sent.WAITING -> "waiting for the radio"; Sent.FAILED -> "not confirmed by MeshCore"; else -> null },
        when (m.near) {
            Sent.CONFIRMED -> "Nearby, received"
            Sent.SENT -> if (m.chat == Chats.FAMILY) "Nearby ✓" else "Nearby, on its way"
            // Not worth a word when it went another way.
            Sent.WAITING -> if (m.hub == Sent.CONFIRMED || m.mesh == Sent.CONFIRMED || m.mesh == Sent.SENT) null else "waiting for a phone nearby"
            Sent.FAILED -> "no phone came near"
            else -> null
        },
        when (m.bit) {
            Sent.CONFIRMED -> if (m.chat == Chats.FAMILY) "Bitchat ✓" else "Bitchat, received"
            Sent.SENT -> if (m.chat == Chats.PUBLIC) "Bitchat, sent" else "Bitchat, received by some"
            Sent.WAITING -> if (m.hub == Sent.CONFIRMED || m.mesh == Sent.CONFIRMED || m.mesh == Sent.SENT || m.near == Sent.CONFIRMED) null else "waiting for them on Bitchat"
            Sent.FAILED -> "not confirmed by Bitchat"
            else -> null
        },
        when (m.packet) {
            // In the family, the first one who has it says so.
            Sent.CONFIRMED -> if (m.chat == Chats.FAMILY) "Handheld, someone received it" else "Handheld, received"
            Sent.SENT -> "Handheld, waiting for confirmation"
            Sent.ONCE -> "Handheld, sent once"
            Sent.WAITING -> "waiting for the handheld radio"
            Sent.FAILED -> "not confirmed by handheld"
            else -> null
        }
    )
    return parts.joinToString(" · ")
}

/** Messages with the family, one person, a radio contact or someone with Bitchat, by the Hub, by MeshCore, by Bitchat, by handheld radio and from phone to phone. */
@Composable
fun MessagesScreen(messenger: Messenger, hubConfigured: Boolean, names: List<String>, actions: MessagesActions, onBack: () -> Unit, startChat: String? = null, modifier: Modifier = Modifier,
    sharing: FamilySharing = FamilySharing(), onSharing: (Boolean) -> Unit = {},
    /** What the household has on the map. */
    places: List<PlaceToSend> = emptyList(),
    /** A place chosen on the map, for the next message. [onTaken]: it is in it. */
    toSend: SharedPlace? = null, onTaken: () -> Unit = {}, onChooseOnMap: () -> Unit = {}, onSaveWaypoint: (SharedPlace) -> Unit = {}
) {
    val context = LocalContext.current
    val settings by messenger.settings.collectAsState(null)
    val chats by messenger.chats.collectAsState(emptyList())
    val people by messenger.people.collectAsState(emptyList())
    val radio by messenger.radio.collectAsState()
    val hub by messenger.hubState.collectAsState()
    var chat by rememberSaveable { mutableStateOf(startChat) }
    // A notification of another conversation, tapped while this page is open.
    var started by rememberSaveable { mutableStateOf(startChat) }
    if (started != startChat) { started = startChat; chat = startChat }
    var place by rememberSaveable(stateSaver = PlaceSaver) { mutableStateOf<SharedPlace?>(null) }
    fun setPlace(p: SharedPlace?) { place = p }
    LaunchedEffect(toSend) { if (toSend != null) { setPlace(toSend); onTaken() } }
    var radioSheet by rememberSaveable { mutableStateOf(false) }
    var nearSheet by rememberSaveable { mutableStateOf(false) }
    var handheldSheet by rememberSaveable { mutableStateOf(false) }
    var bitSheet by rememberSaveable { mutableStateOf(false) }
    val peers by messenger.nearby.peers.collectAsState()
    val nearProblems by messenger.nearby.problems.collectAsState()
    val otherKey by messenger.nearby.otherKey.collectAsState()

    // While the page is on screen, what is new on the Hub shows within seconds.
    LifecycleResumeEffect(chat) {
        messenger.open = chat
        chat?.let { MessageNotifier.clear(context, it) }
        onPauseOrDispose { messenger.open = null }
    }
    LaunchedEffect(Unit) { while (true) { messenger.refresh(); delay(5000) } }

    // What was chosen, also while family sharing is off.
    val s = settings?.chosen ?: return
    val title = when (val c = chat) { null -> "Messages"; else -> chatTitle(c, chats, people, radio) }
    BackHandler(chat != null && startChat == null) { chat = null }
    Scaffold(
        modifier = modifier.fillMaxSize().readyAmbientBackground(), containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = { SubPageTopBar(title) { if (chat != null && startChat == null) chat = null else onBack() } }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            val c = chat
            if (c != null && s.ready) Column {
                if (s.paused && (s.radio.isNotEmpty() || s.near || s.bitchat || s.handheld.isNotEmpty())) SharingOffNote("Family sharing is off. What goes by radio, Bitchat or nearby phones waits until you turn it on.", { onSharing(true) }, Modifier.padding(horizontal = 12.dp))
                if (Chats.onBitchat(c)) BitchatNote(messenger, c, title, (people.map { it.name } + names).distinct().filter { it != s.name }) { to -> if (to.isNotEmpty()) chat = to else if (startChat == null) chat = null else onBack() }
                ChatPane(messenger, c, s, hubConfigured, chats.find { it.chat == c }, actions, onRadio = { radioSheet = true }, onNearby = { nearSheet = true }, onBitchat = { bitSheet = true }, onHandheld = { handheldSheet = true }, PlaceActions(place, ::setPlace, places, onChooseOnMap, onSaveWaypoint))
            }
            else ChatList(place, { setPlace(null) }, s, chats, people, radio, hub, hubConfigured, names, peers, nearProblems, otherKey > 0, actions, sharing, onSharing, onOpen = { chat = it }, onRadio = { radioSheet = true }, onNearby = { nearSheet = true }, onBitchat = { bitSheet = true }, bitRow = { BitchatRow(messenger, s) }, messenger = messenger) { HandheldWay(messenger, s) { handheldSheet = true } }
        }
    }
    if (radioSheet) RadioSheet(messenger, s, radio, hubConfigured, actions, { onSharing(true) }) { radioSheet = false }
    if (nearSheet) NearbySheet(messenger, s, peers, nearProblems, hubConfigured, actions, { onSharing(true) }) { nearSheet = false }
    if (handheldSheet) HandheldSheet(messenger, s, hubConfigured, actions, { onSharing(true) }, { handheldSheet = false; chat = it }) { handheldSheet = false }
    if (bitSheet) BitchatSheet(messenger, s, (people.map { it.name } + names).distinct().filter { it != s.name }, actions, { onSharing(true) }, { bitSheet = false; chat = it }) { bitSheet = false }
}

private fun chatTitle(chat: String, chats: List<ChatInfo>, people: List<Person>, radio: RadioState) = when {
    chat == Chats.FAMILY -> "Family"
    chat.startsWith(Chats.APRS) -> chat.removePrefix(Chats.APRS)
    chat == Chats.PUBLIC -> com.example.data.repository.BitchatMessages.PUBLIC_TITLE
    else -> people.find { Chats.person(it.name) == chat }?.name ?: radio.contacts.find { Chats.radio(it.key) == chat }?.name ?: chats.find { it.chat == chat }?.title ?: "Messages"
}

@Composable
private fun ChatList(
    place: SharedPlace?, onDropPlace: () -> Unit, s: MessagingSettings, chats: List<ChatInfo>, people: List<Person>, radio: RadioState, hub: HubMessaging, hubConfigured: Boolean, names: List<String>,
    peers: List<NearPeer>, nearProblems: Map<Way, String>, otherKey: Boolean, actions: MessagesActions, sharing: FamilySharing, onSharing: (Boolean) -> Unit, onOpen: (String) -> Unit, onRadio: () -> Unit, onNearby: () -> Unit, onBitchat: () -> Unit, bitRow: @Composable () -> Unit, messenger: Messenger, handheld: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var notified by remember { mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) { notified = NotificationManagerCompat.from(context).areNotificationsEnabled(); onPauseOrDispose { } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notified = NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val closed by messenger.folded.collectAsState(null)
    LazyColumn(Modifier.fillMaxSize().widthIn(max = 840.dp).testTag("messages_list"), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!s.ready) {
            item(key = "name") {
                var name by rememberSaveable { mutableStateOf(s.name) }
                ReadyCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Write to your family", style = MaterialTheme.typography.titleMedium)
                        Text("Messages go through your Hub, or without internet through a MeshCore radio, Bitchat, a handheld radio or from phone to phone. Choose the name the others see.", color = muted)
                        OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth().testTag("messages_name"))
                        if (names.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(names) { n -> FilterChip(name == n, { name = n }, { Text(n) }) } }
                        Button({
                            scope.launch { actions.setName(name) }
                            // Without it, Android 13 and later show nothing when a message comes.
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notified) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }, enabled = name.isNotBlank(), modifier = Modifier.testTag("messages_start")) { Text("Start") }
                    }
                }
            }
            return@LazyColumn
        }
        place?.let { place -> item(key = "place") {
            ReadyCard(Modifier.fillMaxWidth().testTag("messages_place")) {
                Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Choose who to send ${place.label.ifEmpty { coords(place) }} to.", Modifier.weight(1f).padding(vertical = 12.dp))
                    TextButton(onDropPlace) { Text("Cancel") }
                }
            }
        } }

        if (!notified) item(key = "notifications_off") {
            ReadyCard(Modifier.fillMaxWidth().testTag("messages_notifications_off")) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Notifications are off", style = MaterialTheme.typography.titleSmall)
                    Text("Android does not let Ready tell you when a message comes. Allow notifications in Android's settings.", style = MaterialTheme.typography.bodySmall, color = muted)
                    OutlinedButton({ runCatching { context.startActivity(notificationSettings(context)) } }) { Text("Open the settings") }
                }
            }
        }
        if (sharing.any) item(key = "family_sharing") { FamilySharingCard(sharing, onSharing) }
        item(key = "ways") {
            var renaming by rememberSaveable { mutableStateOf(false) }
            if (renaming) MyNameDialog(s.name, names, onSave = { renaming = false; scope.launch { actions.setName(it) } }) { renaming = false }
            ReadyCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Your name", style = MaterialTheme.typography.titleSmall)
                            Text(s.name, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        TextButton({ renaming = true }, Modifier.testTag("messages_rename")) { Text("Change") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Hub", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        if (!hubConfigured) ReadyBadge("NOT SET UP") else if (hub.reachable) ReadyBadge("CONNECTED", ReadyTone.GREEN) else ReadyBadge("OUT OF REACH", ReadyTone.YELLOW)
                    }
                    if (hubConfigured && hub.error.isNotEmpty()) Text(hub.error, style = MaterialTheme.typography.bodySmall, color = muted)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("MeshCore radio", style = MaterialTheme.typography.titleSmall)
                            if (s.radio.isNotEmpty()) Text(s.radioName, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        RadioBadge(s, radio)
                    }
                    if (s.radio.isNotEmpty() && radio.error.isNotEmpty()) Text(radio.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onRadio, Modifier.testTag("messages_radio")) { Text(if (s.radio.isEmpty()) "Connect a radio" else "Radio and family channel") }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Nearby phones", style = MaterialTheme.typography.titleSmall)
                            if (s.near && peers.isNotEmpty()) Text(peers.map { it.name.ifBlank { "A phone" } }.distinct().joinToString(), style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                        if (!s.near) ReadyBadge("OFF") else if (s.paused) ReadyBadge("PAUSED", ReadyTone.YELLOW) else if (peers.isEmpty()) ReadyBadge("SEARCHING", ReadyTone.BLUE) else ReadyBadge("${peers.distinctBy { it.dev }.size} IN REACH", ReadyTone.GREEN)
                    }
                    if (s.near && !s.paused && peers.isEmpty() && otherKey) Text(OTHER_KEY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    if (s.near && !s.paused) nearProblems.values.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    OutlinedButton(onNearby, Modifier.testTag("messages_nearby")) { Text(if (s.near) "Nearby phones" else "Use nearby phones") }
                    bitRow()
                    OutlinedButton(onBitchat, Modifier.testTag("messages_bitchat")) { Text(if (s.bitchat) "Bitchat" else "Use Bitchat") }
                    handheld()
                }
            }
        }
        val family = chats.find { it.chat == Chats.FAMILY } ?: ChatInfo(Chats.FAMILY, "Family", null, 0, true)
        item(key = Chats.FAMILY) { ChatRow(family, "Family", "Everyone", Icons.Filled.Group, ReadyTone.ACCENT) { onOpen(Chats.FAMILY) } }
        val me = Chats.person(s.name)
        val persons = (people.map { Chats.person(it.name) to it.name } + chats.filter { it.chat.startsWith("p:") }.map { it.chat to it.title }).distinctBy { it.first }.filter { it.first != me }
            .map { (c, n) -> (chats.find { it.chat == c } ?: ChatInfo(c, n, null, 0, true)) to n }.sortedWith(compareByDescending<Pair<ChatInfo, String>> { it.first.last?.time ?: 0L }.thenBy { it.second })
        items(persons, key = { it.first.chat }) { (c, n) ->
            val p = people.find { Chats.person(it.name) == c.chat }
            ChatRow(c, n, if (peers.any { Chats.person(it.name) == c.chat }) "Nearby now" else if (p?.radio != null) "Has a MeshCore radio" else if (p?.call != null && !hubConfigured) if (p.call.isEmpty()) "By handheld" else "By handheld, ${p.call}" else if (hubConfigured) "Through the Hub" else if (s.near || !s.bitchat) "Through nearby phones" else "Over Bitchat", Icons.Filled.Person, ReadyTone.BLUE) { onOpen(c.chat) }
        }
        if (persons.isEmpty()) item(key = "nobody") {
            Text("The others appear here once they open Messages, in this app or in your Hub's web app, once their radio has said hello in the family channel, or once their phone was nearby.", style = MaterialTheme.typography.bodySmall, color = muted)
        }
        val known = people.mapNotNull { it.radio }.toSet() + radio.key
        val others = (chats.filter { it.chat.startsWith("m:") && it.last != null }.map { it.chat to it.title } + radio.contacts.filter { it.isPerson && it.key !in known }.sortedByDescending { it.lastAdvert }.map { Chats.radio(it.key) to it.name }).distinctBy { it.first }
            .map { (c, n) -> (chats.find { it.chat == c } ?: ChatInfo(c, n, null, 0, true)) to n }
        // Not known for a moment: better nothing than a long list that closes at once.
        val folded = closed ?: return@LazyColumn
        val fold = { part: String, close: Boolean -> scope.launch { messenger.fold(part, close) }; Unit }
        part("meshcore", "MeshCore contacts", others.map { it.first }, folded, fold)
        if ("meshcore" !in folded) items(others, key = { it.first.chat }) { (c, n) -> ChatRow(c, n.ifBlank { "No name" }, "On your radio", Icons.Filled.CellTower, ReadyTone.GREEN) { onOpen(c.chat) } }
        val stations = chats.filter { it.chat.startsWith(Chats.APRS) && it.last != null }
        part("stations", "Handheld, by call sign", stations, folded, fold)
        if ("stations" !in folded) items(stations, key = { it.chat }) { c -> ChatRow(c, c.title, "", Icons.Filled.CellTower, ReadyTone.NEUTRAL) { onOpen(c.chat) } }
        val strangers = chats.filter { Chats.onBitchat(it.chat) && (it.last != null || it.chat == Chats.PUBLIC) }.sortedWith(compareBy<ChatInfo> { it.chat != Chats.PUBLIC }.thenByDescending { it.last?.time ?: 0L })
        part("bitchat", "Bitchat", strangers, folded, fold)
        if ("bitchat" !in folded) items(strangers, key = { it.chat }) { c -> ChatRow(c, c.title, "", if (c.chat == Chats.PUBLIC) Icons.Filled.Tag else Icons.Filled.Person, ReadyTone.NEUTRAL) { onOpen(c.chat) } }
        val channels = chats.filter { it.chat.startsWith("c:") && it.last != null }
        part("channels", "MeshCore channels", channels, folded, fold)
        if ("channels" !in folded) items(channels, key = { it.chat }) { c -> ChatRow(c, c.title, "", Icons.Filled.Tag, ReadyTone.NEUTRAL) { onOpen(c.chat) } }
    }
}

/** The title of a part of the list, which opens and closes it. It stays in view while its conversations scroll, so that a long part can be closed from anywhere in it. */
@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.part(id: String, title: String, chats: List<ChatInfo>, folded: Set<String>, onFold: (String, Boolean) -> Unit) {
    if (chats.isEmpty()) return
    stickyHeader(key = "part_$id") {
        val open = id !in folded
        val unread = chats.sumOf { it.unread }
        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background, shape = RoundedCornerShape(8.dp)) {
            Row(
                Modifier.clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { onFold(id, open) }.semantics { stateDescription = if (open) "Open" else "Closed" }
                    .testTag("part_$id").heightIn(min = 48.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text("${chats.size}", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Open, each conversation shows its own.
                if (!open && unread > 0) Badge { Text("$unread") }
                Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
            }
        }
    }
}

/** Another name for the user of this phone, as the others see it in messages and on the map. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun MyNameDialog(current: String, names: List<String>, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Your name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Name the others see") }, modifier = Modifier.fillMaxWidth().testTag("my_name"))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { names.forEach { n -> FilterChip(name == n, { name = n }, { Text(n) }) } }
                Text("Used in messages and on the map. Messages already sent keep the old name, and private ones that others still write to the old name don't reach you.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton({ onSave(name.trim()) }, enabled = name.isNotBlank() && name.trim() != current, modifier = Modifier.testTag("my_name_save")) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RadioBadge(s: MessagingSettings, radio: RadioState) = when {
    s.radio.isEmpty() -> ReadyBadge("NONE")
    s.paused -> ReadyBadge("PAUSED", ReadyTone.YELLOW)
    radio.status == RadioState.Status.ON -> ReadyBadge("CONNECTED", ReadyTone.GREEN)
    radio.status == RadioState.Status.LOST -> ReadyBadge("NOT CONNECTED", ReadyTone.YELLOW)
    else -> ReadyBadge("CONNECTING", ReadyTone.BLUE)
}

@Composable
private fun ChatRow(c: ChatInfo, title: String, about: String, icon: androidx.compose.ui.graphics.vector.ImageVector, tone: ReadyTone, onClick: () -> Unit) {
    ReadyCard(Modifier.fillMaxWidth().testTag("chat_${c.chat}"), onClick = onClick) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ReadyIconTile(icon, tone)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    c.last?.let { Text(clock(it.time), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                Text(
                    c.last?.let { m -> (if (m.mine) "You: " else if (c.chat == Chats.FAMILY || Chats.crowd(c.chat)) "${m.from}: " else "") + MessageNotifier.line(m) } ?: about,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (c.unread > 0) FontWeight.Bold else null
                )
            }
            if (c.unread > 0) Badge { Text("${c.unread}") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatPane(messenger: Messenger, chat: String, s: MessagingSettings, hubConfigured: Boolean, info: ChatInfo?, actions: MessagesActions, onRadio: () -> Unit, onNearby: () -> Unit, onBitchat: () -> Unit, onHandheld: () -> Unit, places: PlaceActions) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val conversation by remember(chat) { messenger.conversation(chat) }.collectAsState(null as Conversation?)
    val messages = conversation?.messages
    val reactions = conversation?.reactions.orEmpty()
    val progress by messenger.progress.collectAsState()
    var text by rememberSaveable(chat, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var busy by remember { mutableStateOf(false) }
    var attach by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<ChatMessage?>(null) }
    var reacting by remember { mutableStateOf<ChatMessage?>(null) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var emojis by rememberSaveable { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<ChatMessage?>(null) }
    var saving by remember { mutableStateOf<ChatMessage?>(null) }
    val onHub = Chats.onHub(chat)
    val hasRadio = s.radio.isNotEmpty()
    val hasHandheld = s.handheldReady && !(s.frs && chat.startsWith(Chats.APRS))
    // Another station, known by its call sign.
    val station = chat.startsWith(Chats.APRS)
    // Only MeshCore can reach a radio contact, and only Bitchat its strangers.
    val single = if (station) listOf(Route.PACKET) else if (Chats.onBitchat(chat)) listOf(Route.BITCHAT) else if (!onHub) listOf(Route.MESH) else listOfNotNull(Route.HUB.takeIf { hubConfigured }, Route.MESH.takeIf { hasRadio }, Route.NEARBY.takeIf { s.near }, Route.BITCHAT.takeIf { s.bitchat })
    // "All" differs from "Auto" only in using the radio when the Hub would do.
    val routes = (if (single.size < 2) single else listOf(Route.AUTO) + single + listOfNotNull(Route.BOTH.takeIf { hubConfigured && hasRadio })).let { if (hasHandheld && onHub) it + Route.PACKET else it }
    val route = s.messages.takeIf { it in routes } ?: routes.firstOrNull() ?: Route.MESH
    val list = rememberLazyListState()
    val shown = messages.orEmpty().asReversed()
    LaunchedEffect(shown.firstOrNull()?.id) { if (shown.isNotEmpty()) { messenger.markRead(chat); if (shown.first().mine || list.firstVisibleItemIndex < 3) list.animateScrollToItem(0) } }

    val canSend = if (route == Route.PACKET) hasHandheld else if (route == Route.BITCHAT) s.bitchat else route != Route.MESH || hasRadio
    /** Between two people, one reacts to what the other wrote. In the radio's other channels, one's own may be known by another name. */
    fun canReact(m: ChatMessage) = canSend && !station && !Chats.onBitchat(chat) && (chat == Chats.FAMILY || !m.mine)
    fun react(m: ChatMessage, emoji: String) {
        reacting = null; chosen = null
        val own = reactions[m.id]?.find { it.mine }
        scope.launch {
            if (own?.emoji == emoji && failed(own.message)) messenger.retry(own.message) else messenger.react(m, emoji.takeIf { it != own?.emoji }, route)
        }
    }

    fun sendFile(uri: Uri?) {
        PhotoTrip.end()
        if (uri == null) return
        busy = true
        scope.launch { messenger.sendFile(chat, uri, route).onFailure { actions.onToast(it.message ?: "The file could not be sent") }; busy = false }
    }
    val picture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), ::sendFile)
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), ::sendFile)
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        PhotoTrip.end()
        val m = saving; saving = null
        if (uri != null && m?.file != null) scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)!!.use { out -> messenger.store.file(m.file.tag).inputStream().use { it.copyTo(out) } } }.isSuccess }
            actions.onToast(if (ok) "Saved" else "The file could not be saved")
        }
    }

    Column(Modifier.fillMaxSize().widthIn(max = 840.dp).imePadding().navigationBarsPadding()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("chat_messages"), state = list, reverseLayout = true, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown, key = { it.id }) { m -> Bubble(messenger, m, group = chat == Chats.FAMILY || Chats.crowd(chat), progress[m.file?.tag ?: m.uid.take(8)], reactions[m.id].orEmpty(), places, onReact = if (canReact(m)) ({ e -> if (e == null) reacting = m else react(m, e) }) else null, onPicture = { viewing = m }, onLong = { chosen = m }) }
            if (messages?.isEmpty() == true) item { Text("No messages yet.", Modifier.fillMaxWidth().padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        // Files still coming in over the radio.
        val coming = progress.filterKeys { k -> shown.none { (it.file?.tag ?: it.uid.take(8)) == k } }
        if (coming.isNotEmpty()) coming.values.first().let { (n, of) ->
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("A file is arriving over MeshCore: $n of $of parts", style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator({ n.toFloat() / of }, Modifier.fillMaxWidth())
            }
        }
        LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!hasRadio && route == Route.MESH) {
                item { TextButton(onRadio) { Text("Connect a MeshCore radio to send") } }
                if (onHub) item { TextButton(onNearby) { Text("Use nearby phones") } }
                if (onHub) item { TextButton(onBitchat) { Text("Use Bitchat") } }
            } else if (!canSend && route == Route.BITCHAT) {
                item { TextButton(onBitchat) { Text("Turn on Bitchat to send") } }
            } else if (routes.size > 1) items(routes) { r ->
                FilterChip(route == r, { scope.launch { actions.setRoute(r) } }, { Text(r.label) }, Modifier.testTag("route_${r.name}"))
            }
        }
        if (route == Route.PACKET) HandheldNote(messenger, s, chat, hasHandheld, text.text, onHandheld)
        places.place?.let { p ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).testTag("message_place"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.primary)
                OutlinedTextField(p.label, { places.set(p.copy(label = it.take(80))) }, Modifier.weight(1f).testTag("message_place_name"), singleLine = true, label = { Text("Name of the place") }, placeholder = { Text(coords(p)) })
                IconButton({ places.set(null) }) { Icon(Icons.Filled.Close, "Do not send this place") }
            }
        }
        if (emojis) EmojiGrid(Modifier.padding(horizontal = 12.dp)) { e -> if (text.text.length < 3800) text = TextFieldValue(text.text.replaceRange(text.selection.min, text.selection.max, e), TextRange(text.selection.min + e.length)) }
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            Box {
                IconButton({ attach = true }, Modifier.testTag("message_attach"), enabled = !busy) { Icon(Icons.Filled.AttachFile, "Attach") }
                DropdownMenu(attach, { attach = false }) {
                    if (route != Route.PACKET) DropdownMenuItem({ Text("Picture") }, { attach = false; PhotoTrip.start(); picture.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                    DropdownMenuItem({ Text("Place") }, { attach = false; choosing = true }, Modifier.testTag("attach_place"))
                    if (route != Route.PACKET) DropdownMenuItem({ Text("File") }, { attach = false; PhotoTrip.start(); file.launch(arrayOf("*/*")) })
                    if (hasRadio) DropdownMenuItem(
                        { Text(if (info?.compress != false) "Compression over MeshCore: on" else "Compression over MeshCore: off") },
                        {
                            attach = false
                            val on = info?.compress == false
                            scope.launch { messenger.setCompress(chat, on); actions.onToast(if (on) "Messages here are compressed" else "Messages here can be read by every MeshCore app, but take longer to send") }
                        }
                    )
                }
            }
            OutlinedTextField(
                text, { if (it.text.length <= 3800 || it.text.length < text.text.length) text = it }, Modifier.weight(1f).testTag("message_text"), placeholder = { Text("Message") }, maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
            )
            IconButton({ emojis = !emojis }, Modifier.testTag("message_emojis")) { Icon(Icons.Outlined.EmojiEmotions, "Emojis", tint = if (emojis) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton({ val t = text.text; val p = places.place; text = TextFieldValue(""); places.set(null); emojis = false; scope.launch { messenger.sendText(chat, t, route, p) } }, enabled = (text.text.isNotBlank() || places.place != null) && canSend, modifier = Modifier.testTag("message_send")) {
                Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }

    if (choosing) PlaceSheet(s.name, places, actions, onDismiss = { choosing = false })
    reacting?.let { m ->
        ModalBottomSheet({ reacting = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("React", style = MaterialTheme.typography.titleMedium)
                QuickEmojis(reactions[m.id]?.find { it.mine }?.emoji) { react(m, it) }
                EmojiGrid(Modifier) { react(m, it) }
            }
        }
    }
    chosen?.let { m ->
        AlertDialog(
            { chosen = null }, title = { Text(if (m.mine) "Your message" else m.from) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(clock(m.time) + if (m.mine) "" else if (m.viaMesh) " · heard over MeshCore" else if (m.viaNear) " · from a nearby phone" else if (m.viaBit) " · over Bitchat" else if (m.viaPacket) " · heard by handheld" else " · from the Hub")
                    if (m.mine) Text(sentText(m))
                    if (m.error.isNotEmpty()) Text(m.error, color = MaterialTheme.colorScheme.error)
                    val (said, at) = RichMessages.splitPlace(m.text)
                    if (said.isNotEmpty()) Text(said, Modifier.copyOnLongPress(said))
                    at?.let { p -> coords(p).let { Text("${p.label.ifEmpty { "A place" }}: $it", Modifier.copyOnLongPress(it)) } }
                    reactions[m.id]?.groupBy { it.emoji }?.forEach { (e, who) -> Text("$e ${who.joinToString { it.from }}") }
                    if (canReact(m)) QuickEmojis(reactions[m.id]?.find { it.mine }?.emoji) { react(m, it) }
                    m.file?.let { Text("${it.name} · ${fileSize(it.size)}") }
                    if (m.mine && onHub && routes.any { it.name != m.route } && (m.file == null || m.file.have > 0)) SendBy(m, if (m.file == null) routes else routes - Route.PACKET) { r ->
                        chosen = null
                        scope.launch { messenger.sendBy(m, r).onFailure { actions.onToast(it.message ?: "It could not be sent that way") } }
                    }
                }
            },
            confirmButton = {
                if (m.mine && (m.hub == Sent.FAILED || m.mesh == Sent.FAILED || m.near == Sent.FAILED || m.bit == Sent.FAILED || m.packet == Sent.FAILED || m.packet == Sent.ONCE)) TextButton({ chosen = null; scope.launch { messenger.retry(m) } }) { Text("Send again") }
                else if (m.file != null && m.file.have > 0) TextButton({ chosen = null; saving = m; PhotoTrip.start(); saver.launch(m.file.name) }) { Text("Save") }
                else TextButton({ chosen = null }) { Text("Close") }
            },
            dismissButton = { TextButton({ chosen = null; scope.launch { messenger.delete(m) } }) { Text("Delete from this phone") } }
        )
    }
    viewing?.file?.let { f ->
        Dialog({ viewing = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                val picture = rememberPicture(messenger.store.file(f.tag), f.have, 2000)
                if (picture != null) ZoomPicture(picture, f.name, Modifier.fillMaxSize(), whole = true) { viewing = null }
                else Box(Modifier.fillMaxSize().clickable { viewing = null })
            }
        }
    }
}

/** Another way for a message that was sent already. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SendBy(m: ChatMessage, routes: List<Route>, onPick: (Route) -> Unit) = Column {
    Text("Send it by", style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (r in routes) FilterChip(m.route == r.name, { onPick(r) }, { Text(r.label) }, Modifier.testTag("send_by_${r.name}")) }
    Text("Where it still waits, it is taken back. Nobody gets it twice.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun rememberPicture(file: File, size: Long, max: Int): Bitmap? {
    var picture by remember(file.path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file.path, size) {
        if (size > 0) picture = withContext(Dispatchers.IO) {
            runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, o)
                var n = 1
                while (maxOf(o.outWidth, o.outHeight) / (n * 2) >= max) n *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = n })
            }.getOrNull()
        } ?: picture
    }
    return picture
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun Bubble(messenger: Messenger, m: ChatMessage, group: Boolean, progress: Pair<Int, Int>?, reactions: List<Reaction>, places: PlaceActions, /** Null when it cannot be reacted to; null as the emoji to choose one. */ onReact: ((String?) -> Unit)?, onPicture: () -> Unit, onLong: () -> Unit) {
    val scope = rememberCoroutineScope()
    val openMap = LocalOpenInAppMap.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val (said, place) = remember(m.text) { RichMessages.splitPlace(m.text) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(14.dp)).background(if (m.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                .combinedClickable(onLongClick = onLong) { if (m.file?.mime?.startsWith("image/") == true && m.file.have > 0) onPicture() else onLong() }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (group && !m.mine) Text(m.from, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            m.file?.let { f ->
                val picture = if (f.mime.startsWith("image/")) rememberPicture(messenger.store.file(f.tag), f.have, 640) else null
                if (picture != null) Image(picture.asImageBitmap(), "Picture", Modifier.heightIn(max = 260.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
                else Text("${f.name} · ${fileSize(f.size)}")
                if (f.have == 0L && f.hubId != null) TextButton({ scope.launch { messenger.fetch(m.id) } }) { Text("Download") }
            }
            if (said.isNotEmpty()) RichText(said) { (lat, lon) -> openMap(MapFocus(label = "From ${m.from}", lat = lat, lon = lon)) }
            if (place != null) {
                val known = places.known(place)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.primary)
                    Column {
                        Text(place.label.ifEmpty { "A place" }, style = MaterialTheme.typography.titleSmall)
                        Text(coords(place), Modifier.copyOnLongPress(coords(place)), style = MaterialTheme.typography.bodySmall)
                    }
                }
                val name = place.label.ifEmpty { "From ${m.from}" }
                FlowRow {
                    TextButton({ openMap(MapFocus(key = known?.key, label = name, lat = place.lat, lon = place.lon, named = true)) }) { Text("Show on the map") }
                    if (known == null) TextButton({ places.save(place.copy(label = name)) }) { Text("Save waypoint") }
                }
            }
            if (progress != null) {
                Text("${progress.first} of ${progress.second} parts over MeshCore", style = MaterialTheme.typography.labelSmall, color = muted)
                LinearProgressIndicator({ progress.first.toFloat() / progress.second }, Modifier.fillMaxWidth())
            }
            val failed = failed(m)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                listOf(clock(m.time), if (m.mine) sentText(m) else if (m.viaMesh) "MeshCore" else if (m.viaNear) "Nearby" else if (m.viaBit) "Bitchat" else if (m.viaPacket) "Handheld" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelSmall, color = if (failed) MaterialTheme.colorScheme.error else muted
            )
            if (onReact != null) Icon(Icons.Outlined.AddReaction, "React", Modifier.clip(CircleShape).clickable { onReact(null) }.padding(4.dp).size(18.dp), tint = muted)
            }
            if (reactions.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((e, who) in reactions.groupBy { it.emoji }) {
                    val own = who.find { it.mine }
                    val lost = own != null && failed(own.message)
                    Row(
                        Modifier.clip(CircleShape).background(if (own != null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                            .border(1.dp, if (lost) MaterialTheme.colorScheme.error else if (own != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clickable { if (onReact != null) onReact(e) else onLong() }.padding(horizontal = 8.dp, vertical = 3.dp).testTag("reaction_$e"),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(e)
                        if (who.size > 1) Text("${who.size}", style = MaterialTheme.typography.labelMedium)
                        if (lost) Text("not sent", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** The radio: finding it, how it is doing, and the key of the family's channel. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RadioSheet(messenger: Messenger, s: MessagingSettings, radio: RadioState, hubConfigured: Boolean, actions: MessagesActions, onResume: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var searching by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val found = remember { mutableStateMapOf<String, String>() }
    var wifi by remember { mutableStateOf(false) }
    val near = remember { mutableStateMapOf<String, String>() }
    val plugged by remember { UsbRadios.follow(context) }.collectAsState(emptyList())
    var asking by remember { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }

    val permissions = buildList {
        addAll(BleLink.PERMISSIONS)
        // For the notification that keeps the connection, and those of messages.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (BleLink.PERMISSIONS.all { got[it] == true }) { problem = ""; found.clear(); searching = true }
        else problem = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Allow \"Nearby devices\" for Ready in Android's settings to find a radio." else "Android needs location allowed to search for Bluetooth radios."
    }
    if (searching) LaunchedEffect(Unit) {
        kotlinx.coroutines.withTimeoutOrNull(30_000) { BleLink.scan(context).catch { problem = it.message ?: "Bluetooth could not search" }.collect { (a, n) -> found[a] = n } }
        if (found.isEmpty() && problem.isEmpty()) problem = "No radio found. Is it on, near, and not connected to another phone? It needs MeshCore's companion firmware for Bluetooth."
        searching = false
    }

    if (wifi) LaunchedEffect(Unit) {
        WifiRadios.search(context).catch { problem = it.message ?: "The Wi-Fi could not be searched" }.collect { (a, n) -> near[a] = n }
        if (near.isEmpty() && problem.isEmpty()) problem = "No radio found on this Wi-Fi. It needs MeshCore's companion firmware for Wi-Fi, set to this network. If it uses another port than 5000, type its address."
        wifi = false
    }
    // Bluetooth asks for this one with its own.
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun choose(a: String, name: String) {
        problem = ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !a.startsWith("ble:")) notify.launch(Manifest.permission.POST_NOTIFICATIONS)
        scope.launch { actions.setRadio(a, name) }
    }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("radio_sheet"), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("MeshCore radio", style = MaterialTheme.typography.titleLarge) }
            if (s.paused) item { SharingOffNote("Family sharing is off. The radio connects once you turn it on.", onResume) }
            if (s.radio.isEmpty()) {
                item { Text("A MeshCore radio carries messages, positions and small pictures without internet or phone network. Each person needs one, all with the same radio settings, which you can choose here once it is connected.", color = muted, style = MaterialTheme.typography.bodyMedium) }
                item { Text("Bluetooth", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall) }
                item { Button({ ask.launch(permissions) }, enabled = !searching, modifier = Modifier.testTag("radio_search")) { Text(if (searching) "Searching…" else "Search with Bluetooth") } }
                items(found.entries.toList(), key = { it.key }) { (a, n) ->
                    ReadyCard(Modifier.fillMaxWidth(), onClick = { searching = false; choose("ble:$a", n) }) {
                        Column(Modifier.padding(12.dp)) { Text(n, style = MaterialTheme.typography.titleSmall); Text("Tap to connect. Android may ask for the radio's pairing code.", style = MaterialTheme.typography.bodySmall, color = muted) }
                    }
                }
                if (UsbRadios.supported(context)) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("USB cable", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
                            if (plugged.isEmpty()) Text("Plug the radio into this phone and it shows here. It needs MeshCore's companion firmware for USB, and a cable that carries data.", style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                    items(plugged, key = { it.device.deviceName }) { u ->
                        ReadyCard(Modifier.fillMaxWidth().testTag("radio_usb"), onClick = {
                            if (!asking) scope.launch {
                                asking = true
                                try { if (UsbRadios.allow(context, u.device)) choose(u.address.toString(), u.name) else problem = "Android was not allowed to let Ready use this radio" } finally { asking = false }
                            }
                        }) { Column(Modifier.padding(12.dp)) { Text(u.name, style = MaterialTheme.typography.titleSmall); Text("Plugged in. Tap to connect.", style = MaterialTheme.typography.bodySmall, color = muted) } }
                    }
                }
                item { Text("Wi-Fi", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall) }
                item { Button({ problem = ""; near.clear(); wifi = true }, enabled = !wifi, modifier = Modifier.testTag("radio_wifi_search")) { Text(if (wifi) "Searching…" else "Search on this Wi-Fi") } }
                items(near.entries.toList(), key = { it.key }) { (a, n) ->
                    ReadyCard(Modifier.fillMaxWidth(), onClick = { wifi = false; choose(a, n) }) {
                        Column(Modifier.padding(12.dp)) { Text(n, style = MaterialTheme.typography.titleSmall); Text("${a.removePrefix("tcp:")}. Tap to connect.", style = MaterialTheme.typography.bodySmall, color = muted) }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(address, { address = it }, singleLine = true, label = { Text("Address, such as 192.168.1.20:5000") }, modifier = Modifier.fillMaxWidth().testTag("radio_address"))
                        OutlinedButton({
                            val a = RadioAddress.network(address)
                            if (a == null) problem = "That is not an address" else choose(a.toString(), a.target)
                        }, enabled = address.isNotBlank(), modifier = Modifier.testTag("radio_connect")) { Text("Connect") }
                    }
                }
                if (problem.isNotEmpty()) item { Text(problem, color = MaterialTheme.colorScheme.error) }
            } else {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(radio.name.ifEmpty { s.radioName }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); RadioBadge(s, radio) }
                        val about = listOfNotNull(radio.model.ifEmpty { null }, radio.battery?.let { "Battery ${"%.2f".format(it / 1000.0)} V" }, if (radio.status == RadioState.Status.ON) "${radio.contacts.size} contact${if (radio.contacts.size == 1) "" else "s"}" else null)
                        if (about.isNotEmpty()) Text(about.joinToString(" · "), color = muted)
                        if (radio.error.isNotEmpty()) Text(radio.error, color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (radio.status == RadioState.Status.ON) OutlinedButton({ scope.launch { messenger.announce().onSuccess { actions.onToast("Announced: radios in reach now know yours") }.onFailure { actions.onToast(it.message ?: "Not announced") } } }) { Text("Announce my radio") }
                            else if (!s.paused) OutlinedButton({
                                scope.launch {
                                    // The permission for a USB radio ends when it is unplugged, unless Android was told to remember it.
                                    RadioAddress.parse(s.radio)?.takeIf { it.kind == "usb" }?.let { UsbRadios.allow(context, it) }
                                    messenger.reconnectNow()
                                }
                            }) { Text("Try again") }
                            TextButton({ scope.launch { actions.setRadio("", "") } }, Modifier.testTag("radio_remove")) { Text("Disconnect") }
                        }
                    }
                }
            }
            if (s.radio.isNotEmpty()) item { RadioTuningCard(messenger, radio, actions) }
            item { FamilyKey(messenger, s, hubConfigured, actions) }
            item {
                Text(
                    "Texts and positions are compressed (MCMP v3), and pictures are made very small, about 5 KB, which still takes a few minutes to send. Other MeshCore apps cannot read compressed messages, except MeshCore Open Advanced; turn compression off in a conversation with the paper clip. " +
                        "What the family says over the radio is also passed on to your Hub by the phones that have both.",
                    style = MaterialTheme.typography.bodySmall, color = muted
                )
            }
        }
    }
}

/** The radio's frequency and the like: as it is, MeshCore's off-grid settings, and those that the user saved. */
@Composable
private fun RadioTuningCard(messenger: Messenger, radio: RadioState, actions: MessagesActions) {
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val saved by messenger.radioPresets.collectAsState(emptyList())
    val on = radio.status == RadioState.Status.ON && radio.tuning != null
    var using by remember { mutableStateOf<RadioPreset?>(null) }
    var editing by remember { mutableStateOf<RadioPreset?>(null) }
    var busy by remember { mutableStateOf(false) }

    @Composable fun row(p: RadioPreset, about: String, mine: Boolean) {
        val now = radio.tuning == p.tuning
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleSmall)
                Text(p.tuning.text, style = MaterialTheme.typography.bodySmall, color = muted)
                if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            if (mine) TextButton({ editing = p }) { Text("Edit") }
            if (now && on) Text("In use", Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            else TextButton({ using = p }, enabled = on && !busy, modifier = Modifier.testTag("preset_${p.name}")) { Text("Use") }
        }
    }
    ReadyCard(Modifier.fillMaxWidth().testTag("radio_tuning")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Radio settings", style = MaterialTheme.typography.titleMedium)
            Text(if (on) "Now: ${radio.tuning!!.text}" else "Connect the radio to see or change them.")
            Text("Only radios with the same settings hear each other.", style = MaterialTheme.typography.bodySmall, color = muted)
            Text("Off-grid", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge)
            Text("Far from any repeater: each radio passes on what it hears by itself, also without its phone. MeshCore allows this only on these frequencies.", style = MaterialTheme.typography.bodySmall, color = muted)
            RadioPresets.OFF_GRID.forEach { row(it, RadioPresets.whereAllowed(it), mine = false) }
            Text("Saved", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge)
            if (saved.isEmpty()) Text("None yet.", style = MaterialTheme.typography.bodySmall, color = muted)
            saved.forEach { row(it, "", mine = true) }
            editing?.let { p -> androidx.compose.runtime.key(p) { PresetEditor(p, saved.map { it.name }, { editing = null }, { scope.launch { messenger.deleteRadioPreset(p.name) }; editing = null }) { new ->
                editing = null
                scope.launch { if (p.name.isNotEmpty() && p.name != new.name) messenger.deleteRadioPreset(p.name); messenger.saveRadioPreset(new) }
            } } }
            if (editing == null) OutlinedButton({ editing = RadioPreset("", radio.tuning ?: RadioPresets.OFF_GRID[2].tuning) }, Modifier.testTag("preset_new")) { Text(if (on) "Save these settings" else "Add settings") }
        }
    }
    using?.let { p ->
        AlertDialog(
            { using = null }, title = { Text("Use ${p.name}?") },
            text = { Text("The radio changes to ${p.tuning.text}.\n\nIt then no longer hears radios and repeaters with other settings, so everyone in the family has to change too. Choose a frequency that is allowed where you are and that your radio's antenna is made for.") },
            confirmButton = { TextButton({
                using = null; busy = true
                scope.launch { try { messenger.tune(p.tuning).onSuccess { actions.onToast("The radio uses ${p.name}") }.onFailure { actions.onToast(it.message ?: "Not changed") } } finally { busy = false } }
            }, Modifier.testTag("preset_confirm")) { Text("Use") } },
            dismissButton = { TextButton({ using = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun PresetEditor(p: RadioPreset, names: List<String>, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (RadioPreset) -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var mhz by remember { mutableStateOf(p.tuning.mhz) }
    var khz by remember { mutableStateOf(p.tuning.khz) }
    var sf by remember { mutableStateOf("${p.tuning.sf}") }
    var cr by remember { mutableStateOf("${p.tuning.cr}") }
    var repeat by remember { mutableStateOf(p.tuning.repeat) }
    var problem by remember { mutableStateOf("") }
    @Composable fun field(label: String, value: String, tag: String, modifier: Modifier = Modifier.fillMaxWidth(), number: Boolean = true, set: (String) -> Unit) = OutlinedTextField(
        value, { set(it); problem = "" }, singleLine = true, label = { Text(label) }, modifier = modifier.testTag(tag),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal) else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    )
    Text(if (p.name.isEmpty()) "Save radio settings" else "Edit ${p.name}", style = MaterialTheme.typography.titleSmall)
    field("Name", name, "preset_name", number = false) { name = it.take(40) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        field("Frequency (MHz)", mhz, "preset_mhz", Modifier.weight(1f)) { mhz = it }
        field("Bandwidth (kHz)", khz, "preset_khz", Modifier.weight(1f)) { khz = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        field("Spreading (5–12)", sf, "preset_sf", Modifier.weight(1f)) { sf = it }
        field("Coding rate (5–8)", cr, "preset_cr", Modifier.weight(1f)) { cr = it }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text("Repeat for others"); Text("Only on MeshCore's off-grid frequencies", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(repeat, { repeat = it; problem = "" })
    }
    if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Button({
            val n = name.trim()
            if (n.isEmpty()) problem = "Give it a name"
            else if (n != p.name && n in names || RadioPresets.OFF_GRID.any { it.name == n }) problem = "There is one with this name already"
            else try { onSave(RadioPreset(n, RadioTuning.read(mhz, khz, sf, cr, repeat))) } catch (e: IllegalArgumentException) { problem = e.message.orEmpty() }
        }, Modifier.testTag("preset_save")) { Text("Save") }
        TextButton(onDismiss) { Text("Cancel") }
        if (p.name.isNotEmpty()) TextButton(onDelete) { Text("Delete") }
    }
}

/** The one key that the family's radio channel and its nearby phones share. [scanner] gets what to do when it is closed, and with what it read. */
@Composable
internal fun FamilyKey(
    messenger: Messenger, s: MessagingSettings, hubConfigured: Boolean, actions: MessagesActions,
    scanner: @Composable (() -> Unit, (String) -> Unit) -> Unit = { close, read -> BarcodeScannerDialog(close, "Scan the family key", "Tap \"Show the key\" on the other phone", manual = false, onBarcodeScanned = read) }
) {
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val changes by messenger.store.changes.collectAsState()
    var key by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var scan by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf<String?>(null) }
    val fixed = remember(s, changes) { messenger.channelFromHub }
    fun use(k: String) {
        scope.launch {
            if (withContext(Dispatchers.IO) { messenger.typeChannelKey(k) }) { typed = ""; actions.onToast("This phone uses the family's key now") }
            else actions.onToast("A key has 32 letters and digits, 0-9 and a-f")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Family key", style = MaterialTheme.typography.titleMedium)
        Text(
            if (fixed) "Your Hub gives every phone the same key, so there is nothing to do." else if (hubConfigured) "Your Hub will give every phone the same key once it is reached."
            else "Every phone of the family needs the same key. Show it here and scan it with the others, once. Whoever has it can read what the family says by radio and between nearby phones.",
            style = MaterialTheme.typography.bodyMedium, color = muted
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ scope.launch { key = withContext(Dispatchers.IO) { messenger.channelKey() } } }, Modifier.testTag("family_key_show")) { Text("Show the key") }
            if (!fixed) OutlinedButton({ scan = true }, Modifier.testTag("family_key_scan")) { Text("Scan the key") }
        }
        if (!fixed) {
            OutlinedTextField(typed, { typed = it.take(60) }, singleLine = true, label = { Text("Or type the key from another phone") }, modifier = Modifier.fillMaxWidth())
            OutlinedButton({ use(typed) }, enabled = typed.isNotBlank()) { Text("Use this key") }
        }
    }
    // In a window of its own, which screenshots and screen sharing leave out.
    key?.let { k ->
        AlertDialog(
            { key = null }, { TextButton({ key = null }) { Text("Close") } }, title = { Text("Family key") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("On the other phone, tap \"Scan the key\" under Family key, or type it.")
                    Qr(FamilyKeyCode.of(k), "Code with the family's key")
                    Text(k.chunked(4).joinToString(" "), Modifier.copyOnLongPress(k), fontFamily = FontFamily.Monospace)
                    Text("Show it only to your family. Whoever scans it or takes a picture of it can read what the family says by radio and between nearby phones.", style = MaterialTheme.typography.bodySmall)
                }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
        )
    }
    if (scan && !fixed) scanner({ scan = false }) { text ->
        scan = false
        val k = FamilyKeyCode.parse(text)
        if (k == null) actions.onToast(if (ShareLink.parse(text) != null) "That code is for Share nearby. Scan the one under Family key." else "That is not a family key of Ready")
        else scope.launch { if (withContext(Dispatchers.IO) { messenger.channelKey() } == k) actions.onToast("This phone already has that key") else scanned = k }
    }
    scanned?.takeIf { !fixed }?.let { k ->
        AlertDialog(
            { scanned = null }, { TextButton({ scanned = null; use(k) }, Modifier.testTag("family_key_use")) { Text("Use this key") } },
            dismissButton = { TextButton({ scanned = null }) { Text("Cancel") } },
            title = { Text("Use the scanned key?") },
            text = { Text("It replaces the key this phone has now. Phones of the family that still have the old one need to scan the new one too, or they and this phone no longer reach each other by radio or nearby.") }
        )
    }
}

/** Phones as a source of maps and documents for each other. */
@Composable
private fun ShareFilesRow(on: Boolean, onChange: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
        Text("Share maps, documents and updates", style = MaterialTheme.typography.titleSmall)
        Text(
            "Your family's phones near you can get maps, library books and equipment manuals from this one, and this one from them, also without internet. So does a newer version of Ready. A phone that reaches the Hub or the internet gets them for the others. Large files never use its mobile data, but single map pieces and manuals can. Nothing else is shared this way: no receipts, photos or plan, and never the vault.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Switch(on, onChange, Modifier.testTag("nearby_files"))
}

/** Messages from phone to phone: which ways are on, and who is there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NearbySheet(messenger: Messenger, s: MessagingSettings, peers: List<NearPeer>, problems: Map<Way, String>, hubConfigured: Boolean, actions: MessagesActions, onResume: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var asked by rememberSaveable { mutableStateOf<Way?>(null) }
    var refused by rememberSaveable { mutableStateOf(false) }
    fun turn(way: Way, on: Boolean) { scope.launch { if (way == Way.BLUETOOTH) actions.setNearby(on, s.nearWifi) else actions.setNearby(s.nearBluetooth, on) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        asked?.let { w -> refused = !NearSupport.allowed(context, w); if (!refused) turn(w, true) }
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("nearby_sheet"), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("Nearby phones", style = MaterialTheme.typography.titleLarge) }
            if (s.paused) item { SharingOffNote("Family sharing is off. What you choose here works once you turn it on.", onResume) }
            item {
                Text(
                    "Messages, pictures and files go straight from phone to phone, without internet, Hub or radio. Your family's phones also carry them for each other: a message reaches someone far away through the phones in between, or when somebody walks over. Everyone needs Ready with this turned on.",
                    color = muted, style = MaterialTheme.typography.bodyMedium
                )
            }
            for (way in Way.entries) item {
                val can = if (way == Way.BLUETOOTH) NearSupport.bluetooth(context) else NearSupport.wifi(context)
                val on = can && if (way == Way.BLUETOOTH) s.nearBluetooth else s.nearWifi
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(way.label, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (!can) "Not on this phone. It needs Android 10 or later." else if (way == Way.BLUETOOTH) "About 10 to 50 metres. Uses little battery."
                            else "Farther and much faster for pictures and files, but uses more battery. No router needed.",
                            style = MaterialTheme.typography.bodySmall, color = muted
                        )
                        if (on) problems[way]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                    }
                    Switch(on, { want ->
                        refused = false
                        val missing = NearSupport.permissions(way) + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
                        if (!want) turn(way, false) else if (NearSupport.allowed(context, way)) turn(way, true) else { asked = way; ask.launch(missing.toTypedArray()) }
                    }, enabled = can, modifier = Modifier.testTag("nearby_${way.name}"))
                }
            }
            if (refused) item { Text(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && asked == Way.BLUETOOTH || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) "Allow \"Nearby devices\" for Ready in Android's settings to find phones." else "This version of Android needs precise location allowed to find phones. Ready does not use it for anything else here.", color = MaterialTheme.colorScheme.error) }
            if (s.nearBluetooth) item {
                val strangers by messenger.nearby.strangers.collectAsState()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Relay with other families", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Any phone near you that has this on carries your family's sealed messages and positions farther, and yours carries theirs. Nobody can read what they carry or see whose it is. Uses more battery and up to 50 MB. Large files stay within the family.",
                            style = MaterialTheme.typography.bodySmall, color = muted
                        )
                        if (s.relays && strangers > 0) Text(if (strangers == 1) "Connected to 1 phone of others" else "Connected to $strangers phones of others", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(s.nearRelay, { on -> scope.launch { actions.setNearRelay(on) } }, Modifier.testTag("nearby_relay"))
                }
            }
            if (s.near) item { ShareFilesRow(s.nearFiles) { on -> scope.launch { actions.setNearFiles(on) } } }
            if (s.near && !s.paused) item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("In reach now", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
                    if (peers.isEmpty()) Text("Nobody yet. It can take a minute after phones come near.", style = MaterialTheme.typography.bodyMedium, color = muted)
                    val otherKey by messenger.nearby.otherKey.collectAsState()
                    if (peers.isEmpty() && otherKey > 0) Text(OTHER_KEY, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    for ((_, same) in peers.groupBy { it.dev }) Text("${same.first().name.ifBlank { "A phone" }} · ${same.joinToString { it.way.label }}")
                }
            }
            item { FamilyKey(messenger, s, hubConfigured, actions) }
            item {
                Text(
                    "Only phones with your family's key can read anything, and a message to one person can be read only by that person's phone, even when others carry it. Undelivered messages are kept for a week. This is between phones with Ready only; for the Bitchat app, turn on Bitchat in Messages.",
                    style = MaterialTheme.typography.bodySmall, color = muted
                )
            }
        }
    }
}
