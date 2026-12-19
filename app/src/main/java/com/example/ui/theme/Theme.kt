package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class FieldsteadStatusColors(
    val ready: Color,
    val readyContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val critical: Color,
    val criticalContainer: Color,
    val blue: Color = StatusBlueDark,
    val blueContainer: Color = StatusBlueContainerDark,
    val accentSoft: Color = StatusAccentSoftDark,
    val textSecondary: Color = DarkTextSecondary,
    val isDark: Boolean = true
)

val LocalFieldsteadStatusColors = staticCompositionLocalOf {
    FieldsteadStatusColors(
        ready = StatusReadyDark,
        readyContainer = StatusReadyContainerDark,
        warning = StatusWarningDark,
        warningContainer = StatusWarningContainerDark,
        critical = StatusCriticalDark,
        criticalContainer = StatusCriticalContainerDark,
        blue = StatusBlueDark,
        blueContainer = StatusBlueContainerDark,
        accentSoft = StatusAccentSoftDark,
        textSecondary = DarkTextSecondary,
        isDark = true
    )
}

private val ReadyDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = DarkOnPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = DarkOnSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = DarkOnSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = DarkOnTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = DarkOnTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnBackground,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceContainer,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer
)

private val ReadyLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightPrimaryContainer,
    onPrimaryContainer = LightOnPrimaryContainer,
    secondary = LightSecondary,
    onSecondary = LightOnSecondary,
    secondaryContainer = LightSecondaryContainer,
    onSecondaryContainer = LightOnSecondaryContainer,
    tertiary = LightTertiary,
    onTertiary = LightOnTertiary,
    tertiaryContainer = LightTertiaryContainer,
    onTertiaryContainer = LightOnTertiaryContainer,
    background = LightBackground,
    onBackground = LightOnBackground,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceContainer,
    onSurfaceVariant = LightOnSurfaceVariant,
    surfaceContainerLow = LightSurfaceContainerLow,
    surfaceContainer = LightSurfaceContainer,
    surfaceContainerHigh = LightSurfaceContainerHigh,
    surfaceContainerHighest = LightSurfaceContainerHighest,
    outline = LightOutline,
    outlineVariant = LightOutlineVariant,
    error = LightError,
    onError = LightOnError,
    errorContainer = LightErrorContainer,
    onErrorContainer = LightOnErrorContainer
)

// Exact Ready radii: --r-sm: 8dp, --r: 12dp, --r-lg: 18dp
private val ReadyShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(22.dp)
)

@Composable
fun FieldsteadTheme(
    darkTheme: Boolean = true,
    accent: com.example.data.local.ReadyAccent = com.example.data.local.ReadyAccent.AMBER,
    content: @Composable () -> Unit
) {
    val accentPrimary = Color(if (darkTheme) accent.darkPrimaryHex else accent.lightPrimaryHex)
    val accentOnPrimary = Color(if (darkTheme) accent.darkOnPrimaryHex else accent.lightOnPrimaryHex)
    val accentContainer = Color(if (darkTheme) accent.darkContainerHex else accent.lightContainerHex)

    val colorScheme = if (darkTheme) {
        ReadyDarkColorScheme.copy(
            primary = accentPrimary,
            onPrimary = accentOnPrimary,
            primaryContainer = accentContainer,
            onPrimaryContainer = accentPrimary
        )
    } else {
        ReadyLightColorScheme.copy(
            primary = accentPrimary,
            onPrimary = accentOnPrimary,
            primaryContainer = accentContainer,
            onPrimaryContainer = accentPrimary
        )
    }
    val statusColors = if (darkTheme) {
        FieldsteadStatusColors(
            ready = StatusReadyDark,
            readyContainer = StatusReadyContainerDark,
            warning = StatusWarningDark,
            warningContainer = StatusWarningContainerDark,
            critical = StatusCriticalDark,
            criticalContainer = StatusCriticalContainerDark,
            blue = StatusBlueDark,
            blueContainer = StatusBlueContainerDark,
            accentSoft = accentPrimary.copy(alpha = 0.14f),
            textSecondary = DarkTextSecondary,
            isDark = true
        )
    } else {
        FieldsteadStatusColors(
            ready = StatusReadyLight,
            readyContainer = StatusReadyContainerLight,
            warning = StatusWarningLight,
            warningContainer = StatusWarningContainerLight,
            critical = StatusCriticalLight,
            criticalContainer = StatusCriticalContainerLight,
            blue = StatusBlueLight,
            blueContainer = StatusBlueContainerLight,
            accentSoft = accentPrimary.copy(alpha = 0.12f),
            textSecondary = LightTextSecondary,
            isDark = false
        )
    }

    CompositionLocalProvider(LocalFieldsteadStatusColors provides statusColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FieldsteadTypography,
            shapes = ReadyShapes,
            content = content
        )
    }
}
