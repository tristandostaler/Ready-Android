package com.example.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Backpack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Sanitizer
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.GuideCategory
import com.example.data.repository.SyncStatusSnapshot
import com.example.data.repository.SyncStatusState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

fun guideCategoryIcon(category: GuideCategory): ImageVector = when (category) {
    GuideCategory.WATER -> Icons.Filled.WaterDrop
    GuideCategory.SHELTER -> Icons.Filled.Terrain
    GuideCategory.FIRE -> Icons.Filled.LocalFireDepartment
    GuideCategory.MEDICAL -> Icons.Filled.MedicalServices
    GuideCategory.COMMS -> Icons.Filled.Radio
    GuideCategory.EVACUATION -> Icons.Filled.DirectionsRun
    GuideCategory.FOOD -> Icons.Filled.Restaurant
    GuideCategory.NAVIGATION -> Icons.Filled.Explore
    GuideCategory.SANITATION -> Icons.Filled.Sanitizer
}

fun readyInventoryCategoryIcon(category: String): ImageVector = when (category.lowercase()) {
    "water" -> Icons.Filled.WaterDrop
    "food", "cooking" -> Icons.Filled.Restaurant
    "medical" -> Icons.Filled.MedicalServices
    "hygiene & sanitation", "sanitation" -> Icons.Filled.Sanitizer
    "batteries", "power & lighting", "power" -> Icons.Filled.BatteryChargingFull
    "fuel" -> Icons.Filled.LocalGasStation
    "shelter & warmth", "shelter" -> Icons.Filled.Terrain
    "communication", "comms" -> Icons.Filled.Radio
    "security" -> Icons.Filled.Security
    "clothing" -> Icons.Filled.Checkroom
    "pets" -> Icons.Filled.Pets
    "documents & money" -> Icons.Filled.Description
    else -> Icons.Filled.Build
}

fun readyListKindIcon(kind: String): ImageVector = when (kind.lowercase()) {
    "kit" -> Icons.Filled.Backpack
    "packing" -> Icons.Filled.Luggage
    "shopping" -> Icons.Filled.ShoppingCart
    else -> Icons.Filled.Checklist
}

@DrawableRes
fun guideBannerResId(bannerKey: String): Int = when (bannerKey) {
    "medical_fire" -> R.drawable.img_guide_medical_fire_1797465637488
    "comms_evac" -> R.drawable.img_guide_comms_evac_1797465637997
    else -> R.drawable.img_guide_water_shelter_1797465637740
}

fun formatShortDate(millis: Long): String {
    val formatter = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    return formatter.format(Date(millis))
}

fun formatTimeShort(millis: Long): String {
    if (millis <= 0L) return "Never"
    val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
    return formatter.format(Date(millis))
}

fun formatExpiryLabel(daysUntilExpiry: Long?): String {
    if (daysUntilExpiry == null) return "No expiry"
    return when {
        daysUntilExpiry < -1L -> "Expired ${-daysUntilExpiry}d ago"
        daysUntilExpiry == -1L -> "Expired yesterday"
        daysUntilExpiry == 0L -> "Expires today"
        daysUntilExpiry <= 60L -> "Exp. in ${daysUntilExpiry}d"
        daysUntilExpiry <= 730L -> "Exp. in ${daysUntilExpiry / 30}mo"
        else -> "Exp. in ${daysUntilExpiry / 365}yr"
    }
}

@Composable
fun StatusPillBadge(
    text: String,
    contentColor: Color,
    containerColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(6.dp),
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.28f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun SyncStatusBadge(
    syncStatus: SyncStatusSnapshot,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    darkSurfaceOverlay: Boolean = false
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val (icon, label, fgColor, bgColor) = when (syncStatus.state) {
        SyncStatusState.SYNCED -> Quad(
            Icons.Filled.CloudDone,
            "SYNCED",
            if (darkSurfaceOverlay) Color(0xFF7BE098) else statusColors.ready,
            if (darkSurfaceOverlay) Color(0xCC131B15) else statusColors.readyContainer
        )
        SyncStatusState.SYNCING -> Quad(
            Icons.Filled.CloudSync,
            "SYNCING…",
            if (darkSurfaceOverlay) Color(0xFFF6B756) else statusColors.warning,
            if (darkSurfaceOverlay) Color(0xCC241C0F) else statusColors.warningContainer
        )
        SyncStatusState.OFFLINE_QUEUED -> Quad(
            if (syncStatus.pendingCount > 0) Icons.Filled.CloudUpload else Icons.Filled.CloudOff,
            if (syncStatus.pendingCount > 0) "QUEUED (${syncStatus.pendingCount})" else "OFFLINE",
            if (darkSurfaceOverlay) Color(0xFFF6B756) else statusColors.warning,
            if (darkSurfaceOverlay) Color(0xCC241C0F) else statusColors.warningContainer
        )
        SyncStatusState.CONFLICTS -> Quad(
            Icons.Filled.SyncProblem,
            "CONFLICTS (${syncStatus.conflictCount})",
            if (darkSurfaceOverlay) Color(0xFFF88989) else statusColors.critical,
            if (darkSurfaceOverlay) Color(0xCC2C1414) else statusColors.criticalContainer
        )
        SyncStatusState.CONFLICTS -> Quad(
            Icons.Filled.SyncProblem,
            "CONFLICTS (${syncStatus.conflictCount})",
            if (darkSurfaceOverlay) Color(0xFFF88989) else statusColors.critical,
            if (darkSurfaceOverlay) Color(0xCC2C1414) else statusColors.criticalContainer
        )
        SyncStatusState.ERROR -> Quad(
            Icons.Filled.SyncProblem,
            if (syncStatus.pendingCount > 0) "RETRY (${syncStatus.pendingCount})" else "SYNC ERR",
            if (darkSurfaceOverlay) Color(0xFFF88989) else statusColors.critical,
            if (darkSurfaceOverlay) Color(0xCC2C1414) else statusColors.criticalContainer
        )
        SyncStatusState.LOCAL_ONLY -> Quad(
            Icons.Filled.CloudOff,
            "OFFLINE LOCAL",
            if (darkSurfaceOverlay) Color(0xFF7BE098) else statusColors.ready,
            if (darkSurfaceOverlay) Color(0xCC131B15) else statusColors.readyContainer
        )
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .testTag("sync_status_badge"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = bgColor,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, fgColor.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fgColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
fun OfflineReadyBadge(
    modifier: Modifier = Modifier,
    darkSurfaceOverlay: Boolean = false
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val bgColor = if (darkSurfaceOverlay) Color(0xCC131B15) else statusColors.readyContainer
    val fgColor = if (darkSurfaceOverlay) Color(0xFF7BE098) else statusColors.ready

    Surface(
        modifier = modifier,
        color = bgColor,
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, fgColor.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(fgColor)
            )
            Text(
                text = "100% OFFLINE",
                style = MaterialTheme.typography.labelSmall,
                color = fgColor
            )
        }
    }
}

@Composable
fun ReadinessGauge(
    scorePercent: Int,
    modifier: Modifier = Modifier,
    size: Dp = 104.dp,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.White.copy(alpha = 0.16f),
    textColor: Color = Color.White
) {
    val animatedSweep by animateFloatAsState(
        targetValue = (scorePercent.coerceIn(0, 100) / 100f) * 260f,
        animationSpec = tween(durationMillis = 700),
        label = "readiness_sweep"
    )

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 9.dp.toPx()
            val inset = strokePx / 2f + 4.dp.toPx()
            val arcSize = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            val topLeft = Offset(inset, inset)

            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            val outerR = this.size.minDimension / 2f
            val innerR = outerR - 3.dp.toPx()
            for (deg in 140..400 step 26) {
                val rad = deg * PI / 180.0
                val p1 = Offset(
                    x = center.x + (innerR * cos(rad)).toFloat(),
                    y = center.y + (innerR * sin(rad)).toFloat()
                )
                val p2 = Offset(
                    x = center.x + (outerR * cos(rad)).toFloat(),
                    y = center.y + (outerR * sin(rad)).toFloat()
                )
                drawLine(
                    color = trackColor,
                    start = p1,
                    end = p2,
                    strokeWidth = 1.5.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            drawArc(
                color = trackColor,
                startAngle = 140f,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )

            drawArc(
                color = accentColor,
                startAngle = 140f,
                sweepAngle = animatedSweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$scorePercent%",
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 24.sp,
                color = textColor
            )
            Text(
                text = "READY",
                style = MaterialTheme.typography.labelSmall,
                color = textColor.copy(alpha = 0.75f)
            )
        }
    }
}

@Composable
fun TacticalSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionTestTag: String? = null,
    onActionClick: (() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(16.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
        if (actionLabel != null && onActionClick != null) {
            TextButton(
                onClick = onActionClick,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
fun FieldEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    actionTestTag: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(18.dp))
                Button(
                    onClick = onAction,
                    modifier = if (actionTestTag != null) Modifier.testTag(actionTestTag) else Modifier
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}
