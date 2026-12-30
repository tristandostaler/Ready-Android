package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyDocument
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyRadioChannel
import com.example.data.model.ReadyReferenceCard
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.model.ReadySkill
import com.example.data.model.ReadyTask
import com.example.data.model.ReadyVehicle
import com.example.data.model.ReadyWaypoint
import com.example.data.model.SurvivalGuideEntity
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import java.util.Locale

data class SearchHit(
    val key: String,
    val category: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val tone: ReadyTone,
    val onOpen: () -> Unit
)

@Composable
fun GlobalSearchScreen(
    inventory: List<ReadyInventoryItem>,
    lists: List<ReadyListWithItems>,
    scenarios: List<ReadyScenarioWithSteps>,
    tasks: List<ReadyTask>,
    contacts: List<ReadyContact>,
    meetingPoints: List<ReadyMeetingPoint>,
    radioChannels: List<ReadyRadioChannel>,
    members: List<ReadyMember>,
    medications: List<ReadyMedication>,
    documents: List<ReadyDocument>,
    cashStashes: List<ReadyCashStash>,
    powerStations: List<ReadyPowerStation>,
    generators: List<ReadyGenerator>,
    powerLoads: List<ReadyPowerLoad>,
    powerDevices: List<ReadyPowerDevice>,
    vehicles: List<ReadyVehicle>,
    waypoints: List<ReadyWaypoint>,
    skills: List<ReadySkill>,
    referenceCards: List<ReadyReferenceCard>,
    guides: List<SurvivalGuideEntity>,
    onBack: () -> Unit,
    library: List<com.example.data.model.LibraryItem> = emptyList(),
    onOpenLibrary: (String) -> Unit = {},
    /** The vault lock is on and closed: people, medications, documents and cash are left out. */
    vaultClosed: Boolean = false,
    onOpenSupplies: () -> Unit,
    onOpenList: (Long) -> Unit,
    onOpenScenario: (Long) -> Unit,
    onOpenTasks: () -> Unit,
    onOpenComms: () -> Unit,
    onOpenHousehold: () -> Unit,
    onOpenDocsCash: () -> Unit,
    onOpenPower: () -> Unit,
    onOpenVehicles: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenGuide: (String) -> Unit,
    onOpenGuidesTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    var query by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("All") }

    val allHits = remember(
        query, inventory, lists, scenarios, tasks, contacts, meetingPoints, radioChannels,
        members, medications, documents, cashStashes, powerStations, generators, powerLoads,
        powerDevices, vehicles, waypoints, skills, referenceCards, guides, library
    ) {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) return@remember emptyList<SearchHit>()
        fun matches(vararg parts: String?): Boolean =
            parts.any { !it.isNullOrBlank() && it.lowercase(Locale.US).contains(q) }

        buildList {
            inventory.filter { matches(it.name, it.category, it.location, it.notes) }.forEach { item ->
                add(
                    SearchHit(
                        key = "inv_${item.id}",
                        category = "Supplies",
                        title = item.name,
                        subtitle = "${item.qty.toInt()} ${item.unit} · ${item.category}" +
                            if (item.location.isNotBlank()) " · ${item.location}" else "",
                        icon = Icons.Filled.Inventory2,
                        tone = ReadyTone.YELLOW,
                        onOpen = onOpenSupplies
                    )
                )
            }
            lists.forEach { l ->
                val matchingItems = l.items.filter { matches(it.name, it.category, it.notes) }
                if (matches(l.list.name, l.list.description, l.list.kind) || matchingItems.isNotEmpty()) {
                    add(
                        SearchHit(
                            key = "list_${l.list.id}",
                            category = "Kits & Lists",
                            title = l.list.name,
                            subtitle = if (matchingItems.isNotEmpty()) {
                                "Matches: ${matchingItems.take(2).joinToString { it.name }}"
                            } else {
                                "${l.checkedCount}/${l.totalCount} packed"
                            },
                            icon = Icons.Filled.Checklist,
                            tone = ReadyTone.GREEN,
                            onOpen = { onOpenList(l.list.id) }
                        )
                    )
                }
            }
            scenarios.forEach { sc ->
                val stepHits = sc.steps.filter { matches(it.text, it.phase, it.assignee) }
                if (matches(sc.scenario.name, sc.scenario.description, sc.scenario.category, sc.scenario.notes) || stepHits.isNotEmpty()) {
                    add(
                        SearchHit(
                            key = "sc_${sc.scenario.id}",
                            category = "Plans",
                            title = sc.scenario.name,
                            subtitle = stepHits.firstOrNull()?.text ?: sc.scenario.description.ifBlank { "${sc.steps.size} steps" },
                            icon = Icons.Filled.Shield,
                            tone = ReadyTone.RED,
                            onOpen = { onOpenScenario(sc.scenario.id) }
                        )
                    )
                }
            }
            tasks.filter { matches(it.title, it.notes, it.category) }.forEach { t ->
                add(
                    SearchHit(
                        key = "task_${t.id}",
                        category = "Tasks",
                        title = t.title,
                        subtitle = t.dueDate?.let { "Due $it" } ?: t.category.ifBlank { "Maintenance task" },
                        icon = Icons.Filled.TaskAlt,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenTasks
                    )
                )
            }
            contacts.filter { matches(it.name, it.phone, it.role, it.relation, it.radio, it.notes) }.forEach { c ->
                add(
                    SearchHit(
                        key = "contact_${c.id}",
                        category = "Comms",
                        title = c.name,
                        subtitle = listOfNotNull(c.role.takeIf { it.isNotBlank() }, c.phone.takeIf { it.isNotBlank() }, c.radio.takeIf { it.isNotBlank() }).joinToString(" · "),
                        icon = Icons.Filled.Radio,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenComms
                    )
                )
            }
            meetingPoints.filter { matches(it.name, it.address, it.route, it.kind, it.notes) }.forEach { mp ->
                add(
                    SearchHit(
                        key = "mp_${mp.id}",
                        category = "Comms",
                        title = mp.name,
                        subtitle = "Rally (${mp.kind}) · ${mp.address.ifBlank { mp.route }}",
                        icon = Icons.Filled.Radio,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenComms
                    )
                )
            }
            radioChannels.filter { matches(it.name, it.service, it.purpose, it.notes, it.mhz.toString()) }.forEach { ch ->
                add(
                    SearchHit(
                        key = "radio_${ch.id}",
                        category = "Comms",
                        title = "${ch.name} (${String.format(Locale.US, "%.4f", ch.mhz)} MHz)",
                        subtitle = "${ch.service} · ${ch.purpose.ifBlank { ch.mode }}",
                        icon = Icons.Filled.Radio,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenComms
                    )
                )
            }
            members.filter { matches(it.name, it.bloodType, it.allergies, it.medical, it.notes) }.forEach { m ->
                add(
                    SearchHit(
                        key = "member_${m.id}",
                        category = "People & Meds",
                        title = m.name,
                        subtitle = listOfNotNull(m.kind, m.bloodType.takeIf { it.isNotBlank() }?.let { "Blood $it" }, m.allergies.takeIf { it.isNotBlank() }).joinToString(" · "),
                        icon = Icons.Filled.Groups,
                        tone = ReadyTone.GREEN,
                        onOpen = onOpenHousehold
                    )
                )
            }
            medications.filter { matches(it.name, it.dose, it.notes) }.forEach { med ->
                add(
                    SearchHit(
                        key = "med_${med.id}",
                        category = "People & Meds",
                        title = med.name,
                        subtitle = "${med.dose} · ${com.example.ui.components.numberText(med.estimatedLeftToday())} ${med.unit}",
                        icon = Icons.Filled.Groups,
                        tone = ReadyTone.RED,
                        onOpen = onOpenHousehold
                    )
                )
            }
            documents.filter { matches(it.name, it.category, it.location, it.notes) }.forEach { d ->
                add(
                    SearchHit(
                        key = "doc_${d.id}",
                        category = "Docs & Cash",
                        title = d.name,
                        subtitle = "${d.category} · ${d.location.ifBlank { "Document" }}",
                        icon = Icons.Filled.Description,
                        tone = ReadyTone.YELLOW,
                        onOpen = onOpenDocsCash
                    )
                )
            }
            cashStashes.filter { matches(it.location, it.currency, it.denominations, it.notes) }.forEach { c ->
                add(
                    SearchHit(
                        key = "cash_${c.id}",
                        category = "Docs & Cash",
                        title = "${c.location} (${c.amount.toInt()} ${c.currency})",
                        subtitle = c.denominations.ifBlank { "Emergency cash reserve" },
                        icon = Icons.Filled.Description,
                        tone = ReadyTone.GREEN,
                        onOpen = onOpenDocsCash
                    )
                )
            }
            powerStations.filter { matches(it.name, it.location) }.forEach { ps ->
                add(
                    SearchHit(
                        key = "ps_${ps.id}",
                        category = "Power",
                        title = ps.name,
                        subtitle = "${ps.capacityWh.toInt()} Wh · ${ps.chargePct}% charged",
                        icon = Icons.Filled.BatteryChargingFull,
                        tone = ReadyTone.YELLOW,
                        onOpen = onOpenPower
                    )
                )
            }
            generators.filter { matches(it.name, it.fuelType, it.location, it.notes) }.forEach { g ->
                add(
                    SearchHit(
                        key = "gen_${g.id}",
                        category = "Power",
                        title = g.name,
                        subtitle = "Generator · ${g.runningWatts.toInt()} W · ${g.fuelType}",
                        icon = Icons.Filled.BatteryChargingFull,
                        tone = ReadyTone.YELLOW,
                        onOpen = onOpenPower
                    )
                )
            }
            powerLoads.filter { matches(it.name, it.priority, it.notes) }.forEach { l ->
                add(
                    SearchHit(
                        key = "load_${l.id}",
                        category = "Power",
                        title = l.name,
                        subtitle = "Load · ${l.watts.toInt()} W × ${l.hoursPerDay} h = ${l.whPerDay.toInt()} Wh/day",
                        icon = Icons.Filled.BatteryChargingFull,
                        tone = ReadyTone.YELLOW,
                        onOpen = onOpenPower
                    )
                )
            }
            powerDevices.filter { matches(it.name, it.batteryType, it.notes) }.forEach { d ->
                add(
                    SearchHit(
                        key = "pdev_${d.id}",
                        category = "Power",
                        title = d.name,
                        subtitle = "${d.totalCellsNeeded}× ${d.batteryType}",
                        icon = Icons.Filled.BatteryChargingFull,
                        tone = ReadyTone.YELLOW,
                        onOpen = onOpenPower
                    )
                )
            }
            vehicles.filter { matches(it.name, it.makeModel, it.fuelType, it.notes) }.forEach { v ->
                add(
                    SearchHit(
                        key = "veh_${v.id}",
                        category = "Vehicles",
                        title = v.name,
                        subtitle = "${v.makeModel.ifBlank { v.fuelType }} · ${v.fuelPct}% fuel${v.estimatedRangeKm?.let { " (~${it.toInt()} km)" } ?: ""}",
                        icon = Icons.Filled.DirectionsCar,
                        tone = ReadyTone.GREEN,
                        onOpen = onOpenVehicles
                    )
                )
            }
            waypoints.filter { matches(it.name, it.kind, it.address, it.route, it.notes) }.forEach { wp ->
                add(
                    SearchHit(
                        key = "wp_${wp.id}",
                        category = "Vehicles",
                        title = wp.name,
                        subtitle = "Waypoint (${wp.kind}) · ${wp.address.ifBlank { wp.route }}",
                        icon = Icons.Filled.DirectionsCar,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenVehicles
                    )
                )
            }
            skills.filter { matches(it.name, it.category, it.level, it.notes) }.forEach { sk ->
                add(
                    SearchHit(
                        key = "sk_${sk.id}",
                        category = "Skills",
                        title = sk.name,
                        subtitle = "${sk.category} · ${sk.level}",
                        icon = Icons.Filled.School,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenSkills
                    )
                )
            }
            referenceCards.filter { matches(it.title, it.body) }.forEach { rc ->
                add(
                    SearchHit(
                        key = "ref_${rc.id}",
                        category = "Guides",
                        title = rc.title,
                        subtitle = rc.body.lineSequence().firstOrNull()?.take(90) ?: "Reference Card",
                        icon = Icons.Filled.Book,
                        tone = ReadyTone.BLUE,
                        onOpen = onOpenGuidesTab
                    )
                )
            }
            library.filter { matches(it.title, it.description, it.author, it.category) }.forEach { l ->
                add(
                    SearchHit(
                        key = "lib_${l.key}",
                        category = "Library",
                        title = l.title,
                        subtitle = listOf(l.category, if (l.onHub) "On the Hub" else "On this phone").filter { it.isNotBlank() }.joinToString(" · "),
                        icon = Icons.Filled.Book,
                        tone = ReadyTone.GREEN,
                        onOpen = { onOpenLibrary(l.key) }
                    )
                )
            }
            guides.filter { matches(it.title, it.subtitle, it.keyRulesEncoded, it.stepsEncoded, it.category) }.forEach { g ->
                add(
                    SearchHit(
                        key = "guide_${g.id}",
                        category = "Guides",
                        title = g.title,
                        subtitle = "Offline Guide · ${g.guideCategory().label}",
                        icon = Icons.Filled.Book,
                        tone = ReadyTone.GREEN,
                        onOpen = { onOpenGuide(g.id) }
                    )
                )
            }
        }
    }

    val categories = remember(allHits) {
        listOf("All") + allHits.map { it.category }.distinct()
    }
    val visibleHits = remember(allHits, selectedCategory) {
        if (selectedCategory == "All" || selectedCategory !in categories) allHits
        else allHits.filter { it.category == selectedCategory }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("global_search_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search supplies, plans, comms, meds, guides…") },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                            .testTag("global_search_input")
                    )
                }
            }
        }
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
            ) {
                if (categories.size > 1) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(categories) { cat ->
                            val count = if (cat == "All") allHits.size else allHits.count { it.category == cat }
                            FilterChip(
                                selected = selectedCategory == cat,
                                onClick = { selectedCategory = cat },
                                label = { Text("$cat ($count)") }
                            )
                        }
                    }
                }

                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (query.isBlank()) {
                        item {
                            FieldEmptyState(
                                icon = Icons.Filled.Search,
                                title = "Search everything offline",
                                subtitle = "Instantly find supplies, checklists, scenarios, medications, radio frequencies, vehicles, waypoints, documents, and survival guides."
                            )
                        }
                    } else if (visibleHits.isEmpty()) {
                        item {
                            FieldEmptyState(
                                icon = Icons.Filled.Search,
                                title = "No matches for \"$query\"",
                                subtitle = if (vaultClosed) "People, medications, documents and cash are locked: open their page to unlock them." else "Try a shorter keyword, category name, or frequency."
                            )
                        }
                    } else {
                        items(visibleHits, key = { it.key }) { hit ->
                            ReadyCard(
                                onClick = hit.onOpen,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("search_hit_${hit.key}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ReadyIconTile(hit.icon, hit.tone)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = hit.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            ReadyBadge(hit.category, hit.tone)
                                        }
                                        if (hit.subtitle.isNotBlank()) {
                                            Text(
                                                text = hit.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
