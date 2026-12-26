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
    private const val HUB_NOTIFICATION_ID = 4103

    /** Looks for new official alerts and those of the Hub's sensors every 15 minutes, the shortest Android allows. */
    fun scheduleHubAlerts(context: Context, settings: ReminderSettings) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!settings.enabled || !(settings.notifyHubAlerts || settings.notifySensorAlerts)) {
            wm.cancelUniqueWork(HUB_WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<HubAlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(HUB_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Notifies about the alerts in [current] (key to text) that were not there last time. Returns how many were new. */
    @Synchronized
    fun notifyHubAlerts(context: Context, current: Map<String, String>): Int {
        // Not marked as seen until it can be shown.
        if (!hasNotificationPermission(context)) return 0
        val seen = context.getSharedPreferences("ready_hub_alerts_seen", Context.MODE_PRIVATE)
        val fresh = current - seen.getStringSet("keys", emptySet()).orEmpty()
        // Only what is still going on is remembered, so the same trouble next week is news again.
        seen.edit().putStringSet("keys", current.keys.toSet()).apply()
        if (current.isEmpty()) runCatching { NotificationManagerCompat.from(context).cancel(HUB_NOTIFICATION_ID) }
        if (fresh.isEmpty()) return 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.createNotificationChannel(
                NotificationChannel(HUB_CHANNEL_ID, "Weather and home sensor alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Official weather and emergency alerts for home and where you are, and Home Assistant sensors from your Ready Hub."
                }
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_START_ROUTE, ROUTE_ALERTS)
        }
        // One notification for all: what is new first, then what is still going on.
        val lines = fresh.values.toList()
        val text = lines + (current - fresh.keys).values.map { "Still: $it" }
        val notification = NotificationCompat.Builder(context, HUB_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (lines.size == 1) "Ready alert" else "Ready: ${lines.size} new alerts")
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.joinToString("\n")))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(
                PendingIntent.getActivity(context, HUB_NOTIFICATION_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(HUB_NOTIFICATION_ID, notification) }
        return fresh.size
    }

    fun syncSchedule(context: Context, settings: ReminderSettings) {
        scheduleHubAlerts(context, settings)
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
        val settings = ThemePreferences(applicationContext).getReminderSettingsSnapshot()
        if (!settings.enabled || !(settings.notifyHubAlerts || settings.notifySensorAlerts)) return Result.success()
        // Android may have ended it, and may not allow a start from here.
        HubAlertService.sync(applicationContext, settings)
        val repository = FieldsteadRepository.get(applicationContext)
        val hub = repository.refreshHubAlerts().isSuccess
        // After the Hub, because the phone asks about home itself only when the Hub has not told lately.
        val places = settings.notifyHubAlerts && repository.refreshPlaceAlerts()
        // Nobody within reach: nothing new to tell, and the next run asks again.
        if (hub || places) {
            ReadyReminderScheduler.notifyHubAlerts(applicationContext, repository.hubAlerts.first().notifiable(weather = settings.notifyHubAlerts, sensors = settings.notifySensorAlerts))
        }
        return Result.success()
    }
}
