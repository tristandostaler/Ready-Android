package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.data.local.MessagingSettings
import com.example.data.local.PhonePosition
import com.example.data.repository.Chats
import com.example.data.repository.HandheldState
import com.example.data.repository.Messenger
import com.example.data.repository.RadioState
import com.example.mesh.BleLink
import com.example.packet.Aprs
import com.example.packet.CallSign
import com.example.packet.Frs
import com.example.packet.KissRadio
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyTone
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.DateFormat
import java.util.Date

@Composable
private fun HandheldBadge(s: MessagingSettings, h: HandheldState) = when {
    s.handheld.isEmpty() -> ReadyBadge("NONE")
    s.paused -> ReadyBadge("PAUSED", ReadyTone.YELLOW)
    h.status == RadioState.Status.ON -> ReadyBadge("CONNECTED", ReadyTone.GREEN)
    h.status == RadioState.Status.LOST -> ReadyBadge("NOT CONNECTED", ReadyTone.YELLOW)
    else -> ReadyBadge("CONNECTING", ReadyTone.BLUE)
}

/** The handheld radio among the ways that messages go. */
@Composable
internal fun HandheldWay(messenger: Messenger, s: MessagingSettings, onOpen: () -> Unit) {
    val h by messenger.handheldState.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Handheld radio", style = MaterialTheme.typography.titleSmall)
            if (s.handheld.isNotEmpty()) Text(listOf(s.handheldName, if (s.frs) "FRS / GMRS" else s.callSign).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        HandheldBadge(s, h)
    }
    if (s.handheld.isNotEmpty() && h.error.isNotEmpty()) Text(h.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    OutlinedButton(onOpen, Modifier.testTag("messages_handheld")) { Text(if (s.handheld.isEmpty()) "Connect a handheld radio" else "Handheld radio") }
}

/** Above the text, while it would go by the handheld radio. */
@Composable
internal fun HandheldNote(messenger: Messenger, s: MessagingSettings, chat: String, ready: Boolean, text: String, onOpen: () -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("handheld_note"), verticalAlignment = Alignment.CenterVertically) {
    val station = chat.startsWith(Chats.APRS)
    val to = remember(chat) { if (chat == Chats.FAMILY || station) null else messenger.titleOf(chat) }
    val parts = if (s.frs) remember(s.name, to, text) { Frs.parts(s.name, to, text) } else if (station) com.example.data.repository.MeshRules.split(Aprs.clean(text), Aprs.MAX_TEXT).size else 1
    Text(
        if (!ready && s.frs && station) "Messages to a call sign are for amateur radio. Yours is set to FRS / GMRS."
        else if (!ready) "Connect a handheld radio and give your call sign to send."
        else "Not encrypted: anyone who listens can read it." + when {
            parts == null -> " This is too long for FRS and GMRS."
            parts < 2 -> ""
            s.frs -> " It goes as $parts packets and takes about ${Math.ceil((parts - 1) * Frs.SPACING / 60_000.0).toInt()} min."
            else -> " It goes as $parts messages."
        },
        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (!ready) TextButton(onOpen) { Text("Connect") }
}

/** The position has a switch of its own here: everyone can hear it, not only the family. */
@Composable
internal fun HandheldPositionRow(on: Boolean, onChange: (Boolean) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
    Column(Modifier.weight(1f)) {
        Text("Also by handheld radio", style = MaterialTheme.typography.titleSmall)
        Text(
            "While \"Share my position\" is on, the radio sends it every 10 minutes, or after 3 when you moved more than 500 m. It is not encrypted: anyone who listens sees your name, call sign and exact position, and stations that pass on APRS may put it on public maps on the internet.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Switch(on, onChange, Modifier.testTag("handheld_positions"))
}

/** On FRS and GMRS the position goes out only when the user taps for it. [sent]: when it last did. */
@Composable
internal fun HandheldPositionOnce(sent: String?, onSend: () -> Unit) {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { if (PhonePosition.allowed(context)) onSend() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Position by handheld radio", style = MaterialTheme.typography.titleSmall)
        Text(
            "On FRS and GMRS it goes out once each time you tap, never by itself. Your family sees you on the map. It is not encrypted: anyone who listens sees your name and exact position." + if (sent != null) " Last sent: $sent." else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton({ if (PhonePosition.allowed(context)) onSend() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, Modifier.testTag("handheld_position_once")) { Text("Send my position once") }
    }
}

@Composable
private fun ChannelKind(frs: Boolean, actions: MessagesActions) {
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("The radio is used on", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!frs, { scope.launch { actions.setFrs(false) } }, { Text("Amateur radio") }, Modifier.testTag("handheld_amateur"))
            FilterChip(frs, { scope.launch { actions.setFrs(true) } }, { Text("FRS / GMRS") }, Modifier.testTag("handheld_frs"))
        }
        Text("Choose the same on every phone of the family. The channel itself is set on the radio.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A handheld radio with a packet modem: the call sign, finding it, and how it is doing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HandheldSheet(messenger: Messenger, s: MessagingSettings, hubConfigured: Boolean, actions: MessagesActions, onResume: () -> Unit, onChat: (String) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("handheld_sheet"), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("Handheld radio", style = MaterialTheme.typography.titleLarge) }
            if (s.paused) item { SharingOffNote("Family sharing is off. The radio connects once you turn it on.", onResume) }
            item { ChannelKind(s.frs, actions) }
            if (s.handheld.isEmpty()) item { HandheldHelp(s.frs) }
            if (!s.frs) item { CallSignField(s.callSign) { call -> actions.setCallSign(call) } }
            item { if (s.handheld.isEmpty()) FindHandheld(s.frs || s.callSign.isNotEmpty(), actions) else HandheldNow(messenger, s, actions) }
            if (s.handheldReady) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Phones take only what is signed with the same family key as theirs. Without a Hub that gives it to all, copy it from one phone to the others.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FamilyKey(messenger, s, hubConfigured, actions)
                    }
                }
                if (s.frs) item { HandheldPositionOnce(null, actions.sendPositionByHandheld) }
                else {
                    item { HandheldPositionRow(s.handheldPositions, actions.setHandheldPositions) }
                    item { DigipeatRow(s.digipeat, actions) }
                    item { WriteToStation(onChat) }
                }
                item { HandheldHelp(s.frs) }
            }
        }
    }
}

@Composable
private fun HandheldHelp(frs: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text("For a Baofeng UV-5R Mini with the Open-UV5R-Mini firmware, or another radio with a Bluetooth KISS modem. It carries texts, places and positions, without internet or phone network, as far as the radio reaches.", style = MaterialTheme.typography.bodyMedium, color = muted)
    Text("On the radio", style = MaterialTheme.typography.titleSmall)
    Text(
        "1. Install the app APRS KISS or SOFT TNC on it, from the firmware's web page.\n2. Open it on the radio: MENU, BLUETOOTH (it is not under APPS). In SOFT TNC, turn Bluetooth on, and press 0 so that the phone may transmit.\n3. Choose the same ${if (frs) "channel" else "frequency"} on every radio of the family." +
            if (frs) "\n4. At first the radio transmits only on amateur frequencies. Switch it on with = held to see the hidden menu, and set TX LOCK to GMRS. It is there when REGION is US, which is also the one for Canada." else "",
        style = MaterialTheme.typography.bodyMedium, color = muted
    )
    Text("Before you transmit", style = MaterialTheme.typography.titleSmall)
    if (frs) Text(
        "In Canada, FRS and GMRS need no licence and no call sign. Use low power: at most 2 W, and 0.5 W on channels 8 to 14.\n\nIn the US, FRS needs no licence, but GMRS does (a fee, no exam), and you say its call sign by voice.\n\nBoth countries allow only radios certified for these channels. As far as we know the UV-5R Mini is not, so using it there is your own decision. Other countries have other rules.\n\n" +
            "Ready keeps to the limits on data: a packet lasts at most one second, the next one waits 35 seconds, and each goes out once, only because you sent something. So nobody confirms by itself: ask for an answer, and send again if none comes. A packet holds about 40 letters, and a message at most 6 packets. Do not use it through a repeater.",
        style = MaterialTheme.typography.bodyMedium, color = muted
    ) else Text(
        "On amateur frequencies each person who transmits needs a licence, and uses their own call sign. Encryption is not allowed there, so everyone who listens can read what you send. Your family's key only proves who wrote it. Use a frequency where packet data is allowed, and not the public APRS one for long talks.",
        style = MaterialTheme.typography.bodyMedium, color = muted
    )
}

@Composable
private fun CallSignField(saved: String, onSave: suspend (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var typed by rememberSaveable(saved) { mutableStateOf(saved) }
    val call = CallSign.of(typed)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            typed, { typed = it.uppercase().take(9) }, Modifier.weight(1f).testTag("call_sign"), singleLine = true, label = { Text("Your call sign") }, isError = typed.isNotBlank() && call == null,
            supportingText = { Text(if (typed.isNotBlank() && call == null) "Such as VA2ABC or VA2ABC-7" else "With a number from 1 to 15 after it if you have several radios, such as VA2ABC-7") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)
        )
        if (call != null && call != saved) Button({ scope.launch { onSave(call) } }, Modifier.testTag("call_sign_save")) { Text("Save") }
    }
}

@Composable
private fun FindHandheld(ready: Boolean, actions: MessagesActions) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf("") }
    val found = remember { mutableStateMapOf<String, String>() }
    val permissions = buildList {
        addAll(BleLink.PERMISSIONS)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (BleLink.PERMISSIONS.all { got[it] == true }) { problem = ""; found.clear(); searching = true }
        else problem = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Allow \"Nearby devices\" for Ready in Android's settings to find a radio." else "Android needs location allowed to search for Bluetooth radios."
    }
    if (searching) LaunchedEffect(Unit) {
        withTimeoutOrNull(30_000) { BleLink.scan(context, KissRadio.KIND).catch { problem = it.message ?: "Bluetooth could not search" }.collect { (a, n) -> found[a] = n } }
        if (found.isEmpty() && problem.isEmpty()) problem = "No radio found. Is APRS KISS or SOFT TNC open on it, with Bluetooth on, and not connected to another app?"
        searching = false
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ ask.launch(permissions) }, enabled = ready && !searching, modifier = Modifier.testTag("handheld_search")) { Text(if (searching) "Searching…" else "Search with Bluetooth") }
        if (!ready) Text("Save your call sign first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for ((a, n) in found) ReadyCard(Modifier.fillMaxWidth(), onClick = { searching = false; scope.launch { actions.setHandheld("ble:$a", n) } }) {
            Column(Modifier.padding(12.dp)) { Text(n, style = MaterialTheme.typography.titleSmall); Text("$a. Tap to connect.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun HandheldNow(messenger: Messenger, s: MessagingSettings, actions: MessagesActions) {
    val scope = rememberCoroutineScope()
    val h by messenger.handheldState.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(s.handheldName, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium); HandheldBadge(s, h) }
        val about = listOfNotNull(
            h.battery?.let { "Battery $it%" },
            if (h.heardAt > 0) "Last heard a station at ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(h.heardAt))}" else if (h.status == RadioState.Status.ON) "No station heard yet" else null
        )
        if (about.isNotEmpty()) Text(about.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (h.error.isNotEmpty()) Text(h.error, color = MaterialTheme.colorScheme.error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (h.status != RadioState.Status.ON && !s.paused) OutlinedButton({ messenger.reconnectHandheld() }) { Text("Try again") }
            TextButton({ scope.launch { actions.setHandheld("", "") } }, Modifier.testTag("handheld_remove")) { Text("Disconnect") }
        }
    }
}

@Composable
private fun DigipeatRow(on: Boolean, actions: MessagesActions) {
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text("Ask repeaters to pass it on", style = MaterialTheme.typography.titleSmall)
            Text("APRS repeaters (digipeaters) that hear you then send it once more, which reaches further. Only useful on your region's APRS frequency.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, { scope.launch { actions.setDigipeat(it) } }, Modifier.testTag("handheld_digipeat"))
    }
}

/** Ordinary APRS messages, for people without Ready. */
@Composable
private fun WriteToStation(onChat: (String) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val call = CallSign.of(typed)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Write to a call sign", style = MaterialTheme.typography.titleSmall)
        Text("For someone without Ready: any APRS radio or app shows the message and can answer.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                typed, { typed = it.uppercase().take(9) }, Modifier.weight(1f).testTag("station_call"), singleLine = true, label = { Text("Their call sign") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)
            )
            Button({ call?.let { onChat(Chats.APRS + it) } }, enabled = call != null, modifier = Modifier.testTag("station_open")) { Text("Write") }
        }
    }
}
