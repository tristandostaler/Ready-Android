package com.example.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalLibrary
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.data.local.CustomizeSettings
import com.example.ui.components.ReadyTone

/** The figures shown in the menu. */
data class ReadyMenuCounts(
    val scenarios: Int = 0,
    val members: Int = 0,
    val medications: Int = 0,
    val contacts: Int = 0,
    val radioChannels: Int = 0,
    val vehicles: Int = 0,
    val waypoints: Int = 0,
    val expiredSupplies: Int = 0,
    val documents: Int = 0,
    val cashStashes: Int = 0,
    val power: Int = 0,
    val openTasks: Int = 0,
    val overdueTasks: Int = 0,
    val skills: Int = 0,
    val history: Int = 0,
    /** Official and sensor alerts going on now. */
    val alerts: Int = 0,
    /** Messages not read yet. */
    val messages: Int = 0,
    /** 1 while a new version of the app can be installed. */
    val updates: Int = 0
)

data class ReadyMenuItem(
    val route: String,
    val label: String,
    val subtitle: String?,
    val icon: ImageVector,
    val tone: ReadyTone,
    /** Things that need attention, shown as a red badge when above zero. */
    val alerts: Int = 0
)

/**
 * The app's menu, in the Hub's order. The phone's More page and the tablet's sidebar both draw this list, so that they
 * always offer the same pages under the same names and colours. The Hub's menu (`NAV` in `client/src/App.tsx`) has the
 * same tones: change both.
 */
fun readyMenuGroups(
    customize: CustomizeSettings,
    counts: ReadyMenuCounts = ReadyMenuCounts()
): List<Pair<String, List<ReadyMenuItem>>> {
    fun shown(vararg modules: String) = modules.any { customize.isModuleVisible(it) }
    return listOf(
        "Overview" to listOf(
            ReadyMenuItem(ROUTE_DASHBOARD, "Dashboard", null, Icons.Filled.Dashboard, ReadyTone.ACCENT),
            ReadyMenuItem(ROUTE_GLOBAL_SEARCH, "Global search", "Search supplies, plans, meds, radio & guides", Icons.Filled.Search, ReadyTone.BLUE),
            ReadyMenuItem(ROUTE_ALERTS, "Alerts", "Official weather alerts & home sensors", Icons.Filled.NotificationsActive, ReadyTone.RED, counts.alerts)
        ),
        "Plan" to buildList {
            if (shown("scenarios")) add(ReadyMenuItem(ROUTE_SCENARIOS, "Scenarios", "${counts.scenarios} plans", Icons.Filled.Warning, ReadyTone.RED))
            if (shown("household")) add(ReadyMenuItem(ROUTE_HOUSEHOLD, "Household", "${counts.members} members · ${counts.medications} meds", Icons.Filled.Groups, ReadyTone.BLUE))
            if (shown("comms")) add(ReadyMenuItem(ROUTE_COMMS, "Comms & radio", "${counts.contacts} contacts · ${counts.radioChannels} channels", Icons.Filled.Radio, ReadyTone.BLUE))
            add(ReadyMenuItem(ROUTE_MESSAGES, "Messages", "Family messages by Hub or MeshCore radio", Icons.Filled.Forum, ReadyTone.BLUE, counts.messages))
            add(ReadyMenuItem(ROUTE_MAPS, "Offline maps", "Home, meeting points, waypoints & offline maps", Icons.Filled.Map, ReadyTone.GREEN))
            add(ReadyMenuItem(ROUTE_VEHICLES_ROUTES, "Vehicles & routes", "${counts.vehicles} vehicles · ${counts.waypoints} waypoints", Icons.Filled.DirectionsCar, ReadyTone.GREEN))
        },
        "Stock" to buildList {
            add(ReadyMenuItem(ROUTE_INVENTORY, "Supplies", null, Icons.Filled.Inventory2, ReadyTone.ACCENT, counts.expiredSupplies))
            add(ReadyMenuItem(ROUTE_CHECKLISTS, "Lists & kits", "Go-bags & checklists", Icons.Filled.Checklist, ReadyTone.GREEN))
            // One page holds both, so one entry.
            if (shown("documents", "cash")) {
                add(ReadyMenuItem(ROUTE_DOCS_CASH, "Documents & cash", "${counts.documents} documents · ${counts.cashStashes} cash stashes · binder PDF", Icons.Filled.Description, ReadyTone.ACCENT))
            }
            if (shown("documents")) add(ReadyMenuItem(ROUTE_VAULT, "Document vault", "Protected files from your Hub", Icons.Filled.Lock, ReadyTone.ACCENT))
            add(ReadyMenuItem(ROUTE_MANUALS, "Manuals & warranties", "Equipment manuals, receipts & warranties", Icons.Filled.MenuBook, ReadyTone.BLUE))
            add(ReadyMenuItem(ROUTE_LIBRARY, "Library", "Books, guides & offline sites", Icons.Filled.LocalLibrary, ReadyTone.GREEN))
            if (shown("power")) add(ReadyMenuItem(ROUTE_POWER, "Power & batteries", "${counts.power} tracked · generators & loads", Icons.Filled.BatteryChargingFull, ReadyTone.YELLOW))
            if (shown("shopping")) add(ReadyMenuItem(ROUTE_SHOPPING, "Shopping", "Shortfalls & restock list", Icons.Filled.ShoppingCart, ReadyTone.ACCENT))
        },
        "Maintain" to buildList {
            if (shown("tasks")) add(ReadyMenuItem(ROUTE_TASKS, "Tasks", "${counts.openTasks} open", Icons.Filled.CalendarMonth, ReadyTone.ACCENT, counts.overdueTasks))
            if (shown("skills")) add(ReadyMenuItem(ROUTE_SKILLS, "Skills", "${counts.skills} logged", Icons.Filled.School, ReadyTone.BLUE))
        },
        "Tools" to buildList {
            if (shown("tools")) add(ReadyMenuItem(ROUTE_FIELD_TOOLS, "Field tools & guides", "Offline manuals, cards & calculators", Icons.Filled.Calculate, ReadyTone.GREEN))
            add(ReadyMenuItem(ROUTE_SHARE, "Share nearby", "Give the app or its content to a phone next to you", Icons.Filled.Share, ReadyTone.GREEN))
            add(ReadyMenuItem(ROUTE_STAND_IN, "Stand-in Hub", "One phone in place of a Hub that is down", Icons.Filled.Hub, ReadyTone.GREEN))
            add(ReadyMenuItem(ROUTE_CUSTOMIZE_DATA, "Customize", "Dropdowns, defaults & templates", Icons.Filled.Tune, ReadyTone.NEUTRAL))
            add(ReadyMenuItem(ROUTE_ACTIVITY_HISTORY, "Activity & undo", "${counts.history} recent changes", Icons.Filled.History, ReadyTone.NEUTRAL))
            if (customize.showAssistant) add(ReadyMenuItem(ROUTE_ASSISTANT, "Assistant", "Hub DeepSeek or Local AI", Icons.Filled.AutoAwesome, ReadyTone.ACCENT))
            add(ReadyMenuItem(ROUTE_SERVER_SETTINGS, "Settings & AI", "Theme, modules, backup, server sync & AI", Icons.Filled.Settings, ReadyTone.NEUTRAL))
            add(ReadyMenuItem(ROUTE_APP_UPDATE, "App update", if (counts.updates > 0) "A new version is available" else "Look for a new version of Ready", Icons.Filled.SystemUpdate, ReadyTone.NEUTRAL, counts.updates))
        }
    ).filter { it.second.isNotEmpty() }
}
