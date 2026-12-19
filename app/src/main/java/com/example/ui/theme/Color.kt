package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// =====================================================================
// Exact Ready (shtf-planner) Color System — from client/src/styles.css
// =====================================================================

// [data-theme='dark']
val DarkBackground = Color(0xFF0B0E0C)            // --bg
val DarkSurface = Color(0xFF121714)               // --surface
val DarkSurfaceContainerLow = Color(0xFF151B16)
val DarkSurfaceContainer = Color(0xFF182019)      // --surface-2
val DarkSurfaceContainerHigh = Color(0xFF1F2821)  // --surface-3
val DarkSurfaceContainerHighest = Color(0xFF28332A)

val DarkPrimary = Color(0xFFF5A524)               // --accent
val DarkOnPrimary = Color(0xFF1A1203)             // --accent-ink
val DarkPrimaryContainer = Color(0xFF2E2210)      // --accent-soft solid blend on dark
val DarkOnPrimaryContainer = Color(0xFFF5A524)

val DarkSecondary = Color(0xFF8FCF6A)             // --green
val DarkOnSecondary = Color(0xFF10220C)
val DarkSecondaryContainer = Color(0xFF1E2D1A)    // --green-soft solid blend
val DarkOnSecondaryContainer = Color(0xFF8FCF6A)

val DarkTertiary = Color(0xFF6CB4E6)              // --blue
val DarkOnTertiary = Color(0xFF0B2030)
val DarkTertiaryContainer = Color(0xFF162835)     // --blue-soft solid blend
val DarkOnTertiaryContainer = Color(0xFF6CB4E6)

val DarkOnBackground = Color(0xFFE8EEE7)          // --text
val DarkOnSurface = Color(0xFFE8EEE7)             // --text
val DarkOnSurfaceVariant = Color(0xFF7F8C83)      // --muted
val DarkTextSecondary = Color(0xFFB9C4BA)         // --text-2
val DarkOutline = Color(0xFF33423A)               // --border-strong
val DarkOutlineVariant = Color(0xFF243028)        // --border
val DarkError = Color(0xFFF06A5C)                 // --red
val DarkOnError = Color(0xFFFFFFFF)
val DarkErrorContainer = Color(0xFF331B19)        // --red-soft solid blend
val DarkOnErrorContainer = Color(0xFFF06A5C)

// [data-theme='light']
val LightBackground = Color(0xFFF4F2EC)           // --bg
val LightSurface = Color(0xFFFFFFFF)              // --surface
val LightSurfaceContainerLow = Color(0xFFFAF8F4)
val LightSurfaceContainer = Color(0xFFF7F5F0)     // --surface-2
val LightSurfaceContainerHigh = Color(0xFFEFECE4) // --surface-3
val LightSurfaceContainerHighest = Color(0xFFE4DFD3)

val LightPrimary = Color(0xFFD97D06)              // --accent
val LightOnPrimary = Color(0xFFFFFFFF)            // --accent-ink
val LightPrimaryContainer = Color(0xFFFAECDA)     // --accent-soft
val LightOnPrimaryContainer = Color(0xFFD97D06)

val LightSecondary = Color(0xFF3F8F2A)            // --green
val LightOnSecondary = Color(0xFFFFFFFF)
val LightSecondaryContainer = Color(0xFFE5F2E2)   // --green-soft
val LightOnSecondaryContainer = Color(0xFF3F8F2A)

val LightTertiary = Color(0xFF2F7FB8)             // --blue
val LightOnTertiary = Color(0xFFFFFFFF)
val LightTertiaryContainer = Color(0xFFE4F0F8)    // --blue-soft
val LightOnTertiaryContainer = Color(0xFF2F7FB8)

val LightOnBackground = Color(0xFF1A1E1B)         // --text
val LightOnSurface = Color(0xFF1A1E1B)            // --text
val LightOnSurfaceVariant = Color(0xFF6D756F)     // --muted
val LightTextSecondary = Color(0xFF3F4741)        // --text-2
val LightOutline = Color(0xFFD2CBBB)              // --border-strong
val LightOutlineVariant = Color(0xFFE4DFD3)       // --border
val LightError = Color(0xFFD2402F)                // --red
val LightOnError = Color(0xFFFFFFFF)
val LightErrorContainer = Color(0xFFFBE9E7)       // --red-soft
val LightOnErrorContainer = Color(0xFFD2402F)

// Semantic Status & Ready Tone Colors
val StatusReadyDark = Color(0xFF8FCF6A)           // --green
val StatusReadyContainerDark = Color(0x248FCF6A)  // --green-soft (14%)
val StatusWarningDark = Color(0xFFF4C34F)         // --yellow
val StatusWarningContainerDark = Color(0x24F4C34F)// --yellow-soft (14%)
val StatusCriticalDark = Color(0xFFF06A5C)        // --red
val StatusCriticalContainerDark = Color(0x24F06A5C)// --red-soft (14%)
val StatusBlueDark = Color(0xFF6CB4E6)            // --blue
val StatusBlueContainerDark = Color(0x246CB4E6)   // --blue-soft (14%)
val StatusAccentSoftDark = Color(0x24F5A524)      // --accent-soft (14%)

val StatusReadyLight = Color(0xFF3F8F2A)          // --green
val StatusReadyContainerLight = Color(0x1F3F8F2A) // --green-soft (12%)
val StatusWarningLight = Color(0xFFB78300)        // --yellow
val StatusWarningContainerLight = Color(0x1FB78300)// --yellow-soft (12%)
val StatusCriticalLight = Color(0xFFD2402F)       // --red
val StatusCriticalContainerLight = Color(0x1AD2402F)// --red-soft (10%)
val StatusBlueLight = Color(0xFF2F7FB8)           // --blue
val StatusBlueContainerLight = Color(0x1A2F7FB8)  // --blue-soft (10%)
val StatusAccentSoftLight = Color(0x1FD97D06)     // --accent-soft (12%)

// Ready AI Bubble Gradient & Overlays
val ReadyAiGradientStart = Color(0xFFF5A524)
val ReadyAiGradientEnd = Color(0xFFE0661A)
val ReadyAiInk = Color(0xFF1A1203)

val HeroScrimTop = Color(0x550B0E0C)
val HeroScrimBottom = Color(0xF00B0E0C)
val HeroOnImagePrimary = Color(0xFFE8EEE7)
val HeroOnImageMuted = Color(0xFFB9C4BA)
