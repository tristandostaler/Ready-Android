package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.GpsOff
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.local.HouseholdSettings
import com.example.data.model.ReadyWaypoint
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.SelectableColumn
import com.example.ui.components.copyOnLongPress
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.SpaceGroteskFontFamily
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

@SuppressLint("MissingPermission")
fun fetchLastKnownLocation(context: Context): Location? {
    if (!hasLocationPermission(context)) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val candidates = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
    return candidates.maxByOrNull { it.time }
}

fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val r = 6371.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2) * sin(dLat / 2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
        sin(dLon / 2) * sin(dLon / 2)
    val c = 2 * atan2(sqrt(a), sqrt(1 - a))
    return r * c
}

fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLon = Math.toRadians(lon2 - lon1)
    val y = sin(dLon) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
    val brng = Math.toDegrees(atan2(y, x))
    return ((brng + 360.0) % 360.0).toFloat()
}

fun cardinalDirection(degrees: Float): String {
    val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
    val idx = (((degrees % 360f) + 360f) % 360f / 45f).roundToInt() % 8
    return dirs[idx]
}

@Composable
fun OfflineFieldSensorsPane(
    waypoints: List<ReadyWaypoint>,
    householdSettings: HouseholdSettings,
    listState: LazyListState,
    onQuickSaveWaypoint: (name: String, kind: String, lat: Double, lng: Double, notes: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openInAppMap = com.example.ui.screens.LocalOpenInAppMap.current
    val statusColors = LocalFieldsteadStatusColors.current
    val view = androidx.compose.ui.platform.LocalView.current

    // ---- 1. Magnetic Compass via SensorManager (Zero permissions required) ----
    var headingDeg by remember { mutableFloatStateOf(0f) }
    var hasCompassSensor by remember { mutableStateOf(true) }
    var magneticFieldUt by remember { mutableFloatStateOf(0f) }
    var sensorAccuracy by remember { mutableIntStateOf(SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM) }

    DisposableEffect(context) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val rotSensor = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelSensor = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magSensor = sm?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (sm == null || (rotSensor == null && (accelSensor == null || magSensor == null))) {
            hasCompassSensor = false
            onDispose { }
        } else {
            val gravity = FloatArray(3)
            val geomagnetic = FloatArray(3)
            var hasGravity = false
            var hasGeo = false
            val rMat = FloatArray(9)
            val orient = FloatArray(3)
            var smoothedDeg = 0f
            var initialized = false

            // Where the top of the screen points, also when the screen is turned.
            val turned = FloatArray(9)
            fun azimuth(): Float {
                val (x, y) = when (view.display?.rotation) {
                    android.view.Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    android.view.Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    android.view.Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(rMat, x, y, turned)
                SensorManager.getOrientation(turned, orient)
                return (orient[0] * 180.0 / PI).toFloat()
            }

            fun pushHeading(rawDeg: Float) {
                val normalized = ((rawDeg % 360f) + 360f) % 360f
                if (!initialized) {
                    smoothedDeg = normalized
                    initialized = true
                } else {
                    var delta = normalized - smoothedDeg
                    if (delta > 180f) delta -= 360f
                    if (delta < -180f) delta += 360f
                    smoothedDeg = ((smoothedDeg + delta * 0.18f) % 360f + 360f) % 360f
                }
                headingDeg = smoothedDeg
            }

            val listener = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) {
                    when (event.sensor.type) {
                        Sensor.TYPE_ROTATION_VECTOR -> {
                            SensorManager.getRotationMatrixFromVector(rMat, event.values)
                            pushHeading(azimuth())
                        }
                        Sensor.TYPE_ACCELEROMETER -> {
                            System.arraycopy(event.values, 0, gravity, 0, 3)
                            hasGravity = true
                            if (hasGeo && SensorManager.getRotationMatrix(rMat, null, gravity, geomagnetic)) {
                                pushHeading(azimuth())
                            }
                        }
                        Sensor.TYPE_MAGNETIC_FIELD -> {
                            System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                            hasGeo = true
                            val mag = sqrt(
                                event.values[0] * event.values[0] +
                                    event.values[1] * event.values[1] +
                                    event.values[2] * event.values[2]
                            )
                            magneticFieldUt = mag
                            if (rotSensor == null && hasGravity && SensorManager.getRotationMatrix(rMat, null, gravity, geomagnetic)) {
                                pushHeading(azimuth())
                            }
                        }
                    }
                }

                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                    if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
                        sensorAccuracy = accuracy
                    }
                }
            }

            if (rotSensor != null) {
                sm.registerListener(listener, rotSensor, SensorManager.SENSOR_DELAY_UI)
                if (magSensor != null) {
                    sm.registerListener(listener, magSensor, SensorManager.SENSOR_DELAY_NORMAL)
                }
            } else {
                sm.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_UI)
                sm.registerListener(listener, magSensor, SensorManager.SENSOR_DELAY_UI)
            }

            onDispose {
                sm.unregisterListener(listener)
            }
        }
    }

    // ---- 2. Live Offline GPS Location & Waypoint Bearings ----
    var gpsGranted by remember { mutableStateOf(hasLocationPermission(context)) }
    var gpsActive by remember { mutableStateOf(gpsGranted) }
    var currentLocation by remember { mutableStateOf<Location?>(if (gpsGranted) fetchLastKnownLocation(context) else null) }
    var gpsStatusNote by remember { mutableStateOf(if (gpsGranted) "Listening for offline GPS satellites…" else "Location permission needed for live GPS") }
    var showSaveWaypointDialog by remember { mutableStateOf(false) }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val ok = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        gpsGranted = ok
        gpsActive = ok
        if (ok) {
            currentLocation = fetchLastKnownLocation(context)
            gpsStatusNote = "Acquiring GPS fix…"
        } else {
            gpsStatusNote = "Location permission denied — compass still works offline."
        }
    }

    DisposableEffect(gpsGranted, gpsActive) {
        if (!gpsGranted || !gpsActive) {
            onDispose { }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val locListener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    currentLocation = location
                    gpsStatusNote = "Fix via ${location.provider?.uppercase(Locale.US) ?: "GPS"} (±${location.accuracy.roundToInt()}m)"
                }

                @Deprecated("Deprecated in Android API")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            if (lm != null) {
                runCatching {
                    if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        @SuppressLint("MissingPermission")
                        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2500L, 2f, locListener, Looper.getMainLooper())
                    }
                    if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        @SuppressLint("MissingPermission")
                        lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 5f, locListener, Looper.getMainLooper())
                    }
                }
            }
            onDispose {
                runCatching { lm?.removeUpdates(locListener) }
            }
        }
    }

    // Bearings to places are from true north, the compass shows magnetic north: this is what lies between them here.
    val declination = remember(currentLocation?.let { it.latitude.roundToInt() to it.longitude.roundToInt() }) {
        currentLocation?.let { android.hardware.GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), System.currentTimeMillis()).declination } ?: 0f
    }
    val geoWaypoints = remember(waypoints) { waypoints.filter { it.lat != null && it.lng != null } }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
                .testTag("field_sensors_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Live Magnetic Compass Card
            item(key = "sensor_compass") {
                ReadyCard(modifier = Modifier.fillMaxWidth().testTag("compass_card")) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ReadyIconTile(Icons.Filled.Explore, ReadyTone.ACCENT)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Offline Magnetic Compass", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (hasCompassSensor) "Works with zero signal or GPS" else "Magnetometer sensor not present on this device",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val accLabel = when (sensorAccuracy) {
                                SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "High"
                                SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Good"
                                else -> "Calibrate"
                            }
                            val accTone = when (sensorAccuracy) {
                                SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> ReadyTone.GREEN
                                SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> ReadyTone.ACCENT
                                else -> ReadyTone.YELLOW
                            }
                            if (hasCompassSensor) {
                                ReadyBadge(accLabel, accTone)
                            }
                        }

                        if (hasCompassSensor) {
                            val primary = MaterialTheme.colorScheme.primary
                            val outline = MaterialTheme.colorScheme.outlineVariant
                            val onSurface = MaterialTheme.colorScheme.onSurface
                            val critical = statusColors.critical

                            Box(
                                modifier = Modifier.size(210.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    val radius = size.minDimension / 2f - 10.dp.toPx()

                                    // Outer bezel
                                    drawCircle(
                                        color = outline,
                                        radius = radius,
                                        style = Stroke(width = 2.dp.toPx())
                                    )

                                    // Rotating dial ticks (-headingDeg so North rotates smoothly)
                                    rotate(degrees = -headingDeg, pivot = Offset(cx, cy)) {
                                        for (deg in 0 until 360 step 10) {
                                            val isMajor = deg % 90 == 0
                                            val isMid = deg % 30 == 0
                                            val tickLen = when {
                                                isMajor -> 14.dp.toPx()
                                                isMid -> 9.dp.toPx()
                                                else -> 5.dp.toPx()
                                            }
                                            val rad = Math.toRadians(deg.toDouble() - 90.0)
                                            val startR = radius - tickLen
                                            val sx = cx + (startR * cos(rad)).toFloat()
                                            val sy = cy + (startR * sin(rad)).toFloat()
                                            val ex = cx + (radius * cos(rad)).toFloat()
                                            val ey = cy + (radius * sin(rad)).toFloat()
                                            drawLine(
                                                color = if (deg == 0) critical else if (isMajor) primary else outline,
                                                start = Offset(sx, sy),
                                                end = Offset(ex, ey),
                                                strokeWidth = if (isMajor) 3.dp.toPx() else 1.5.dp.toPx(),
                                                cap = StrokeCap.Round
                                            )
                                        }

                                        // North pointer triangle
                                        val northPath = Path().apply {
                                            moveTo(cx, cy - radius + 18.dp.toPx())
                                            lineTo(cx - 10.dp.toPx(), cy)
                                            lineTo(cx + 10.dp.toPx(), cy)
                                            close()
                                        }
                                        drawPath(northPath, color = critical)

                                        // South tail triangle
                                        val southPath = Path().apply {
                                            moveTo(cx, cy + radius - 18.dp.toPx())
                                            lineTo(cx - 8.dp.toPx(), cy)
                                            lineTo(cx + 8.dp.toPx(), cy)
                                            close()
                                        }
                                        drawPath(southPath, color = onSurface.copy(alpha = 0.25f))
                                    }

                                    // Fixed top lubber line
                                    drawLine(
                                        color = primary,
                                        start = Offset(cx, cy - radius - 6.dp.toPx()),
                                        end = Offset(cx, cy - radius + 6.dp.toPx()),
                                        strokeWidth = 3.dp.toPx(),
                                        cap = StrokeCap.Round
                                    )
                                    // Center pivot
                                    drawCircle(color = onSurface, radius = 5.dp.toPx())
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "${headingDeg.roundToInt().toString().padStart(3, '0')}°",
                                    fontFamily = SpaceGroteskFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 34.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = cardinalDirection(headingDeg),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 20.sp,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(bottom = 5.dp)
                                )
                            }

                            val fieldText = if (magneticFieldUt > 0f) {
                                String.format(Locale.US, "Magnetic field: %.1f µT · Move phone in figure-8 to calibrate", magneticFieldUt)
                            } else {
                                "Hold device flat · Move in a figure-8 if heading drifts"
                            }
                            Text(
                                text = fieldText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 2. Offline GPS & Coordinates Card
            item(key = "sensor_gps") {
                ReadyCard(modifier = Modifier.fillMaxWidth().testTag("gps_card")) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ReadyIconTile(
                                if (currentLocation != null) Icons.Filled.GpsFixed else Icons.Filled.GpsOff,
                                if (currentLocation != null) ReadyTone.GREEN else ReadyTone.BLUE
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Offline GPS Coordinates", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    gpsStatusNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (!gpsGranted) {
                            Button(
                                onClick = {
                                    locationPermissionLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().testTag("gps_enable_button")
                            ) {
                                Icon(Icons.Filled.GpsFixed, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Enable Live Offline GPS")
                            }
                        } else {
                            val loc = currentLocation
                            if (loc != null) {
                                ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                                    SelectableColumn(Modifier.padding(14.dp), spacing = 4.dp) {
                                        val position = formatLatLon(loc.latitude, loc.longitude)
                                        Text(
                                            text = position,
                                            modifier = Modifier.copyOnLongPress(position),
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        val altText = if (loc.hasAltitude()) {
                                            if (householdSettings.isImperial) "${(loc.altitude * 3.28084).roundToInt()} ft"
                                            else "${loc.altitude.roundToInt()} m"
                                        } else "—"
                                        Text(
                                            text = "Altitude: $altText · Accuracy: ±${loc.accuracy.roundToInt()}m",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { showSaveWaypointDialog = true },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).testTag("gps_save_waypoint_button")
                                    ) {
                                        Icon(Icons.Filled.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Save as Waypoint")
                                    }
                                    OutlinedButton(
                                        onClick = { gpsActive = !gpsActive },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Text(if (gpsActive) "Pause GPS" else "Resume GPS")
                                    }
                                }
                            } else {
                                Text(
                                    text = "Step near a window or outdoors for satellite lock. GPS works without cell service.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // 3. Waypoint Bearings List
            item(key = "waypoint_bearings_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Waypoint Bearings (${geoWaypoints.size})", style = MaterialTheme.typography.titleMedium)
                    ReadyBadge(
                        text = if (currentLocation != null) "Live bearing" else "Needs GPS",
                        tone = if (currentLocation != null) ReadyTone.GREEN else ReadyTone.NEUTRAL
                    )
                }
            }

            if (geoWaypoints.isEmpty()) {
                item(key = "waypoint_bearings_empty") {
                    ReadyCard(elevatedSurface = true, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Add GPS coordinates to any Evacuation Waypoint (in Vehicles & Routes, or via 'Save as Waypoint' above) to see live offline distance and compass bearing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(geoWaypoints, key = { "wp_bearing_${it.id}" }) { wp ->
                    val lat = wp.lat ?: return@items
                    val lng = wp.lng ?: return@items
                    val loc = currentLocation
                    val distKm = loc?.let { haversineKm(it.latitude, it.longitude, lat, lng) }
                    val brng = loc?.let { bearingDegrees(it.latitude, it.longitude, lat, lng) }
                    val relAngle = if (brng != null && hasCompassSensor) ((brng - headingDeg - declination + 720f) % 360f) else (brng ?: 0f)

                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier.size(42.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (brng != null) Icons.Filled.Navigation else Icons.Filled.Place,
                                    contentDescription = "Direction to ${wp.name}",
                                    tint = if (brng != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .rotate(relAngle)
                                )
                            }
                            SelectableColumn(Modifier.weight(1f)) {
                                val position = formatLatLon(lat, lng)
                                Text(wp.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${wp.kind.uppercase(Locale.US)} · $position",
                                    modifier = Modifier.copyOnLongPress(position),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (wp.route.isNotBlank()) {
                                    Text(
                                        text = wp.route,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (distKm != null && brng != null) {
                                Column(horizontalAlignment = Alignment.End) {
                                    val distLabel = if (householdSettings.isImperial) {
                                        val mi = distKm * 0.621371
                                        if (mi < 1.0) "${(mi * 5280).roundToInt()} ft" else String.format(Locale.US, "%.1f mi", mi)
                                    } else {
                                        if (distKm < 1.0) "${(distKm * 1000).roundToInt()} m" else String.format(Locale.US, "%.1f km", distKm)
                                    }
                                    Text(
                                        text = distLabel,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = "${brng.roundToInt()}° true ${cardinalDirection(brng)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    openInAppMap(
                                        MapFocus(key = "wp${wp.id}", label = wp.name, lat = lat, lon = lng, address = wp.address)
                                    )
                                },
                                modifier = Modifier.testTag("bearing_open_maps_${wp.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Map,
                                    contentDescription = "Open ${wp.name} in maps",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val locForSave = currentLocation
    if (showSaveWaypointDialog && locForSave != null) {
        var name by remember { mutableStateOf("") }
        var kind by remember { mutableStateOf("other") }
        var notes by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showSaveWaypointDialog = false },
            title = { Text("Save Current GPS Waypoint") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SelectableColumn {
                        val position = formatLatLon(locForSave.latitude, locForSave.longitude)
                        Text(
                            text = "GPS: $position (±${locForSave.accuracy.roundToInt()}m)",
                            modifier = Modifier.copyOnLongPress(position),
                            fontFamily = JetBrainsMonoFontFamily,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Waypoint Name *") },
                        placeholder = { Text("e.g., Ridge Rally Point, Spring Water") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(MAP_WAYPOINT_KINDS) { (k, glyph) ->
                            androidx.compose.material3.FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text("$glyph $k") })
                        }
                    }
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Route / Landmarks") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            onQuickSaveWaypoint(
                                name.trim(),
                                kind,
                                locForSave.latitude,
                                locForSave.longitude,
                                notes.trim()
                            )
                            showSaveWaypointDialog = false
                        }
                    },
                    enabled = name.isNotBlank()
                ) {
                    Text("Save Waypoint")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveWaypointDialog = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Opens coordinates (or a street address fallback) in any installed offline/online maps app
 * supporting standard `geo:` URIs (Organic Maps, OsmAnd, Google Maps, etc.).
 */
fun openLocationInMaps(
    context: Context,
    label: String,
    lat: Double? = null,
    lng: Double? = null,
    address: String = ""
): Boolean {
    val cleanLabel = label.trim().ifBlank { "Waypoint" }
    val geoUriString = when {
        lat != null && lng != null -> {
            val coords = String.format(Locale.US, "%.6f,%.6f", lat, lng)
            "geo:$coords?q=$coords(${Uri.encode(cleanLabel)})"
        }
        address.isNotBlank() -> "geo:0,0?q=${Uri.encode(address.trim())}"
        label.isNotBlank() -> "geo:0,0?q=${Uri.encode(cleanLabel)}"
        else -> return false
    }
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(geoUriString))
    val launched = runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
    if (!launched) {
        Toast.makeText(
            context,
            "No maps app found. Install Organic Maps, OsmAnd, or Google Maps.",
            Toast.LENGTH_SHORT
        ).show()
    }
    return launched
}
