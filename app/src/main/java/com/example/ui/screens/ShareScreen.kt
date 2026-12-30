package com.example.ui.screens

import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.repository.NearbyShare
import com.example.data.repository.OfferedItem
import com.example.data.repository.ReceiveChoice
import com.example.data.repository.ReceiveState
import com.example.data.repository.SendState
import com.example.data.repository.ShareContents
import com.example.data.repository.ShareGroup
import com.example.data.repository.ShareItem
import com.example.nearby.NearSupport
import com.example.nearby.ShareLink
import com.example.nearby.Way
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Giving Ready and what is in it to a phone nearby, and getting it from one. */
@Composable
fun ShareScreen(share: NearbyShare, link: MutableStateFlow<ShareLink?>, onToast: (String) -> Unit, onBack: () -> Unit) {
    val sending by share.sending.collectAsStateWithLifecycle()
    val receiving by share.receiving.collectAsStateWithLifecycle()
    val opened by link.collectAsStateWithLifecycle()
    var receive by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(opened) { if (opened != null) receive = true }
    LaunchedEffect(Unit) { if (receiving != ReceiveState.Idle) receive = true }

    Column(Modifier.fillMaxSize().readyAmbientBackground()) {
        SubPageTopBar("Share nearby", onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tab("Send", !receive, "share_tab_send", Modifier.weight(1f)) { receive = false }
            Tab("Receive", receive, "share_tab_receive", Modifier.weight(1f)) { receive = true }
        }
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            if (receive) Receive(share, receiving, opened, { link.value = null }) else Send(share, sending, onToast)
        }
    }
}

@Composable
private fun Tab(text: String, on: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    if (on) Button(onClick, modifier.testTag(tag)) { Text(text) } else OutlinedButton(onClick, modifier.testTag(tag)) { Text(text) }
}

@Composable
private fun Small(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) = Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
private fun Part(title: String? = null, content: @Composable () -> Unit) = ReadyCard(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

private val EDGES = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)

// ---------------- Choosing ----------------

/** One line in a list to choose from. */
private class Line(val key: String, val group: ShareGroup, val title: String, val detail: String, val bytes: Long)

private fun LazyListScope.chooser(lines: List<Line>, chosen: Set<String>, open: Set<String>, onOpen: (Set<String>) -> Unit, onChoose: (Set<String>) -> Unit) {
    val groups = lines.groupBy { it.group }
    ShareGroup.entries.filter { it in groups }.forEach { g ->
        val own = groups.getValue(g)
        val keys = own.map { it.key }
        val n = keys.count { it in chosen }
        item(key = "group-${g.name}") {
            val state = when (n) { 0 -> ToggleableState.Off; own.size -> ToggleableState.On; else -> ToggleableState.Indeterminate }
            Row(Modifier.fillMaxWidth().clickable { onOpen(if (g.name in open) open - g.name else open + g.name) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TriStateCheckbox(state, { onChoose(if (n == own.size) chosen - keys.toSet() else chosen + keys) }, Modifier.testTag("share_group_${g.name}").semantics { contentDescription = "All of ${g.label}" })
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(g.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
                        if (g.personal) ReadyBadge("Personal", ReadyTone.YELLOW)
                    }
                    val size = own.sumOf { it.bytes }
                    Small((if (n in 1 until own.size) "$n of ${own.size}" else "${own.size}") + if (size >= 1_000) " · ${sizeLabel(size)}" else "")
                }
                Icon(if (g.name in open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (g.name in open) "Hide the list" else "Choose one by one")
            }
        }
        if (g.name in open) items(own, key = { it.key }) { l ->
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp).toggleable(l.key in chosen, role = Role.Checkbox) { onChoose(if (it) chosen + l.key else chosen - l.key) }.testTag("share_item_${l.key}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(l.key in chosen, null, Modifier.padding(12.dp))
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    Text(l.title, style = MaterialTheme.typography.bodyMedium)
                    listOf(l.detail, if (l.bytes >= 1_000) sizeLabel(l.bytes) else "").filter { it.isNotEmpty() }.joinToString(" · ").takeIf { it.isNotEmpty() }?.let { Small(it) }
                }
            }
        }
    }
}

// ---------------- Send ----------------

@Composable
private fun Send(share: NearbyShare, state: SendState, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    when (state) {
        is SendState.Starting -> Busy(state.step, null) { share.stopSending() }
        is SendState.On -> Sharing(state) { share.stopSending() }
        else -> {
            val items by produceState<List<ShareItem>?>(null) { value = runCatching { share.list() }.getOrDefault(emptyList()) }
            var chosen by remember { mutableStateOf(emptySet<String>()) }
            var open by remember { mutableStateOf(emptySet<String>()) }
            var ownWifi by rememberSaveable { mutableStateOf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) }
            fun start() { share.send(items.orEmpty().filter { it.key in chosen }, ownWifi) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { start() }
            LazyColumn(Modifier.fillMaxSize().testTag("share_send_list"), contentPadding = EDGES, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (state is SendState.Failed) item { Part { Small(state.message, LocalFieldsteadStatusColors.current.critical) } }
                item {
                    Part("The Ready app") {
                        Small("The other phone gets the app itself${if (share.apkBytes > 0) " (${sizeLabel(share.apkBytes)})" else ""}, with no internet and no app store. If it has Ready already, it only gets what you choose below.")
                        OutlinedButton({ scope.launch { runCatching { context.startActivity(share.apkIntent()) }.onFailure { onToast(it.message ?: "The app file could not be shared") } } }, Modifier.fillMaxWidth().testTag("share_apk_file")) {
                            Text("Send only the app file another way")
                        }
                        Small("With Android's own sharing: Quick Share, Bluetooth, a messenger…")
                    }
                }
                item {
                    Column(Modifier.padding(top = 10.dp)) {
                        Text("Also send from this phone", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Small("Nothing is sent unless you tick it. Your vault, passwords, logins and keys are never sent.")
                        val all = items.orEmpty().map { it.key }.toSet()
                        if (items == null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 12.dp))
                        else TextButton({ chosen = if (chosen.size == all.size) emptySet() else all }, Modifier.testTag("share_all")) { Text(if (chosen.size == all.size) "Clear all" else "Select everything") }
                    }
                }
                chooser(items.orEmpty().map { Line(it.key, it.group, it.title, it.detail, it.bytes) }, chosen, open, { open = it }) { chosen = it }
                item {
                    Part("How the phones connect") {
                        Choice("This phone makes a Wi-Fi network", "Works anywhere. The other phone leaves its own Wi-Fi for a moment.", ownWifi, Build.VERSION.SDK_INT >= Build.VERSION_CODES.O, "share_own_wifi") { ownWifi = true }
                        Choice("Both phones are on the same Wi-Fi", "Also a hotspot that one of them has on. Use a network you trust.", !ownWifi, true, "share_same_wifi") { ownWifi = false }
                        val size = items.orEmpty().filter { it.key in chosen }.sumOf { it.bytes }
                        Button({
                            val need = if (ownWifi && !NearSupport.allowed(context, Way.WIFI)) NearSupport.permissions(Way.WIFI) else emptyList()
                            if (need.isNotEmpty()) ask.launch(need.toTypedArray()) else start()
                        }, Modifier.fillMaxWidth().testTag("share_start"), enabled = items != null) {
                            Text(if (chosen.isEmpty()) "Share the app" else "Share the app and ${chosen.size} thing${if (chosen.size == 1) "" else "s"}" + if (size >= 1_000_000) " (${sizeLabel(size)})" else "")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(title: String, about: String, on: Boolean, enabled: Boolean, tag: String, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(on, enabled = enabled, role = Role.RadioButton, onClick = onClick).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, null, Modifier.padding(end = 12.dp), enabled = enabled)
        Column { Text(title, style = MaterialTheme.typography.bodyMedium); Small(about) }
    }

@Composable
internal fun Sharing(s: SendState.On, onStop: () -> Unit) {
    val link = s.link
    LazyColumn(Modifier.fillMaxSize().testTag("share_on"), contentPadding = EDGES, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Part {
                Text(if (s.items == 0) "Sharing the app" else "Sharing the app and ${s.items} thing${if (s.items == 1) "" else "s"}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (s.guests.isEmpty() && s.downloads == 0L) Small("Waiting for the other phone. It is fine to turn off the screen.")
                if (s.downloads > 0) Small("The app was downloaded${if (s.downloads > 1) " ${s.downloads} times" else ""}.")
                s.guests.forEach { g ->
                    Text(g.name + when { g.done -> ": done"; !g.here -> ": not connected"; g.total == 0L -> ": looking at the list"; else -> ": ${sizeLabel(g.got)} of ${sizeLabel(g.total)}" }, style = MaterialTheme.typography.bodyMedium)
                    if (g.here && !g.done && g.total > 0) LinearProgressIndicator({ (g.got.toFloat() / g.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                }
                OutlinedButton(onStop, Modifier.fillMaxWidth().testTag("share_stop")) { Text("Stop sharing") }
            }
        }
        val wifi = link.wifi
        if (wifi != null) item {
            Part("1. Join this phone's Wi-Fi") {
                Small("Without Ready on the other phone: scan this with its camera, and join. It has no internet: stay on it when Android asks. With Ready, go straight to step 2.")
                Qr(wifi, "Code to join the Wi-Fi")
                SelectionContainer { Text("Network: ${link.ssid}\nPassword: ${link.password}", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace) }
            }
        }
        item {
            Part(if (wifi != null) "2. Get Ready and what you share" else "Scan this with the other phone") {
                Small("Without Ready: scan it with the camera, open the page, and install the app from there. With Ready: open Share nearby → Receive on that phone, and scan it there.")
                Qr(link.url, "Code to get what is shared")
                SelectionContainer {
                    Text((if (s.app) "Page: ${link.page}\n" else "") + "Address: ${link.hosts.first()}:${link.port}\nCode: ${ShareLink.shown(link.code)}", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                }
                Small("Whoever scans this code can get what you chose, until you stop.")
            }
        }
    }
}

/** Black on white in every theme: cameras need that. */
@Composable
internal fun Qr(text: String, about: String) {
    val squares = remember(text) { ShareLink.qr(text) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(18.dp).semantics { contentDescription = about }) {
            Canvas(Modifier.size(230.dp)) {
                // Whole pixels, so that no thin lines show between the squares.
                val n = squares.size
                val step = (size.width / n).toInt().coerceAtLeast(1).toFloat()
                val off = (size.width - step * n) / 2
                squares.forEachIndexed { y, row -> row.forEachIndexed { x, dark -> if (dark) drawRect(Color.Black, Offset(off + x * step, off + y * step), Size(step, step)) } }
            }
        }
    }
}

// ---------------- Receive ----------------

@Composable
private fun Busy(step: String, progress: Float?, below: String = "", onStop: () -> Unit) = Column(Modifier.fillMaxSize().padding(16.dp)) {
    Part {
        Text(step, style = MaterialTheme.typography.titleMedium)
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
        if (below.isNotEmpty()) Small(below)
        OutlinedButton(onStop, Modifier.fillMaxWidth().testTag("share_cancel")) { Text("Cancel") }
    }
}

@Composable
private fun Receive(share: NearbyShare, state: ReceiveState, opened: ShareLink?, onUsed: () -> Unit) {
    val context = LocalContext.current
    when (state) {
        is ReceiveState.Connecting -> Busy(state.step, null) { share.stopReceiving() }
        is ReceiveState.Running -> Busy(state.step, if (state.total > 0) (state.got.toFloat() / state.total).coerceIn(0f, 1f) else null, if (state.total > 0) "${sizeLabel(state.got)} of ${sizeLabel(state.total)}. Keep the phones close together." else "") { share.stopReceiving() }
        is ReceiveState.Offer -> Offer(state, { share.accept(it) }) { share.stopReceiving() }
        is ReceiveState.JoinWifi -> Column(Modifier.fillMaxSize().padding(16.dp)) {
            Part("Join the other phone's Wi-Fi") {
                Small("This version of Android does not let Ready do it. Join this network in Android's settings, stay on it when Android says that it has no internet, then come back.")
                SelectionContainer { Text("Network: ${state.link.ssid}\nPassword: ${state.link.password}", fontFamily = FontFamily.Monospace) }
                OutlinedButton({ runCatching { context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } }, Modifier.fillMaxWidth()) { Text("Open Wi-Fi settings") }
                Button({ share.retry() }, Modifier.fillMaxWidth()) { Text("I joined it") }
                TextButton({ share.stopReceiving() }) { Text("Cancel") }
            }
        }
        is ReceiveState.Done -> LazyColumn(Modifier.fillMaxSize(), contentPadding = EDGES) { item { Received(state) { share.stopReceiving() } } }
        else -> {
            var scan by remember { mutableStateOf(false) }
            var address by rememberSaveable { mutableStateOf("") }
            var code by rememberSaveable { mutableStateOf("") }
            var wrong by remember { mutableStateOf("") }
            fun go(l: ShareLink) { wrong = ""; onUsed(); share.connect(l) }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = EDGES, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state is ReceiveState.Failed) item {
                    Part {
                        Small(state.message, LocalFieldsteadStatusColors.current.critical)
                        if (state.again) Button({ share.retry() }, Modifier.fillMaxWidth().testTag("share_retry")) { Text("Try again") }
                    }
                }
                if (opened != null) item {
                    Part("Connect to the other phone?") {
                        Small("You opened a link from a phone that shares nearby (${opened.hosts.first()}). You see what it offers before anything is added.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ go(opened) }, Modifier.testTag("share_connect_opened")) { Text("Connect") }
                            TextButton(onUsed) { Text("Cancel") }
                        }
                    }
                }
                item {
                    Part("Get something from another phone") {
                        Small("On the other phone: open Ready → Share nearby, choose what to send, and start. Then scan the code it shows under step 2. No internet needed.")
                        Button({ scan = true }, Modifier.fillMaxWidth().testTag("share_scan")) { Text("Scan the code") }
                        if (wrong.isNotEmpty()) Small(wrong, LocalFieldsteadStatusColors.current.critical)
                    }
                }
                item {
                    Part("Or type it") {
                        Small("Both phones must be on the same Wi-Fi first: join the network that the other phone shows.")
                        OutlinedTextField(address, { address = it.take(40) }, Modifier.fillMaxWidth().testTag("share_address"), label = { Text("Address") }, placeholder = { Text("192.168.1.20:${ShareLink.PORT}") }, singleLine = true)
                        OutlinedTextField(code, { code = it.take(24) }, Modifier.fillMaxWidth().testTag("share_code"), label = { Text("Code") }, singleLine = true)
                        val typed = ShareLink.typed(address, code)
                        OutlinedButton({ typed?.let(::go) }, Modifier.fillMaxWidth().testTag("share_connect"), enabled = typed != null) { Text("Connect") }
                    }
                }
            }
            if (scan) BarcodeScannerDialog({ scan = false }, "Scan the code", "The one under step 2 on the other phone", manual = false) { text ->
                scan = false
                val l = ShareLink.parse(text)
                if (l != null) go(l) else wrong = if (text.startsWith("WIFI:")) "That code is for the Wi-Fi only. Scan the one under it: Ready joins the Wi-Fi by itself." else "That is not a code of Ready's Share nearby page."
            }
        }
    }
}

@Composable
private fun Offer(o: ReceiveState.Offer, onAccept: (ReceiveChoice) -> Unit, onCancel: () -> Unit) {
    if (o.items.isEmpty()) return Column(Modifier.fillMaxSize().padding(16.dp)) {
        Part("Nothing else to get") {
            Small("${o.from} shares only the app itself, which you have. Ask them to tick what they want to send, and start again.")
            Button(onCancel, Modifier.fillMaxWidth()) { Text("Close") }
        }
    }
    // What replaces something of one's own is never chosen for the user.
    var chosen by remember(o) { mutableStateOf(o.items.filter { !it.replaces }.map { "${it.index}" }.toSet()) }
    var open by remember(o) { mutableStateOf(emptySet<String>()) }
    var examples by remember(o) { mutableStateOf(true) }
    var myOwn by remember(o) { mutableStateOf(false) }
    val picked = o.items.filter { "${it.index}" in chosen }
    val plan = picked.any { it.kind == ShareContents.RECORDS }
    LazyColumn(Modifier.fillMaxSize().testTag("share_offer"), contentPadding = EDGES, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Part("${o.from} offers you") {
                Small("Everything is added to what you have; an entry that you have already is not added twice. Nothing of yours is changed, except by Settings, which take the place of yours.")
                if (o.hub) Small("Plan entries also go to the Hub this phone is connected to, for everyone who uses it.")
            }
        }
        chooser(o.items.map { Line("${it.index}", it.group, it.title, if (it.replaces) "Replaces yours · ${it.detail}" else it.detail, it.bytes) }, chosen, open, { open = it }) { chosen = it }
        item {
            Part {
                if (o.examples > 0 && plan) Tick("Remove the ${o.examples} example entries Ready came with", "Only those you never changed.", examples, "share_examples") { examples = it }
                if (picked.any { it.kind == ShareContents.MESSAGES || it.kind == ShareContents.APP }) Tick("Both phones are mine", "Messages written there count as yours here, private conversations come along, and your name does too.", myOwn, "share_my_own") { myOwn = it }
                Button({ onAccept(ReceiveChoice(picked.map { it.index }.toSet(), myOwn, examples && plan && o.examples > 0)) }, Modifier.fillMaxWidth().testTag("share_accept"), enabled = picked.isNotEmpty()) {
                    val size = picked.sumOf { it.bytes }
                    Text("Add ${picked.size} to this phone" + if (size >= 1_000_000) " (${sizeLabel(size)})" else "")
                }
                TextButton(onCancel, Modifier.fillMaxWidth()) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun Tick(title: String, about: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = onChange).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(on, null, Modifier.padding(end = 12.dp))
        Column { Text(title, style = MaterialTheme.typography.bodyMedium); Small(about) }
    }

@Composable
private fun Received(s: ReceiveState.Done, onClose: () -> Unit) = Part("Received from ${s.from}") {
    val r = s.result
    if (r.added.isEmpty() && r.replaced.isEmpty()) Text("Nothing new was added.", style = MaterialTheme.typography.bodyMedium)
    ShareGroup.entries.forEach { g -> r.added[g]?.let { Text("${g.label}: $it added", style = MaterialTheme.typography.bodyMedium) } }
    r.replaced.forEach { Text("$it: replaced", style = MaterialTheme.typography.bodyMedium) }
    if (r.same > 0) Small("${r.same} ${if (r.same == 1) "was" else "were"} here already.")
    r.problems.take(20).forEach { Small(it, LocalFieldsteadStatusColors.current.critical) }
    if (s.hub && ShareGroup.entries.any { it in r.added }) Small("Plan entries go to your Hub with the next sync. The PDFs and files of manuals, receipts and documents stay on this phone.")
    Button(onClose, Modifier.fillMaxWidth().testTag("share_done")) { Text("Done") }
}
