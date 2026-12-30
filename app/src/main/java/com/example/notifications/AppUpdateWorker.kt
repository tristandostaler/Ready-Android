package com.example.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.example.data.local.ThemePreferences
import com.example.data.repository.AppUpdater
import com.example.data.repository.FieldsteadRepository
import com.example.ui.ROUTE_APP_UPDATE
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Looks once a day for a new version of the app, and notifies of it once. Nothing is downloaded before the user says so. */
class AppUpdateWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (!ThemePreferences(applicationContext).updateChecks.first()) return Result.success()
        val updater = FieldsteadRepository.get(applicationContext).appUpdater
        // The page may have looked a moment ago: what it found is told too.
        if (updater.isDue() && !updater.check()) return if (runAttemptCount < 3) Result.retry() else Result.success()
        tell(applicationContext, updater)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "ready_app_update"
        const val CHANNEL_ID = "ready_app_updates"
        const val NOTIFICATION_ID = 4110

        fun schedule(context: Context, on: Boolean) {
            val wm = WorkManager.getInstance(context.applicationContext)
            if (!on) { wm.cancelUniqueWork(WORK_NAME); return }
            // More often than a look is due, so that one put off by a phone without internet does not wait another day.
            val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(8, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "A new version of Ready can be installed." }
            )
        }

        /** Notifies of a new version, unless that was done. False when there was nothing to tell, or Android does not allow it. */
        fun tell(context: Context, updater: AppUpdater): Boolean {
            val release = updater.toNotify() ?: return false
            val nm = NotificationManagerCompat.from(context)
            // Not marked as told until it can be shown.
            if (!ReadyReminderScheduler.hasNotificationPermission(context) || !nm.areNotificationsEnabled()) return false
            ensureChannel(context)
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, ROUTE_APP_UPDATE)
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Ready ${release.version} is available")
                .setContentText("Tap to see what is new and install it.")
                .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
                .setContentIntent(PendingIntent.getActivity(context, NOTIFICATION_ID, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build()
            if (runCatching { nm.notify(NOTIFICATION_ID, notification) }.isFailure) return false
            updater.notified(release)
            return true
        }

        /** Takes the notification away once there is nothing to install any more. */
        fun clearIfDone(context: Context, updater: AppUpdater) {
            if (updater.state.value.available == null) runCatching { NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID) }
        }
    }
}
