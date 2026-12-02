package com.osintgram.webcam.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.CompositionLocalProvider
import com.osintgram.webcam.core.Prefs

/** Dark by default; the theme, accent and text size all come from Settings. */
@Composable
fun WebcamTheme(content: @Composable () -> Unit) {
    val app by Prefs.app.collectAsState()
    val dark = when (app.theme) {
        "light" -> false
        "dark" -> true
        else -> isSystemInDarkTheme()
    }
    val accent = Color(app.accent)
    val scheme = if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color(0xFF04222F),
            primaryContainer = accent.copy(alpha = 0.18f),
            onPrimaryContainer = accent,
            secondary = accent,
            background = Color(0xFF0B0D12),
            onBackground = Color(0xFFE8EDF6),
            surface = Color(0xFF151922),
            onSurface = Color(0xFFE8EDF6),
            surfaceVariant = Color(0xFF1D2430),
            onSurfaceVariant = Color(0xFF93A0B5),
            outline = Color(0xFF2A3240),
            error = Color(0xFFF87171),
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            background = Color(0xFFF6F8FB),
            onBackground = Color(0xFF12161D),
            surface = Color.White,
            onSurface = Color(0xFF12161D),
            surfaceVariant = Color(0xFFE6EBF2),
            onSurfaceVariant = Color(0xFF4A5566),
            outline = Color(0xFFC3CCD9),
        )
    }

    val base = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = base.density,
            fontScale = base.fontScale * app.textScale.coerceIn(0.8f, 1.4f),
        ),
    ) {
        MaterialTheme(colorScheme = scheme, typography = Typography(), content = content)
    }
}
