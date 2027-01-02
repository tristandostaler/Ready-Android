package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.bitchat.BitBluetooth
import com.example.bitchat.BitPeer
import com.example.data.local.MessagingSettings
import com.example.data.repository.BitPerson
import com.example.data.repository.Chats
import com.example.data.repository.MessageIds
import com.example.data.repository.Messenger
import com.example.nearby.NearSupport
import com.example.nearby.Way
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

/** How Bitchat is doing, on the card with all ways. */
@Composable
internal fun BitchatRow(messenger: Messenger, s: MessagingSettings) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Nothing is made for those who do not use it.
    if (!s.bitchat) { WayRow("Bitchat", "") { ReadyBadge("OFF") }; return }
    val peers by messenger.bitchat.mesh.peers.collectAsState()
    val problem by messenger.bitchat.problem.collectAsState()
    WayRow("Bitchat", peers.mapNotNull { it.family }.distinct().joinToString()) {
        if (s.paused) ReadyBadge("PAUSED", ReadyTone.YELLOW) else if (peers.isEmpty()) ReadyBadge("SEARCHING", ReadyTone.BLUE) else ReadyBadge("${peers.size} IN REACH", ReadyTone.GREEN)
    }
    if (!s.paused && problem.isNotEmpty()) Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    if (!s.paused && problem.isEmpty() && peers.isNotEmpty() && peers.none { it.family != null }) Text("Nobody of your family yet.", style = MaterialTheme.typography.bodySmall, color = muted)
}

@Composable
private fun WayRow(title: String, about: String, badge: @Composable () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    badge()
}

/** Over a conversation with a stranger, or the public one: who reads it, and who it is. */
@Composable
internal fun BitchatNote(messenger: Messenger, chat: String, title: String, names: List<String>, onMoved: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var linking by rememberSaveable(chat) { mutableStateOf(false) }
    var blocking by rememberSaveable(chat) { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    if (chat == Chats.PUBLIC) {
        Text("Anyone near with Bitchat can read and answer this. It is not for your family only.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("bitchat_public_note"), style = MaterialTheme.typography.bodySmall, color = muted)
        return
    }
    val fingerprint = chat.drop(2)
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
        Text("Someone with Bitchat. Names there are free to choose: ask in person before you trust it.", style = MaterialTheme.typography.bodySmall, color = muted)
        Row {
            TextButton({ linking = true }, Modifier.testTag("bitchat_link")) { Text("I know them") }
            TextButton({ blocking = true }, Modifier.testTag("bitchat_block")) { Text("Block") }
        }
    }
    if (linking) LinkDialog(fingerprint, names, { linking = false }) { n -> linking = false; scope.launch { messenger.bitchat.link(fingerprint, n); onMoved(Chats.person(n)) } }
    if (blocking) AlertDialog(
        { blocking = false }, title = { Text("Block $title?") }, text = { Text("What they wrote is deleted, and nothing more from them is shown. You can undo the block on the Bitchat page, but not the deletion.") },
        confirmButton = { TextButton({ blocking = false; scope.launch { messenger.bitchat.block(fingerprint, title); onMoved("") } }, Modifier.testTag("bitchat_block_confirm")) { Text("Block") } },
        dismissButton = { TextButton({ blocking = false }) { Text("Cancel") } }
    )
}

/** Whose phone it is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LinkDialog(fingerprint: String, names: List<String>, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismiss, title = { Text("Who is this?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { names.forEach { n -> FilterChip(name == n, { name = n }, { Text(n) }) } }
                OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth().testTag("bitchat_link_name"))
                Text("From then on they get what you write to the family, and what they write shows under this name. So be sure: in their Bitchat app, the fingerprint of their key must start with", style = MaterialTheme.typography.bodySmall)
                Text(fingerprint.take(16).uppercase().chunked(4).joinToString(" "), style = MaterialTheme.typography.titleSmall)
            }
        },
        confirmButton = { TextButton({ onSave(name.trim()) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("bitchat_link_save")) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

/** Bitchat: on or off, the name everyone sees, and who is there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BitchatSheet(messenger: Messenger, s: MessagingSettings, names: List<String>, actions: MessagesActions, onResume: () -> Unit, onOpen: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val can = remember { BitBluetooth.supported(context) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refused = !NearSupport.allowed(context, Way.BLUETOOTH)
        if (!refused) scope.launch { actions.setBitchat(true) }
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("bitchat_sheet"), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { Text("Bitchat", style = MaterialTheme.typography.titleLarge) }
            if (s.paused) item { SharingOffNote("Family sharing is off. Bitchat connects once you turn it on.", onResume) }
            item { Text("Messages and small pictures over Bluetooth, without internet, Hub or radio, also to people who have the free Bitchat app on an iPhone or Android phone instead of Ready. Every phone with Bitchat around passes them on, up to seven phones far. What you write to your family or one person is encrypted for them.", color = muted, style = MaterialTheme.typography.bodyMedium) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Use Bitchat", style = MaterialTheme.typography.titleSmall)
                        Text(if (can) "Uses more battery. Strangers near you with Bitchat can see that a phone is here, and write to you." else "This phone has no Bluetooth LE.", style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                    Switch(can && s.bitchat, { want ->
                        refused = false
                        if (!want) scope.launch { actions.setBitchat(false) } else if (NearSupport.allowed(context, Way.BLUETOOTH)) scope.launch { actions.setBitchat(true) }
                        else ask.launch((NearSupport.permissions(Way.BLUETOOTH) + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()).toTypedArray())
                    }, Modifier.testTag("bitchat_on"), enabled = can)
                }
            }
            if (refused) item { Text(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Allow \"Nearby devices\" for Ready in Android's settings to use Bitchat." else "This version of Android needs precise location allowed to find phones. Ready does not use it for anything else here.", color = MaterialTheme.colorScheme.error) }
            if (s.bitchat) {
                item { Nickname(messenger, s, actions) }
                item { InReach(messenger, s, names, onOpen) }
                item { KnownPeople(messenger) }
            }
            item {
                Text(
                    "Your family's phones with Ready know each other by the family key; there is nothing to set up. Someone with a Bitchat app first writes to you, or you to them: then tap \"I know them\". They cannot write to the whole family, only to each person. Your position is never shared this way. " +
                        "Left out: Bitchat's location channels and mail over the internet, groups, and voice and video.",
                    style = MaterialTheme.typography.bodySmall, color = muted
                )
            }
        }
    }
}

@Composable
private fun Nickname(messenger: Messenger, s: MessagingSettings, actions: MessagesActions) {
    val scope = rememberCoroutineScope()
    val made by remember { flow { emit(messenger.bitchat.madeUpName()) }.flowOn(Dispatchers.IO) }.collectAsState("")
    var name by rememberSaveable { mutableStateOf(s.bitName) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(name, { name = it.take(40) }, Modifier.weight(1f).testTag("bitchat_name"), singleLine = true, label = { Text("Name that everyone sees") }, placeholder = { Text(made) })
            TextButton({ scope.launch { actions.setBitName(name.trim()) } }, enabled = name.trim() != s.bitName, modifier = Modifier.testTag("bitchat_name_save")) { Text("Save") }
        }
        Text("Only your family's phones with Ready see \"${s.name}\". Everyone else with Bitchat sees \"${s.bitName.ifBlank { made }}\".", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InReach(messenger: Messenger, s: MessagingSettings, names: List<String>, onOpen: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val scope = rememberCoroutineScope()
    val peers by messenger.bitchat.mesh.peers.collectAsState()
    val known by messenger.bitchat.people.collectAsState(emptyList())
    val problem by messenger.bitchat.problem.collectAsState()
    var linking by remember { mutableStateOf<BitPeer?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("In reach now", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton({ onOpen(Chats.PUBLIC) }, Modifier.testTag("bitchat_public")) { Text("Write to everyone") }
        }
        if (problem.isNotEmpty() && !s.paused) Text(problem, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        if (peers.isEmpty()) Text("Nobody yet. It can take a minute after phones come near.", style = MaterialTheme.typography.bodyMedium, color = muted)
        for (p in peers.take(60)) {
            val person = known.find { it.fingerprint == p.fingerprint }
            val name = p.family ?: person?.name
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(name ?: messenger.bitchat.nameOf(p), style = MaterialTheme.typography.titleSmall)
                    Text(listOfNotNull(if (p.family != null) "Your family, with Ready" else if (person != null) "As ${messenger.bitchat.nameOf(p)}" else null, if (p.direct) "connected" else "through other phones").joinToString(", "), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                if (name == null) TextButton({ linking = p }) { Text("I know them") }
                if (name == null || MessageIds.personKey(name) != MessageIds.personKey(s.name)) TextButton({ onOpen(if (name != null) Chats.person(name) else Chats.bitchat(p.fingerprint)) }, Modifier.testTag("bitchat_write_${p.id}")) { Text("Write") }
            }
        }
    }
    linking?.let { p -> LinkDialog(p.fingerprint, names, { linking = null }) { n -> linking = null; scope.launch { messenger.bitchat.link(p.fingerprint, n) } } }
}

/** Those the user said who they are, and those not wanted, with the way back. */
@Composable
private fun KnownPeople(messenger: Messenger) {
    val scope = rememberCoroutineScope()
    val known by messenger.bitchat.people.collectAsState(emptyList())
    val blocked by messenger.bitchat.blocked.collectAsState(emptyList())
    @Composable fun row(p: BitPerson, label: String, go: suspend () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(p.name); Text(p.id.uppercase().chunked(4).joinToString(" "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        TextButton({ scope.launch { go() } }) { Text(label) }
    }
    val linked = known.filter { it.linked }
    Column {
        if (linked.isNotEmpty()) { Text("People you know with a Bitchat app", style = MaterialTheme.typography.titleMedium); linked.forEach { p -> row(p, "Remove") { messenger.bitchat.unlink(p.fingerprint) } } }
        if (blocked.isNotEmpty()) { Text("Blocked", style = MaterialTheme.typography.titleMedium); blocked.forEach { p -> row(p, "Unblock") { messenger.bitchat.unblock(p.fingerprint) } } }
    }
}
