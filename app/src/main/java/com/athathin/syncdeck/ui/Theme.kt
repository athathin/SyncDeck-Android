package com.athathin.syncdeck.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/** SyncDeck's colors: the same dark look as the PC app, with its blue. */
object Pd {
    val Background = Color(0xFF15161C)
    val Panel = Color(0xFF1D1F28)
    val Key = Color(0xFF262935)
    val Line = Color(0xFF353948)
    val Text = Color(0xFFF2F2F7)
    val Muted = Color(0xFF9A9DB0)
    val Faint = Color(0xFF6E7186)
    val Accent = Color(0xFF2F80ED)
    val AccentSoft = Color(0xFF4FA3FF)
    val Good = Color(0xFF3DD68C)
    val Warn = Color(0xFFF5A524)
    val Bad = Color(0xFFFF6B6B)
    val Warm = Color(0xFFFFD36E)
    val Gradient = Brush.linearGradient(listOf(Color(0xFF4FA3FF), Color(0xFF1E5FD6)))
}

@Composable
fun SyncDeckTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pd.Accent,
            onPrimary = Color.White,
            primaryContainer = Pd.Accent,
            onPrimaryContainer = Color.White,
            secondaryContainer = Pd.Accent.copy(alpha = 0.28f),
            onSecondaryContainer = Pd.Text,
            background = Pd.Background,
            onBackground = Pd.Text,
            surface = Pd.Background,
            onSurface = Pd.Text,
            surfaceVariant = Pd.Key,
            onSurfaceVariant = Pd.Muted,
            surfaceContainer = Pd.Panel,
            surfaceContainerHigh = Pd.Panel,
            surfaceContainerHighest = Pd.Key,
            surfaceContainerLow = Pd.Panel,
            outline = Pd.Line,
            outlineVariant = Pd.Line,
            error = Pd.Bad,
        ),
        content = content,
    )
}
