package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.SpaceGroteskFontFamily

/**
 * Exact Ready radial ambient background (--bg + --bg-grad from styles.css).
 */
@Composable
fun Modifier.readyAmbientBackground(): Modifier {
    val bg = MaterialTheme.colorScheme.background
    val isDark = LocalFieldsteadStatusColors.current.isDark
    val amberGlow = if (isDark) Color(0x14F5A524) else Color(0x14D9820B)
    val greenGlow = if (isDark) Color(0x1082B464) else Color(0x125A8C3C)
    return this
        .background(bg)
        .drawBehind {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(amberGlow, Color.Transparent),
                    center = Offset(size.width * 0.85f, -size.height * 0.05f),
                    radius = size.maxDimension * 0.72f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(greenGlow, Color.Transparent),
                    center = Offset(-size.width * 0.08f, size.height * 1.05f),
                    radius = size.maxDimension * 0.65f
                )
            )
        }
}

enum class ReadyTone { NEUTRAL, ACCENT, GREEN, RED, YELLOW, BLUE }

@Composable
fun readyToneColors(tone: ReadyTone): Pair<Color, Color> {
    val sc = LocalFieldsteadStatusColors.current
    val cs = MaterialTheme.colorScheme
    return when (tone) {
        ReadyTone.ACCENT -> cs.primary to sc.accentSoft
        ReadyTone.GREEN -> sc.ready to sc.readyContainer
        ReadyTone.RED -> sc.critical to sc.criticalContainer
        ReadyTone.YELLOW -> sc.warning to sc.warningContainer
        ReadyTone.BLUE -> sc.blue to sc.blueContainer
        ReadyTone.NEUTRAL -> sc.textSecondary to cs.surfaceContainerHigh
    }
}

@Composable
fun readyScoreColor(score: Double?): Color {
    val sc = LocalFieldsteadStatusColors.current
    if (score == null) return MaterialTheme.colorScheme.onSurfaceVariant
    return when {
        score >= 0.75 -> sc.ready
        score >= 0.40 -> sc.warning
        else -> sc.critical
    }
}

/**
 * Exact Ready `.icon-tile` rounded square icon container.
 */
@Composable
fun ReadyIconTile(
    icon: ImageVector,
    tone: ReadyTone = ReadyTone.NEUTRAL,
    size: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val (fg, bg) = readyToneColors(tone)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Exact Ready `.bar` / `.bar.thin` horizontal progress bar.
 */
@Composable
fun ReadyProgressBar(
    progress: Float,
    color: Color = MaterialTheme.colorScheme.primary,
    height: Dp = 5.dp,
    modifier: Modifier = Modifier
) {
    val clamped = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing),
        label = "ready_bar"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(99.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        if (animated > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animated)
                    .height(height)
                    .clip(RoundedCornerShape(99.dp))
                    .background(color)
            )
        }
    }
}

/**
 * Exact Ready `.ring` 360-degree circular readiness gauge (148dp on Dashboard Hero).
 */
@Composable
fun ReadyRingGauge(
    score: Double,
    size: Dp = 132.dp,
    strokeWidth: Dp = 11.dp,
    modifier: Modifier = Modifier
) {
    val clamped = score.toFloat().coerceIn(0f, 1f)
    val animated by animateFloatAsState(
        targetValue = clamped,
        animationSpec = tween(durationMillis = 850, easing = FastOutSlowInEasing),
        label = "ready_ring"
    )
    val ringColor = readyScoreColor(score)
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val percent = (score * 100.0).toInt().coerceIn(0, 100)

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            val topLeft = Offset(inset, inset)
            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (animated > 0.005f) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animated,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "$percent",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 34.sp,
                    lineHeight = 36.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "%",
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp, start = 1.dp)
                )
            }
            Text(
                text = "ready",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Exact Ready `.badge` compact rounded pill (6dp radius, tinted soft background).
 */
@Composable
fun ReadyBadge(
    text: String,
    tone: ReadyTone = ReadyTone.NEUTRAL,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    val (fg, bg) = readyToneColors(tone)
    Surface(
        modifier = modifier,
        color = bg,
        shape = RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = fg
            )
        }
    }
}

/**
 * Exact Ready `.card` surface (18dp radius, 1dp --border, --surface bg).
 */
@Composable
fun ReadyCard(
    modifier: Modifier = Modifier,
    elevatedSurface: Boolean = false,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    containerColor: Color = if (elevatedSurface) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
    cornerRadius: Dp = 18.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val mod = if (onClick != null) {
        modifier
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(onClick = onClick)
    } else {
        modifier
    }
    Surface(
        modifier = mod,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        content()
    }
}

/**
 * Exact Ready `.page-head` with uppercase amber eyebrow, Space Grotesk H1, subtitle, and optional actions.
 */
@Composable
fun ReadyPageHead(
    eyebrow: String,
    eyebrowIcon: ImageVector,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = eyebrowIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = eyebrow.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                letterSpacing = 0.9.sp
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            if (actions != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
