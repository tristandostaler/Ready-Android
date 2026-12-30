package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.ReminderSettings
import com.example.data.local.ThemePreferences
import com.example.data.model.HubAlerts
import com.example.data.model.ReadyAlertItem
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ReadyReadinessCalculator
import com.example.ui.ROUTE_RECOVERY
import com.example.ui.ROUTE_ALERTS
import com.example.ui.ROUTE_CHECKLISTS
import com.example.ui.ROUTE_DASHBOARD
import com.example.ui.ROUTE_HOUSEHOLD
import com.example.ui.ROUTE_INVENTORY
import com.example.ui.ROUTE_MANUALS
import com.example.ui.ROUTE_POWER
import com.example.ui.ROUTE_TASKS
import com.example.ui.ROUTE_VEHICLES_ROUTES
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

object ReadyReminderScheduler {
    const val WORK_NAME = "ready_preparedness_reminders"
    const val CHANNEL_ID = "ready_preparedness_alerts"
    const val NOTIFICATION_ID = 4102
    const val EXTRA_START_ROUTE = "ready_start_route"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Preparedness Reminders",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "What needs attention in your plan: supplies, medications, tasks, power, kits and more."
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private const val HUB_WORK_NAME = "ready_hub_alerts"
    private const val HUB_CHANNEL_ID = "ready_hub_alerts"
    private const val NOTE_CHANNEL_ID = "ready_weather_statements"
    private const val HUB_NOTIFICATION_ID = 4103
    private const val TEST_ALERT_ID = 4110

    /** Made when the app opens, so that Android's settings list them before the first alert. */
    fun ensureAlertChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.createNotificationChannel(
            NotificationChannel(HUB_CHANNEL_ID, "Weather and home sensor alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Official weather and emergency alerts for home and where you are, and Home Assistant sensors from your Ready Hub."
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(NOTE_CHANNEL_ID, "Weather statements", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Special weather statements: what may be coming, before there is a watch or a warning."
            }
        )
    }

    /** Asks the Hub and the weather services, as the settings say. Null when nobody answered. */
    suspend fun askForAlerts(repository: FieldsteadRepository, settings: ReminderSettings): HubAlerts? {
        val hub = repository.refreshHubAlerts().isSuccess
        // After the Hub, because the phone asks about home itself only when the Hub has not told lately.
        val places = settings.notifyHubAlerts && repository.refreshPlaceAlerts()
        return if (hub || places) repository.hubAlerts.first() else null
    }

    /**
     * The test button's look at the alerts: notifies of all that is going on, also when it was told before, and else shows
     * a made-up one. Returns what to tell the user, above all why there is no real alert.
     */
    suspend fun checkAlertsNow(context: Context, settings: ReminderSettings, repository: FieldsteadRepository = FieldsteadRepository.get(context.applicationContext)): String {
        if (!settings.notifyHubAlerts && !settings.notifySensorAlerts) return "Alerts: turned off above."
        ensureAlertChannels(context)
        val nm = NotificationManagerCompat.from(context)
        if (!hasNotificationPermission(context) || !nm.areNotificationsEnabled()) return "Alerts: Android blocks Ready's notifications. Allow them in Android's settings."
        val asked = askForAlerts(repository, settings)
        val alerts = asked ?: repository.hubAlerts.first()
        val current = alerts.notifiable(weather = settings.notifyHubAlerts, sensors = settings.notifySensorAlerts)
        val quiet = current.isNotEmpty() && current.keys.all { HubAlerts.isNote(it) }
        if (nm.getNotificationChannelCompat(if (quiet) NOTE_CHANNEL_ID else HUB_CHANNEL_ID)?.importance == NotificationManagerCompat.IMPORTANCE_NONE) {
            return "Alerts: \"${if (quiet) "Weather statements" else "Weather and home sensor alerts"}\" is off in Android's notification settings for Ready."
        }
        if (current.isNotEmpty()) {
            notifyHubAlerts(context, current, again = true)
            return "Alerts: ${current.size} sent" + if (asked == null) ", from the last check: nobody answered now." else "."
        }
        runCatching {
            nm.notify(TEST_ALERT_ID, alertNotification(context, HUB_CHANNEL_ID, "Ready test alert", "This is only a test.", "This is only a test. Real alerts look like this."))
        }
        val plan = com.example.data.model.ReadyPlanSettings.fromJson(repository.observePlanSettings().first())
        val home = plan.officialAlerts != "off"
        val why = when {
            !settings.notifyHubAlerts -> "No home sensor alerts."
            home && (plan.homeLat == null || plan.homeLon == null) && alerts.here == null -> "Your home is not set on the map, so there is no place to check."
            else -> alerts.quietText(home)
        }
        return "Alerts: sent a made-up one. $why"
    }

    private fun alertNotification(context: Context, channel: String, title: String, line: String, text: String): android.app.Notification {
        val note = channel == NOTE_CHANNEL_ID
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_START_ROUTE, ROUTE_ALERTS)
        }
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(line)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (note) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (note) NotificationCompat.CATEGORY_STATUS else NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(
                PendingIntent.getActivity(context, HUB_NOTIFICATION_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            .setAutoCancel(true)
            .build()
    }

    /**
     * Looks for new messages on the Hub, official alerts and those of the Hub's sensors every 15 minutes, the shortest Android allows.
     * Messages need no reminders turned on. Called whenever one of the settings it depends on changes.
     */
    suspend fun scheduleHubAlerts(context: Context) {
        val prefs = ThemePreferences(context.applicationContext)
        val settings = prefs.getReminderSettingsSnapshot()
        val messages = prefs.getMessaging().ready && prefs.getServerConfigSnapshot().isConfigured
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!messages && (!settings.enabled || !(settings.notifyHubAlerts || settings.notifySensorAlerts))) {
            wm.cancelUniqueWork(HUB_WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<HubAlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(HUB_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * Notifies about the alerts in [current] (key to text) that were not there last time. Returns how many were
     * told. [again]: also those told before. [read]: those the user marked as read, never told.
     */
    @Synchronized
    fun notifyHubAlerts(context: Context, current: Map<String, String>, again: Boolean = false, read: Set<String> = emptySet()): Int {
        // Not marked as seen until it can be shown.
        if (!hasNotificationPermission(context)) return 0
        val seen = context.getSharedPreferences("ready_hub_alerts_seen", Context.MODE_PRIVATE)
        val unread = current - read
        val fresh = if (again) unread else unread - seen.getStringSet("keys", emptySet()).orEmpty()
        // Only what is still going on is remembered, so the same trouble next week is news again.
        seen.edit().putStringSet("keys", current.keys.toSet()).apply()
        if (unread.isEmpty()) clearHubAlerts(context)
        if (fresh.isEmpty()) return 0
        ensureAlertChannels(context)
        // One notification for all: what is new first (the serious ones before statements), then what is still going on.
        val lines = fresh.entries.sortedBy { HubAlerts.isNote(it.key) }.map { it.value }
        val text = lines + (unread - fresh.keys).values.map { "Still: $it" }
        val quiet = fresh.keys.all { HubAlerts.isNote(it) }
        val title = when {
            lines.size > 1 -> "Ready: ${lines.size} ${if (again) "" else "new "}alerts"
            quiet -> "Weather statement"
            else -> "Ready alert"
        }
        val notification = alertNotification(context, if (quiet) NOTE_CHANNEL_ID else HUB_CHANNEL_ID, title, lines.first(), text.joinToString("\n"))
        runCatching { NotificationManagerCompat.from(context).notify(HUB_NOTIFICATION_ID, notification) }
        return fresh.size
    }

    fun clearHubAlerts(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(HUB_NOTIFICATION_ID) }
    }

    /** The reminders of the plan. [scheduleHubAlerts] follows the settings by itself, from MainActivity. */
    fun syncSchedule(context: Context, settings: ReminderSettings) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!settings.enabled) {
            wm.cancelUniqueWork(WORK_NAME)
            return
        }
        val hours = settings.intervalHours.coerceIn(6, 168).toLong()
        val request = PeriodicWorkRequestBuilder<ReadyReminderWorker>(hours, TimeUnit.HOURS)
            .setInitialDelay(1, TimeUnit.HOURS)
            .build()
        wm.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /** Whether the switch that covers an alert of the dashboard's list is on. */
    private fun wanted(a: ReadyAlertItem, s: ReminderSettings): Boolean = when (a.type) {
        "expired", "expiring" -> if (a.route == "household") s.notifyMedications else s.notifyExpiringSupplies
        "med" -> s.notifyMedications
        "overdue", "due", "claim" -> s.notifyOverdueTasks
        "generator" -> s.notifyGeneratorExercise
        "station_low", "station_charge" -> s.notifyPowerStations
        "kit_check" -> s.notifyKits
        "warranty" -> s.notifyWarranties
        "vehicle_fuel" -> s.notifyVehicles
        "low" -> s.notifyLowStock
        else -> false
    }

    /** One line per kind: its first alert, and how many more there are. */
    fun reminderLines(alerts: List<ReadyAlertItem>, settings: ReminderSettings): List<String> =
        alerts.filter { wanted(it, settings) }.groupBy { it.type to it.route }.values.map { same ->
            val a = same.first()
            val text = when (a.type) {
                "overdue" -> "Overdue: ${a.title}"
                "due" -> "Due soon: ${a.title}"
                "warranty", "claim" -> "${a.title}: ${a.subtitle}"
                else -> a.title
            }
            text + if (same.size > 1) " (+${same.size - 1} more)" else ""
        }

    /** What the reminders say now, from the phone's own copy of the plan, and the page to open. Works offline. */
    suspend fun evaluateAlerts(context: Context, settings: ReminderSettings): Pair<List<String>, String> {
        val r = FieldsteadRepository.get(context.applicationContext)
        val alerts = ReadyReadinessCalculator.planAlerts(
            r.householdSettings.first(), r.customizeSettings.first(), r.inventoryItems.first(), r.listsWithItems.first(), r.tasks.first(),
            r.medications.first(), r.powerStations.first(), r.generators.first(), r.vehicles.first(), r.equipmentDocs.first(), tasksDueWithin = 3L, crisisLog = r.crisisLog.first()
        )
        val active = r.scenariosWithSteps.first().map { it.scenario }.filter { it.active }
        val lines = listOfNotNull(active.takeIf { it.isNotEmpty() }?.let { on -> "Active crisis: ${on.joinToString { it.name }}" }) + reminderLines(alerts, settings)
        val route = when (val page = alerts.firstOrNull { wanted(it, settings) }?.route) {
            null -> ROUTE_DASHBOARD
            "supplies_expiring", "supplies_low" -> ROUTE_INVENTORY
            "vehicles" -> ROUTE_VEHICLES_ROUTES
            "household" -> ROUTE_HOUSEHOLD
            "checklists" -> ROUTE_CHECKLISTS
            "manuals" -> ROUTE_MANUALS
            "power" -> ROUTE_POWER
            "tasks" -> ROUTE_TASKS
            "recovery" -> ROUTE_RECOVERY
            else -> ROUTE_DASHBOARD
        }
        return lines to route
    }

    suspend fun runCheckAndNotifyNow(context: Context, forceSummaryWhenClear: Boolean = false): String {
        val prefs = ThemePreferences(context.applicationContext)
        val settings = prefs.getReminderSettingsSnapshot()
        ensureChannel(context)
        val (lines, targetRoute) = evaluateAlerts(context, settings)

        if (!hasNotificationPermission(context)) {
            return if (lines.isEmpty()) {
                "All clear offline — grant notification permission to receive reminders."
            } else {
                "${lines.size} alert(s) found — grant notification permission to post alerts."
            }
        }

        if (lines.isEmpty() && !forceSummaryWhenClear) {
            return "All clear: nothing to remind you of."
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_START_ROUTE, targetRoute)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = if (lines.isEmpty()) {
            "Ready — All Preparedness Checks Clear"
        } else {
            "Ready — ${lines.size} Preparedness Reminder${if (lines.size == 1) "" else "s"}"
        }
        val body = if (lines.isEmpty()) {
            "Nothing in your plan needs attention today."
        } else {
            lines.joinToString("\n")
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(lines.firstOrNull() ?: body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
        return if (lines.isEmpty()) "Sent all-clear test notification" else "Sent notification with ${lines.size} reminder(s)"
    }
}

class ReadyReminderWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val prefs = ThemePreferences(applicationContext)
        val settings = prefs.getReminderSettingsSnapshot()
        if (!settings.enabled) return Result.success()
        ReadyReminderScheduler.runCheckAndNotifyNow(applicationContext, forceSummaryWhenClear = false)
        return Result.success()
    }
}

class HubAlertWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        // Messages too, whatever the reminders are set to.
        FieldsteadRepository.get(applicationContext).messenger.refresh()
        val settings = ThemePreferences(applicationContext).getReminderSettingsSnapshot()
        if (!settings.enabled || !(settings.notifyHubAlerts || settings.notifySensorAlerts)) return Result.success()
        // Android may have ended it, and may not allow a start from here.
        HubAlertService.sync(applicationContext, settings)
        // Nobody within reach: nothing new to tell, and the next run asks again.
        ReadyReminderScheduler.askForAlerts(FieldsteadRepository.get(applicationContext), settings)?.let {
            ReadyReminderScheduler.notifyHubAlerts(applicationContext, it.notifiable(weather = settings.notifyHubAlerts, sensors = settings.notifySensorAlerts), read = it.readNotices)
        }
        return Result.success()
    }
}
