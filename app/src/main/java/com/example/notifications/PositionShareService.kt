package com.example.notifications

import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.location.LocationListenerCompat
import com.example.data.local.PhonePosition
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.PeoplePositions
import com.example.data.repository.PositionFix
import com.example.data.repository.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "Share my position": sends where this phone is to the Hub, a MeshCore radio and nearby phones, whichever are used, as precisely as GPS allows, also while the app is closed or
 * the screen is off. Off until the user turns it on; its notification says so for as long as it lasts.
 */
class PositionShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** How often it listens now; null when it does not. */
    private var listening: Boolean? = null
    private var best: PositionFix? = null
    private var sent: PositionFix? = null
    private var sentAt = 0L
    private var sending = false
    private var failures = 0
    private var waitUntil = 0L
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:position").apply { setReferenceCounted(false) }
    }
    // Not a lambda: before Android 11 the other methods of the listener have no body.
    private val listener = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) = got(location)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        // Refused when Android restarts the service without "all the time" access; opening the app starts it again.
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.POSITION, type, "Your family can see where this phone is. Tap to open the map and stop.")) {
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch {
            val prefs = ThemePreferences(applicationContext)
            if (wanted(prefs) && PhonePosition.allowed(this@PositionShareService)) listen(often = prefs.getServerConfigSnapshot().isConfigured && prefs.getMessaging().positions !in listOf(Route.MESH, Route.NEARBY)) else stopSelf()
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    /** [often]: for the Hub. The radio and nearby phones get it every few minutes, so the GPS can rest in between. */
    private fun listen(often: Boolean) {
        if (listening == often) return
        (getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.removeUpdates(listener)
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        // Also those turned off now: they start when the user turns location on.
        for ((provider, every) in listOf(LocationManager.GPS_PROVIDER to if (often) 2000L else 30_000L, LocationManager.NETWORK_PROVIDER to if (often) 10_000L else 60_000L)) {
            if (runCatching { lm.requestLocationUpdates(provider, every, 0f, listener, Looper.getMainLooper()) }.isSuccess) listening = often
        }
    }

    private fun got(l: Location) {
        // By the time since it was measured: the clock of a satellite and that of the phone may differ.
        val age = ((SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000).coerceAtLeast(0)
        val fix = PositionFix(
            l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy.toDouble() else null, System.currentTimeMillis() - age,
            alt = if (l.hasAltitude()) l.altitude else null, speed = if (l.hasSpeed()) l.speed.toDouble() else null, heading = if (l.hasBearing()) l.bearing.toDouble() else null
        )
        if (!PeoplePositions.replaces(best, fix)) return
        best = fix
        val now = SystemClock.elapsedRealtime()
        if (sending || now < waitUntil || !PeoplePositions.worthSending(sent, sentAt, fix, now)) return
        sending = true
        // The phone may be asleep: keep it awake just long enough to send.
        wakeLock.acquire(20_000L)
        scope.launch {
            try {
                if (FieldsteadRepository.get(applicationContext).sendPosition(fix).isSuccess) {
                    sent = fix; sentAt = now; failures = 0
                } else {
                    // Out of reach of the Hub: try less and less often, up to every minute, to spare the battery.
                    failures++
                    waitUntil = SystemClock.elapsedRealtime() + (5000L * failures).coerceAtMost(60_000L)
                }
            } finally {
                sending = false
                if (wakeLock.isHeld) wakeLock.release()
            }
        }
    }

    override fun onDestroy() {
        runCatching { (getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.removeUpdates(listener) }
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        BackgroundNotice.stop(this, BackgroundNotice.Kind.POSITION)
        super.onDestroy()
    }

    companion object {
        /** On, and there is a way to send that the user allows: a Hub, a radio or nearby phones. */
        private suspend fun wanted(prefs: ThemePreferences) = prefs.getPositionSharing().on &&
            prefs.getMessaging().let { it.positions.canShare(prefs.getServerConfigSnapshot().isConfigured, it.radio.isNotEmpty(), it.near) || it.packetPositions }

        /** Starts or stops the service to match the settings. [onScreen]: without it, Android wants location allowed "all the time". */
        suspend fun sync(context: Context, onScreen: Boolean) {
            val app = context.applicationContext
            val intent = Intent(app, PositionShareService::class.java)
            val prefs = ThemePreferences(app)
            val wanted = wanted(prefs) && PhonePosition.allowed(app)
            if (!wanted) runCatching { app.stopService(intent) }
            else if (onScreen || PhonePosition.allowedInBackground(app)) BackgroundNotice.launch(app, BackgroundNotice.Kind.POSITION, intent)
        }
    }
}
