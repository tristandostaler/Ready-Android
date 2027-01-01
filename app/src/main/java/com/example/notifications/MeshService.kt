package com.example.notifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.RadioState
import com.example.mesh.UsbRadios
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the connection to the MeshCore radio, also while the app is closed: messages arrive and wait their turn to be sent. Runs only when a radio was chosen. */
class MeshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:mesh").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // Refused when Android does not allow a start now; opening the app starts it again.
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.RADIO, type, "Connecting…")) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running?.isActive != true) running = scope.launch {
            val messenger = FieldsteadRepository.get(applicationContext).messenger
            // The phone may be asleep: keep it awake while something is on its way.
            messenger.onBusy = { wakeLock.acquire(15_000L) }
            val shown = launch {
                messenger.radio.map { text(it) }.distinctUntilChanged().collect { t ->
                    BackgroundNotice.update(this@MeshService, BackgroundNotice.Kind.RADIO, t)
                }
            }
            val hub = launch { while (true) { messenger.refresh(); delay(120_000L) } }
            // Plugged in again: no need to wait for the next try.
            val plugs = launch { UsbRadios.follow(applicationContext).drop(1).collect { if (it.isNotEmpty()) messenger.reconnectNow() } }
            messenger.runRadio()
            // The radio was removed.
            shown.cancel(); hub.cancel(); plugs.cancel()
            stopSelf()
        } else FieldsteadRepository.get(applicationContext).messenger.reconnectNow()
        return START_STICKY
    }

    private fun text(r: RadioState) = when (r.status) {
        RadioState.Status.ON -> "Connected to ${r.name}"
        RadioState.Status.LOST -> "Not connected. ${r.error}"
        else -> "Connecting…"
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        BackgroundNotice.stop(this, BackgroundNotice.Kind.RADIO)
        super.onDestroy()
    }

    companion object {
        /** Starts or stops the service to match whether a radio was chosen. */
        suspend fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, MeshService::class.java)
            val radio = ThemePreferences(app).getMessaging().radio
            UsbRadios.openWhenPlugged(app, radio.startsWith("usb:"))
            if (radio.isNotEmpty()) BackgroundNotice.launch(app, BackgroundNotice.Kind.RADIO, intent)
            else runCatching { app.stopService(intent) }
        }
    }
}
