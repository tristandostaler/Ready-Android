package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.PhonePosition
import com.example.data.local.ReadyCalc
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyWaypoint
import com.example.data.repository.MessageIds
import com.example.data.repository.RichMessages
import com.example.data.repository.SharedPlace
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** A place of the household that can go with a message. [key]: its marker on the map. */
data class PlaceToSend(val key: String, val about: String, val place: SharedPlace)

/** Waypoints, meeting points and home, those with a position. A waypoint linked to a meeting point is that meeting point. */
fun placesToSend(waypoints: List<ReadyWaypoint>, meetingPoints: List<ReadyMeetingPoint>, plan: ReadyPlanSettings): List<PlaceToSend> = buildList {
    val linked = meetingPoints.filter { it.lat != null }.mapNotNull { it.waypointId }.toSet()
    for (w in waypoints) if (w.id !in linked && w.lat != null && w.lng != null) add(PlaceToSend("wp${w.id}", "Waypoint", SharedPlace(w.lat, w.lng, w.name)))
    for (m in meetingPoints) if (m.lat != null && m.lon != null) add(PlaceToSend("mp${m.id}", "Meeting point", SharedPlace(m.lat, m.lon, m.name)))
    if (plan.homeLat != null && plan.homeLon != null) add(PlaceToSend("home", "Home", SharedPlace(plan.homeLat, plan.homeLon, "Home")))
}

/** The place that goes with the next message, and what can be done with places. */
internal class PlaceActions(val place: SharedPlace?, val set: (SharedPlace?) -> Unit, val all: List<PlaceToSend>, val chooseOnMap: () -> Unit, val save: (SharedPlace) -> Unit) {
    /** The household's own place that [p] is, if any. */
    fun known(p: SharedPlace) = all.find { abs(it.place.lat - p.lat) < 1e-4 && abs(it.place.lon - p.lon) < 1e-4 && (p.label.isEmpty() || MessageIds.personKey(it.place.label) == MessageIds.personKey(p.label)) }
}

/** Keeps the place when the screen is turned. */
internal val PlaceSaver = listSaver<SharedPlace?, Any>({ p -> if (p == null) emptyList() else listOf(p.lat, p.lon, p.label) }, { l -> if (l.isEmpty()) null else SharedPlace(l[0] as Double, l[1] as Double, l[2] as String) })

internal fun coords(p: SharedPlace) = String.format(Locale.US, "%.5f, %.5f", p.lat, p.lon)

@Composable
private fun Emoji(e: String, on: Boolean, onPick: (String) -> Unit) = Box(
    Modifier.size(44.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).clickable { onPick(e) }.testTag("emoji_$e"), contentAlignment = Alignment.Center
) { Text(e, fontSize = 24.sp) }

/** The usual reactions. [chosen]: this person's; picking it again takes it back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickEmojis(chosen: String?, onPick: (String) -> Unit) = FlowRow { (RichMessages.QUICK + listOfNotNull(chosen)).distinct().forEach { Emoji(it, it == chosen, onPick) } }

@Composable
internal fun EmojiGrid(modifier: Modifier, onPick: (String) -> Unit) {
    // Older phones do not have the newest ones.
    val groups = remember { android.graphics.Paint().let { p -> RichMessages.EMOJI_GROUPS.drop(1).map { (name, all) -> name to all.filter(p::hasGlyph) } } }
    LazyVerticalGrid(GridCells.Adaptive(44.dp), modifier.fillMaxWidth().heightIn(max = 240.dp).testTag("emoji_grid")) {
        for ((name, all) in groups) {
            item(span = { GridItemSpan(maxLineSpan) }) { Text(name, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(all) { Emoji(it, false, onPick) }
        }
    }
}

/** Text in which positions open on the map, and a few emojis alone are large. */
@Composable
internal fun RichText(text: String, onPosition: (Pair<Double, Double>) -> Unit) {
    val style = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    val parts = remember(text) { RichMessages.findPositions(text) }
    if (RichMessages.onlyEmojis(text)) Text(text, fontSize = 36.sp, lineHeight = 44.sp)
    else Text(buildAnnotatedString {
        for (p in parts) if (p.at == null) append(p.text) else withLink(LinkAnnotation.Clickable("position", style) { onPosition(p.at) }) { append(p.text) }
    })
}

/** Chooses the place that goes with the next message. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlaceSheet(me: String, places: PlaceActions, actions: MessagesActions, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var typed by rememberSaveable { mutableStateOf("") }
    var locating by remember { mutableStateOf(false) }
    fun pick(p: SharedPlace) { places.set(p); onDismiss() }
    fun here() {
        locating = true
        scope.launch {
            val fix = PhonePosition.current(context)
            locating = false
            if (fix != null) pick(SharedPlace(fix.lat, fix.lon, "$me's position")) else actions.onToast("This phone does not know where it is. Is location on?")
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got -> if (got.values.any { it }) here() else actions.onToast("Allow location for Ready to send where you are") }
    val at = ReadyCalc.parsePosition(typed)
    val found = places.all.filter { it.place.label.contains(typed.trim(), ignoreCase = true) }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("place_sheet"), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Send a place", style = MaterialTheme.typography.titleLarge) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ if (PhonePosition.allowed(context)) here() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }, enabled = !locating) { Text(if (locating) "Locating…" else "Where I am") }
                    OutlinedButton({ onDismiss(); places.chooseOnMap() }, Modifier.testTag("place_on_map")) { Text("Choose on the map") }
                }
            }
            item { OutlinedTextField(typed, { typed = it.take(100) }, Modifier.fillMaxWidth().testTag("place_search"), singleLine = true, label = { Text("Name of a place, or coordinates") }) }
            if (at != null) item { SharedPlace(at.first, at.second, "").let { p -> ListItem({ Text("This position") }, Modifier.clickable { pick(p) }.testTag("place_typed"), supportingContent = { Text(coords(p)) }) } }
            items(found, key = { it.key }) { p -> ListItem({ Text(p.place.label) }, Modifier.clickable { pick(p.place) }.testTag("place_${p.key}"), supportingContent = { Text(p.about) }) }
            if (at == null && found.isEmpty()) item {
                Column { Text(if (places.all.isEmpty()) "No places yet: type coordinates, or choose on the map." else "No place of that name.", color = muted, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}
