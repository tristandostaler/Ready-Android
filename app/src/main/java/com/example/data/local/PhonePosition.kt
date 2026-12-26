package com.example.data.local

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Where the phone is, for the alerts of that place. */
object PhonePosition {
    data class Fix(val lat: Double, val lon: Double, val at: Long)

    private const val FRESH_MS = 10 * 60_000L
    private const val USABLE_MS = 24 * 3_600_000L

    private fun has(context: Context, permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun allowed(context: Context): Boolean =
        has(context, Manifest.permission.ACCESS_FINE_LOCATION) || has(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Whether the position can also be read while the app is not on screen. Android asks for it apart since version 10. */
    fun allowedInBackground(context: Context): Boolean =
        allowed(context) && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    /** A recent position when Android has one, else a new one, else the last known of the past day. Null when there is none. */
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context): Fix? {
        if (!allowed(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = runCatching { lm.getProviders(true) }.getOrDefault(emptyList())
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        val now = System.currentTimeMillis()
        if (last != null && now - last.time < FRESH_MS) return last.fix()
        // GPS last: indoors it takes long and often fails.
        for (provider in listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter { it in providers }) {
            withTimeoutOrNull(20_000L) { ask(context, lm, provider) }?.let { return it.fix() }
        }
        return last?.takeIf { now - it.time < USABLE_MS }?.fix()
    }

    private fun Location.fix() = Fix(latitude, longitude, time)

    @SuppressLint("MissingPermission")
    private suspend fun ask(context: Context, lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { waiting ->
        val cancel = CancellationSignal()
        waiting.invokeOnCancellation { cancel.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(lm, provider, cancel, ContextCompat.getMainExecutor(context)) { if (waiting.isActive) waiting.resume(it) }
        } catch (e: Exception) {
            // The permission can be taken back at any moment, and a provider can disappear.
            if (waiting.isActive) waiting.resume(null)
        }
    }
}
