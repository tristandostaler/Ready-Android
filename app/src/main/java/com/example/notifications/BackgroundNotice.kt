package com.example.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ui.ROUTE_ALERTS
import com.example.ui.ROUTE_MAPS
import com.example.ui.ROUTE_MESSAGES
import com.example.ui.ROUTE_SHARE
import com.example.ui.ROUTE_STAND_IN

/**
 * The one notification of everything Ready does in the background. Android wants one from each foreground service; they all give the same number, so that it
 * shows one, and keeps it until the last of them stops. Once the user swipes it away (Android 14 and later), it only comes back when something else starts.
 */
object BackgroundNotice {
    /** In order of importance: the first one running gives the title and what a tap opens. */
    enum class Kind(val title: String, val short: String, val route: String) {
        STAND_IN("Standing in for the Hub", "standing in for the Hub", ROUTE_STAND_IN),
        SHARE("Share nearby", "Share nearby", ROUTE_SHARE),
        POSITION("Sharing your position", "sharing your position", ROUTE_MAPS),
        RADIO("MeshCore radio", "MeshCore radio", ROUTE_MESSAGES),
        HANDHELD("Handheld radio", "handheld radio", ROUTE_MESSAGES),
        NEARBY("Nearby phones", "nearby phones", ROUTE_MESSAGES),
        BITCHAT("Bitchat", "Bitchat", ROUTE_MESSAGES),
        ALERTS("Instant alerts", "instant alerts", ROUTE_ALERTS)
    }

    private class Part(val service: Service, val type: Int, val text: String, val stop: Pair<String, PendingIntent>?)

    const val ID = 4105
    const val CHANNEL_ID = "ready_background"
    /** Each service had its own before 1.86. */
    private val OLD_CHANNELS = listOf("ready_position_sharing", "ready_nearby_phones", "ready_mesh_connection", "ready_hub_alert_connection", "ready_share_nearby", "ready_stand_in")

    private val parts = sortedMapOf<Kind, Part>()
    private var dismissed = false

    /**
     * Makes [service] a foreground service; false when Android refuses. Does nothing when it is one already: showing the notification again would bring back
     * one that was swiped away. [stop]: a button and what it does.
     */
    @Synchronized
    fun start(service: Service, kind: Kind, type: Int, text: String, stop: Pair<String, PendingIntent>? = null): Boolean {
        val before = parts[kind]
        if (before != null && before.service === service && before.type == type) return true
        parts[kind] = Part(service, type, text, stop)
        if (runCatching { ServiceCompat.startForeground(service, ID, build(service), type) }.isFailure) {
            if (before != null) parts[kind] = before else parts.remove(kind)
            return false
        }
        dismissed = false
        return true
    }

    @Synchronized
    fun update(service: Service, kind: Kind, text: String) {
        val p = parts[kind] ?: return
        if (p.service !== service || p.text == text) return
        parts[kind] = Part(service, p.type, text, p.stop)
        show(service)
    }

    /** From the service's onDestroy. Android removes the notification by itself with the last service, but not one updated at that very moment. */
    @Synchronized
    fun stop(service: Service, kind: Kind) {
        if (parts[kind]?.service !== service) return
        parts.remove(kind)
        if (parts.isNotEmpty()) return show(service)
        dismissed = false
        runCatching { manager(service).cancel(ID) }
    }

    /** Starts the service of [kind], or tells it to look at its settings again when it runs already. */
    fun launch(context: Context, kind: Kind, intent: Intent) {
        val runs = synchronized(this) { kind in parts }
        runCatching { if (runs) context.startService(intent) else ContextCompat.startForegroundService(context, intent) }
    }

    @Synchronized
    internal fun swipedAway() { dismissed = parts.isNotEmpty() }

    private fun show(context: Context) {
        if (!dismissed) runCatching { manager(context).notify(ID, build(context)) }
    }

    private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun build(context: Context): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) manager(context).let { nm ->
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Running in the background", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Ready shares your position or stays connected to your Hub, radio, Bitchat or nearby phones. You can hide it; messages and alerts have their own categories."
                setShowBadge(false)
            })
            OLD_CHANNELS.forEach { runCatching { nm.deleteNotificationChannel(it) } }
        }
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val first = parts.firstKey()
        val others = parts.keys.drop(1)
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, first.route)
        }
        val b = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(first.title)
            .setContentText(if (others.isEmpty()) parts.getValue(first).text else "Also on: ${others.joinToString { it.short }}")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, ID, open, immutable))
            .setDeleteIntent(PendingIntent.getBroadcast(context, ID, Intent(context, BackgroundNoticeSwiped::class.java), immutable))
        val lines = parts.entries.joinToString("\n") { (kind, p) -> if (kind == first) p.text else "${kind.title}: ${p.text}" }
        b.setStyle(NotificationCompat.BigTextStyle().bigText(lines))
        // The user must see at once that the position is shared; Android may wait 10 seconds with the others.
        if (Kind.POSITION in parts) b.setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        parts.values.forEach { p -> p.stop?.let { (label, intent) -> b.addAction(0, label, intent) } }
        return b.build()
    }
}

/** The user swiped the notification away. */
class BackgroundNoticeSwiped : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = BackgroundNotice.swipedAway()
}
