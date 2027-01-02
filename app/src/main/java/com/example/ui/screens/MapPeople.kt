package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.data.local.PositionSharing
import com.example.data.local.PhonePosition
import com.example.data.repository.PeoplePositions
import com.example.data.repository.PersonPosition
import com.example.data.repository.Route
import java.util.Locale
import kotlin.math.roundToInt

/** "Share my position" as the map shows it. [hub]: whether this phone is connected to one; without it, a [radio] or [near]by phones there is nobody to share with. */
data class SharingState(
    val hub: Boolean = false,
    val saved: PositionSharing = PositionSharing(),
    val error: String = "",
    /** Household members, to pick a name from. */
    val names: List<String> = emptyList(),
    val onStart: (name: String) -> Unit = {},
    val onRename: (name: String) -> Unit = {},
    val onStop: () -> Unit = {},
    /** Whether this phone has a MeshCore radio, and by which way positions go. */
    val radio: Boolean = false,
    val route: Route = Route.AUTO,
    val onRoute: (Route) -> Unit = {},
    val onSendNow: () -> Unit = {},
    /** When this phone's position last went over MeshCore; 0 when it has not. */
    val radioSentAt: Long = 0,
    /** Whether messages go from phone to phone, and when the position was last given to nearby phones; 0 when it has not been. */
    val near: Boolean = false,
    val nearSentAt: Long = 0,
    /** Whether there is a handheld radio with a call sign, whether the position goes that way too, and when it last did. */
    val handheld: Boolean = false,
    val byHandheld: Boolean = false,
    val onHandheld: (Boolean) -> Unit = {},
    val handheldSentAt: Long = 0,
    /** The handheld radio is on FRS or GMRS: the position only goes that way when the user taps for it. */
    val frs: Boolean = false,
    val onHandheldOnce: () -> Unit = {},
    /** Turns family sharing on again. */
    val onResume: () -> Unit = {}
) {
    val possible get() = otherWays || handheld && byHandheld
    /** Apart from the handheld radio, which has a switch of its own. */
    val otherWays get() = route.canShare(hub, radio, near)
}

private val PERSON_COLORS = listOf(0xFF7C3AED, 0xFFC2410C, 0xFF0F766E, 0xFFBE185D, 0xFF4D7C0F, 0xFFB91C1C, 0xFF0369A1, 0xFFA16207).map { Color(it) }

/** The same colour for a person as in the Hub's browsers; grey when their position is old. */
internal fun personColor(p: PersonPosition, now: Long): Color =
    if (p.isStale(now)) Color(0xFF6B7280) else PERSON_COLORS[(p.id.fold(0L) { h, c -> (h * 31 + c.code) and 0xFFFFFFFFL } % PERSON_COLORS.size).toInt()]

internal fun personAge(p: PersonPosition, now: Long): String = timeAgo(p.at, now)

private fun timeAgo(at: Long, now: Long): String {
    val s = (now - at).coerceAtLeast(0) / 1000
    return when {
        s < 45 -> "now"
        s < 60 -> "less than a minute ago"
        s < 3600 -> "${s / 60} min ago"
        else -> "${s / 3600} h ${s / 60 % 60} min ago"
    }
}

internal fun personDetail(p: PersonPosition, now: Long, imperial: Boolean): String = listOfNotNull(
    personAge(p, now),
    p.acc?.let { a -> (if (imperial) a * 3.28084 else a).let { "±${if (a < 10) String.format(Locale.US, "%.1f", it) else it.roundToInt().toString()} ${if (imperial) "ft" else "m"}" } }
).joinToString(" · ")

/** Who shares their position, and the switch to share this phone's. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeopleSheet(
    others: List<PersonPosition>, mine: PersonPosition?, sharing: SharingState, now: Long, imperial: Boolean, from: Pair<Double, Double>?,
    onAllowed: () -> Unit, onShow: (PersonPosition) -> Unit, onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(PhonePosition.allowed(context)) }
    var precise by remember { mutableStateOf(has(Manifest.permission.ACCESS_FINE_LOCATION)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf(sharing.saved.name) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    if (renaming) MyNameDialog(sharing.saved.name, sharing.names, onSave = { name = it; sharing.onRename(it); renaming = false }) { renaming = false }
    fun look() { allowed = PhonePosition.allowed(context); precise = has(Manifest.permission.ACCESS_FINE_LOCATION) }
    // It can also be changed in Android's settings.
    LifecycleResumeEffect(Unit) { look(); onPauseOrDispose { } }
    val permissions = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION)
        // For the notification that says that the position is being shared.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    fun start() { asked = false; onAllowed(); sharing.onStart(name) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        look()
        refused = !precise
        if (allowed) start()
    }
    val on = sharing.saved.on

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("people_sheet"), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text("People", style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Share my position", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    // While all sharing is off, the choice can only be taken back here.
                    if (sharing.saved.paused) Switch(sharing.saved.chosen, { if (!it) sharing.onStop() }, Modifier.testTag("share_position_switch"), enabled = sharing.saved.chosen)
                    else Switch(on || asked, { if (it) asked = true else { asked = false; if (on) sharing.onStop() } }, Modifier.testTag("share_position_switch"))
                }
            }
            if (sharing.saved.paused) item {
                SharingOffNote(if (sharing.saved.chosen) "Family sharing is off, so your position is not shared. It is again once you turn it on." else "Family sharing is off. Turn it on to share your position.", sharing.onResume)
            }
            if (asked && !on && !sharing.saved.paused) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Your name on the map") }, modifier = Modifier.fillMaxWidth().testTag("share_position_name"))
                    if (sharing.names.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sharing.names) { n -> FilterChip(name == n, { name = n }, { Text(n) }) }
                    }
                    Text(
                        (if (sharing.hub) "Everyone who can open your Hub, in a browser or this app, and your family's phones near them, will see exactly where this phone is until you turn this off, also while Ready is closed. It uses GPS all the time, which drains the battery faster. "
                        else "Everyone ${if (sharing.byHandheld && !sharing.otherWays) "who listens to your handheld radio's frequency" else if (!sharing.near) "in the family's MeshCore channel" else if (sharing.radio) "with your family's key, by MeshCore or on phones nearby," else "whose phone has your family's key"} will see exactly where this phone is until you turn this off, also while Ready is closed. ") +
                            "Your last position stays visible for up to 24 hours when the phone goes quiet.",
                        style = MaterialTheme.typography.bodySmall, color = muted
                    )
                    Button({ if (precise) start() else ask.launch(permissions) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("share_position_start")) { Text("Share") }
                }
            }
            if (on) item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!allowed) Text("Ready may not use this phone's location, so nothing is shared.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    else if (sharing.error.isEmpty() && sharing.possible) Text(
                        if (mine != null && sharing.route != Route.MESH && sharing.route != Route.NEARBY) "Shared as ${sharing.saved.name}: ${personDetail(mine, now, imperial)}"
                        else if (sharing.radioSentAt > 0) "Shared as ${sharing.saved.name} by MeshCore: ${timeAgo(sharing.radioSentAt, now)}"
                        else if (sharing.handheldSentAt > 0 && !sharing.near) "Shared as ${sharing.saved.name} by handheld radio: ${timeAgo(sharing.handheldSentAt, now)}"
                        else if (sharing.nearSentAt > 0) "Shared as ${sharing.saved.name} with nearby phones: ${timeAgo(sharing.nearSentAt, now)}"
                        else "Finding your position…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton({ renaming = true }, Modifier.testTag("share_position_rename")) { Text("Change my name") }
                    if (allowed && !precise) Text("Android only gives Ready your approximate position. Allow the precise one to be found within metres.", style = MaterialTheme.typography.bodyMedium)
                    if (!precise) OutlinedButton({ ask.launch(permissions) }) { Text(if (allowed) "Allow precise location" else "Allow location") }
                }
            }
            if (on && (sharing.radio || sharing.near || !sharing.otherWays)) item {
                val ways = listOfNotNull(Route.HUB.takeIf { sharing.hub }, Route.MESH.takeIf { sharing.radio }, Route.NEARBY.takeIf { sharing.near })
                // What was chosen among others that are gone, or the only one there is.
                val route = if (sharing.route == Route.HUB && !sharing.hub) Route.AUTO else sharing.route
                val used = if (route == Route.AUTO || route == Route.BOTH) ways else ways.filter { it == route }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (ways.size > 1 || !sharing.otherWays && ways.isNotEmpty()) LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf(Route.AUTO) + ways + listOfNotNull(Route.BOTH.takeIf { ways.size > 1 })) { r ->
                            FilterChip(route == r, { sharing.onRoute(r) }, { Text(if (r == Route.BOTH && ways.size == 2) "Both" else r.label) }, modifier = Modifier.testTag("position_route_${r.name}"))
                        }
                    }
                    if (!sharing.possible) Text(
                        when {
                            ways.isEmpty() -> "There is no way to share it now. Connect a Hub or a radio, or turn on nearby phones in Messages."
                            route == Route.MESH -> "No radio is connected to this phone, so nothing is shared. Choose another way."
                            else -> "Nearby phones are off, so nothing is shared. Choose another way, or turn them on in Messages."
                        }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error
                    ) else if (!sharing.otherWays) Text("Only by the handheld radio.", style = MaterialTheme.typography.bodySmall, color = muted)
                    else Text(
                        listOfNotNull(
                            when {
                                used.size == 1 && sharing.hub && route != Route.HUB && used[0] != Route.HUB -> if (route == Route.MESH) "Only by MeshCore, and not passed on to the Hub." else "Only by nearby phones, and not passed on to the Hub."
                                used == listOf(Route.HUB) -> "Only through the Hub."
                                used == listOf(Route.MESH) -> "By MeshCore, to everyone in the family channel."
                                used == listOf(Route.NEARBY) -> "By nearby phones."
                                route == Route.AUTO && sharing.hub && sharing.radio -> "Through the Hub${if (sharing.near) " and nearby phones" else ""}, and by MeshCore when the Hub is out of reach or someone with a radio has been away from it."
                                else -> used.map { when (it) { Route.HUB -> "through the Hub"; Route.MESH -> "by MeshCore"; else -> "by nearby phones" } }
                                    .let { it.dropLast(1).joinToString(", ") + " and " + it.last() }.replaceFirstChar { it.uppercase() } + "."
                            },
                            "Phones of the family that get it pass it on to those near them.".takeIf { Route.NEARBY !in used },
                            "MeshCore sends it every 10 minutes, or after 3 when you moved more than 500 m.".takeIf { Route.MESH in used },
                            "Nearby phones get it every 5 minutes, or every minute while you move, and carry it to the rest of the family.".takeIf { Route.NEARBY in used }
                        ).joinToString(" "),
                        style = MaterialTheme.typography.bodySmall, color = muted
                    )
                    if (Route.MESH in used) OutlinedButton(sharing.onSendNow, Modifier.testTag("position_send_now")) { Text("Send now by MeshCore") }
                }
            }
            if (sharing.handheld && sharing.frs && !sharing.saved.paused) item { HandheldPositionOnce(sharing.handheldSentAt.takeIf { it > 0 }?.let { timeAgo(it, now) }, sharing.onHandheldOnce) }
            if (on && sharing.handheld && !sharing.frs) item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    HandheldPositionRow(sharing.byHandheld, sharing.onHandheld)
                    if (sharing.byHandheld && !sharing.radio) OutlinedButton(sharing.onSendNow, Modifier.testTag("position_send_handheld")) { Text("Send now by handheld") }
                }
            }
            if (refused && !precise) item {
                // After two refusals Android no longer asks.
                OutlinedButton({ runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) } }) { Text("Change it in Android's settings") }
            }
            if (!on && sharing.saved.forget) item { Text("Off. Your last position is removed as soon as your Hub can be reached.", style = MaterialTheme.typography.bodyMedium) }
            if (sharing.error.isNotEmpty()) item { Text(sharing.error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            if (others.isEmpty()) item { Text("Nobody else shares their position now.", style = MaterialTheme.typography.bodyMedium, color = muted) }
            items(others, key = { it.id }) { p ->
                Row(Modifier.fillMaxWidth().clickable { onShow(p) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(38.dp).background(personColor(p, now), CircleShape), contentAlignment = Alignment.Center) { Text(p.initials, color = Color.White, style = MaterialTheme.typography.labelLarge) }
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        val away = from?.let { (lat, lon) -> "${distance(PeoplePositions.metres(lat, lon, p.lat, p.lon), imperial)} away" }
                        Text(listOfNotNull(if (p.isStale(now)) "Last seen ${personAge(p, now)}" else personDetail(p, now, imperial), away).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                }
            }
        }
    }
}
