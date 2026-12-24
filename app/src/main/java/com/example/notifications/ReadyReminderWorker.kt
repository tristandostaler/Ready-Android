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
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ReminderSettings
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyScenario
import com.example.data.model.ReadyTask
import com.example.data.repository.FieldsteadRepository
import com.example.ui.ROUTE_ALERTS
import com.example.ui.ROUTE_DASHBOARD
import com.example.ui.ROUTE_INVENTORY
import com.example.ui.ROUTE_TASKS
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
                    description = "Offline alerts for expiring supplies, overdue maintenance tasks, and generator test runs."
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

    /** Looks for new official and sensor alerts on the Hub every 15 minutes, the shortest Android allows. */
    fun scheduleHubAlerts(context: Context, settings: ReminderSettings) {
        val wm = WorkManager.getInstance(context.applicationContext)
        if (!settings.enabled || !settings.notifyHubAlerts) {
            wm.cancelUniqueWork(HUB_WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<HubAlertWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(HUB_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Notifies about the alerts in [current] (key to text) that were not there last time. Returns how many were new. */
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
                    description = "Official weather alerts and Home Assistant sensors, from your Ready Hub."
                }
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_START_ROUTE, ROUTE_ALERTS)
        }
        val lines = fresh.values.toList()
        val notification = NotificationCompat.Builder(context, HUB_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (lines.size == 1) "Ready alert" else "Ready: ${lines.size} new alerts")
            .setContentText(lines.first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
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

    /**
     * Evaluates local Room database completely offline and returns a list of actionable alert lines.
     */
    suspend fun evaluateAlerts(
        context: Context,
        settings: ReminderSettings
    ): Pair<List<String>, String> {
        val db = FieldsteadDatabase.getInstance(context.applicationContext)
        val recordDao = db.readyRecordDao()
        val household = ThemePreferences(context.applicationContext).getHouseholdSettingsSnapshot()
        val warnDays = household.expiryWarnDays.toLong()
        val lines = mutableListOf<String>()
        var targetRoute = ROUTE_DASHBOARD

        val activeScenarios = recordDao.getAllForCollection(ReadyCollections.SCENARIOS)
            .filter { !it.isDeleted }
            .map(ReadyScenario::fromRecord)
            .filter { it.active }
        if (activeScenarios.isNotEmpty()) {
            lines.add("Active crisis: ${activeScenarios.joinToString { it.name }}")
        }

        if (settings.notifyExpiringSupplies) {
            val supplies = recordDao.getAllForCollection(ReadyCollections.INVENTORY)
                .filter { !it.isDeleted }
                .map(ReadyInventoryItem::fromRecord)
            val expired = supplies.filter { (it.daysUntilExpiration() ?: Long.MAX_VALUE) < 0L }
            val expiring = supplies.filter {
                val d = it.daysUntilExpiration()
                d != null && d in 0L..warnDays
            }
            if (expired.isNotEmpty()) {
                lines.add("${expired.size} expired supply item${if (expired.size == 1) "" else "s"} (${expired.first().name})")
                targetRoute = ROUTE_INVENTORY
            }
            if (expiring.isNotEmpty()) {
                lines.add("${expiring.size} supply item${if (expiring.size == 1) "" else "s"} expiring within ${warnDays}d (${expiring.first().name})")
                if (targetRoute == ROUTE_DASHBOARD) targetRoute = ROUTE_INVENTORY
            }
        }

        if (settings.notifyOverdueTasks) {
            val tasks = recordDao.getAllForCollection(ReadyCollections.TASKS)
                .filter { !it.isDeleted }
                .map(ReadyTask::fromRecord)
            val overdue = tasks.filter { !it.done && (ReadyDateUtil.daysUntilIsoDate(it.dueDate) ?: 1L) < 0L }
            val dueSoon = tasks.filter {
                val d = ReadyDateUtil.daysUntilIsoDate(it.dueDate)
                !it.done && d != null && d in 0L..3L
            }
            if (overdue.isNotEmpty()) {
                lines.add("${overdue.size} overdue task${if (overdue.size == 1) "" else "s"} (${overdue.first().title})")
                if (targetRoute == ROUTE_DASHBOARD) targetRoute = ROUTE_TASKS
            } else if (dueSoon.isNotEmpty()) {
                lines.add("${dueSoon.size} task${if (dueSoon.size == 1) "" else "s"} due soon (${dueSoon.first().title})")
            }
        }

        if (settings.notifyGeneratorExercise) {
            val gens = recordDao.getAllForCollection(ReadyCollections.GENERATORS)
                .filter { !it.isDeleted }
                .map(ReadyGenerator::fromRecord)
            val dueGens = gens.filter { g ->
                val last = g.lastRun
                if (last.isNullOrBlank()) true else ReadyDateUtil.daysSinceIsoDate(last) >= 30L
            }
            if (dueGens.isNotEmpty()) {
                lines.add("${dueGens.size} generator${if (dueGens.size == 1) "" else "s"} due for monthly test run (${dueGens.first().name})")
            }
        }

        return lines to targetRoute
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
            return "All clear — no overdue tasks or expiring supplies."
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
            "No expired supplies, overdue tasks, or generator test runs needed today."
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
        if (!settings.enabled || !settings.notifyHubAlerts) return Result.success()
        val repository = FieldsteadRepository.get(applicationContext)
        // No Hub, or out of reach: nothing new to tell, and the next run asks again.
        if (repository.refreshHubAlerts().isSuccess) {
            ReadyReminderScheduler.notifyHubAlerts(applicationContext, repository.hubAlerts.first().notifiable())
        }
        return Result.success()
    }
}
