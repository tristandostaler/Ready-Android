package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.repository.StandInHelper
import com.example.data.repository.StandInPhones
import com.example.data.repository.StandInState
import com.example.ui.components.ReadyCard
import com.example.ui.components.readyAmbientBackground
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One phone standing in for the Hub: turning it on here, and what this phone has from another one that does. */
@Composable
fun StandInScreen(phones: StandInPhones, hasHub: Boolean, hubAway: Boolean, onBack: () -> Unit) {
    val state by phones.state.collectAsStateWithLifecycle()
    val helper by phones.helper.collectAsStateWithLifecycle()
    val typed by phones.typed.collectAsStateWithLifecycle()
    val hasKey by produceState<Boolean?>(null, hubAway, state.on) { value = phones.hasKey() }
    val scope = rememberCoroutineScope()
    StandInContent(state, helper, typed, hasHub, hasKey, hubAway, phones::start, phones::stop, { phones.typed.value = it }, { scope.launch { phones.look(byUser = true) } }, onBack)
}

@Composable
internal fun StandInContent(
    state: StandInState, helper: StandInHelper, typed: String, hasHub: Boolean, hasKey: Boolean?, hubAway: Boolean,
    onStart: () -> Unit, onStop: () -> Unit, onTyped: (String) -> Unit, onLook: () -> Unit, onBack: () -> Unit
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(10_000); now = System.currentTimeMillis() } }
    Column(Modifier.fillMaxSize().readyAmbientBackground()) {
        SubPageTopBar("Stand-in Hub", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Small("When your Hub is down or out of reach, one phone can stand in for it. The family's phones then share their changes through that phone. Once any of them reaches the Hub, it brings everything.")
            if (!hasHub) {
                Part("No Hub on this phone") { Small("This is for phones that sync with the same Hub. To give your plan to another phone without a Hub, use Share nearby.") }
                return@Column
            }
            Part("This phone") {
                if (state.on) {
                    Text("Standing in for the Hub", Modifier.testTag("standin_on"), fontWeight = FontWeight.SemiBold)
                    if (state.hubBack) Text("The Hub is back. You can stop this; it stops by itself when no phone has used it for 30 minutes.", style = MaterialTheme.typography.bodyMedium)
                    if (state.addresses.isNotEmpty()) {
                        Small("Phones on the same network find it by themselves. If one does not, type this address there:")
                        SelectionContainer { Column { state.addresses.forEach { Text("$it:${state.port}", fontFamily = FontFamily.Monospace) } } }
                    } else Small("This phone is on no local network. Connect it to a Wi-Fi, which needs no internet, or turn on its hotspot for the others.")
                    if (state.guests.isEmpty()) Small("No phone has used it yet.")
                    state.guests.entries.sortedByDescending { it.value }.forEach { (name, at) -> Text("$name · ${ago(now - at)}", style = MaterialTheme.typography.bodyMedium) }
                    OutlinedButton(onStop, Modifier.fillMaxWidth().testTag("standin_stop")) { Text("Stop standing in") }
                } else {
                    Small("Do this on one phone only, best the one that stays charged. It keeps running with the screen off.")
                    if (hasKey == false) Small("First update the Hub to version 1.68 or later and sync this phone once. Every phone needs that before the Hub goes away.")
                    if (state.problem.isNotEmpty()) Text(state.problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Button(onStart, Modifier.fillMaxWidth().testTag("standin_start"), enabled = hasKey == true) { Text("Stand in for the Hub") }
                }
            }
            if (!state.on) Part("Another phone stands in") {
                Text(
                    when {
                        helper.at > 0 -> "Shared with ${helper.name}'s phone (${helper.way}) · ${ago(now - helper.at)}"
                        helper.looking -> "Looking…"
                        hubAway -> "Your Hub does not answer. Ready looks for a phone that stands in while the app is open."
                        else -> "Your Hub is in reach, so none is needed."
                    }, Modifier.testTag("standin_helper"), style = MaterialTheme.typography.bodyMedium
                )
                if (helper.problem.isNotEmpty() && !helper.looking) Small(helper.problem)
                OutlinedTextField(typed, onTyped, Modifier.fillMaxWidth().testTag("standin_address"), label = { Text("Its address, if it is not found") }, placeholder = { Text("192.168.1.20") }, singleLine = true)
                OutlinedButton(onLook, Modifier.fillMaxWidth().testTag("standin_look"), enabled = !helper.looking && hasKey == true) { Text(if (helper.looking) "Looking…" else "Look now") }
            }
            Part("Good to know") {
                Small("Phones must be on the same Wi-Fi or hotspot, or connected as nearby phones: turn that on in the settings of Messages.")
                Small("If two people change the same field, the newer change is kept. The other is in Activity & undo.")
                Small("The document vault and browsers on computers need the real Hub. Messages and positions go by nearby phones or radio, not through this.")
            }
        }
    }
}

private fun ago(ms: Long): String = when { ms < 60_000 -> "just now"; ms < 3_600_000 -> "${ms / 60_000} min ago"; else -> "${ms / 3_600_000} h ago" }

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Part(title: String, content: @Composable () -> Unit) = ReadyCard(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}
