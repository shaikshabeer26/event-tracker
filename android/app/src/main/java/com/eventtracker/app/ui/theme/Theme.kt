package com.eventtracker.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Light-only design tokens matching DESIGN_SYSTEM.md
object TrackerColors {
    val Background = Color(0xFFF8FAFC)      // Paper white
    val Surface = Color(0xFFFFFFFF)         // Pure white cards
    val SurfaceSubtle = Color(0xFFF1F5F9)   // Soft pills / hovers
    val Border = Color(0xFFE2E8F0)          // Hairline dividers
    val TextPrimary = Color(0xFF0F172A)     // Slate ink
    val TextSecondary = Color(0xFF475569)   // Secondary meta
    val TextMuted = Color(0xFF64748B)       // Captions
    val Primary = Color(0xFF2563EB)         // Crisp indigo/blue accent
    val PrimarySoft = Color(0xFFEFF6FF)
    val Success = Color(0xFF1A7F5A)
    val SuccessSoft = Color(0xFFE6F5EF)
    val Warning = Color(0xFFB45309)
    val WarningSoft = Color(0xFFFEF3E2)
    val Danger = Color(0xFFB42318)
    val DangerSoft = Color(0xFFFDECEC)
}

private val LightColorScheme = lightColorScheme(
    primary = TrackerColors.Primary,
    onPrimary = Color.White,
    primaryContainer = TrackerColors.PrimarySoft,
    onPrimaryContainer = TrackerColors.Primary,
    background = TrackerColors.Background,
    onBackground = TrackerColors.TextPrimary,
    surface = TrackerColors.Surface,
    onSurface = TrackerColors.TextPrimary,
    surfaceVariant = TrackerColors.SurfaceSubtle,
    onSurfaceVariant = TrackerColors.TextSecondary,
    outline = TrackerColors.Border,
    error = TrackerColors.Danger,
    onError = Color.White
)

@Composable
fun EventTrackerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        content = content
    )
}
