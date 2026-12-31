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
import com.example.nearby.NearBluetooth
import com.example.nearby.NearPeer
import com.example.nearby.NearSupport
import com.example.nearby.NearWifi
import com.example.nearby.Way
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Finds the family's phones over Bluetooth and Wi-Fi Direct and keeps them connected, also while the app is closed. Off until the user turns it on. */
class NearbyService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:nearby").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 10 to 12 count finding phones as using the location, which a service may only do when it says so.
        val location = Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..Build.VERSION_CODES.S_V2 && NearSupport.allowed(this, Way.WIFI)
        val type = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) 0 else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        // Refused when Android does not allow a start now; opening the app starts it again.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !BackgroundNotice.start(this, BackgroundNotice.Kind.NEARBY, type, SEARCHING)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running?.isActive != true) running = scope.launch {
            val repository = FieldsteadRepository.get(applicationContext)
            val messenger = repository.messenger
            val nearby = messenger.nearby
            // The phone may be asleep: keep it awake while something is on its way.
            nearby.onBusy = { wakeLock.acquire(10_000L) }
            launch {
                nearby.peers.map(::text).distinctUntilChanged().collect { t ->
                    BackgroundNotice.update(this@NearbyService, BackgroundNotice.Kind.NEARBY, t)
                }
            }
            // What the Hub has is for those around as well, and what they say for the Hub.
            launch { while (true) { messenger.refresh(); delay(120_000L) } }
            // Where people are, too: every minute for those in reach, else now and then for whoever comes next.
            launch {
                while (true) {
                    if (ThemePreferences(applicationContext).getServerConfigSnapshot().isConfigured) repository.refreshPeople()
                    val before = nearby.peers.value.size
                    withTimeoutOrNull(if (before > 0) 60_000L else 300_000L) { nearby.peers.first { it.size > before } }
                    // Phones that come and go do not make it ask all the time.
                    delay(10_000L)
                }
            }
            combine(messenger.settings.map { Triple(it.nearBluetooth, it.nearWifi, it.relays) }.distinctUntilChanged(), nearby.keyChanges, nearby.wifiBusy) { on, _, busy -> on.copy(second = on.second && !busy) }.collectLatest { (bluetooth, wifi, relays) ->
                nearby.setRelay(relays)
                coroutineScope {
                    if (bluetooth && NearSupport.bluetooth(applicationContext)) launch { NearBluetooth(applicationContext, nearby).run() }
                    if (wifi && NearSupport.wifi(applicationContext)) launch { NearWifi(applicationContext, nearby).run() }
                }
            }
        }
        return START_STICKY
    }

    private fun text(peers: List<NearPeer>) = if (peers.isEmpty()) SEARCHING else "In reach: ${peers.map { it.name.ifBlank { "a phone" } }.distinct().joinToString()}"

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        BackgroundNotice.stop(this, BackgroundNotice.Kind.NEARBY)
        super.onDestroy()
    }

    companion object {
        private const val SEARCHING = "Looking for your family's phones"

        /** Starts or stops the service to match the settings. */
        suspend fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, NearbyService::class.java)
            val s = ThemePreferences(app).getMessaging()
            if (s.near && s.ready) BackgroundNotice.launch(app, BackgroundNotice.Kind.NEARBY, intent) else runCatching { app.stopService(intent) }
        }
    }
}
