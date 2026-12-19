package com.athathin.syncdeck.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.athathin.syncdeck.updates.FollowLook
import com.athathin.syncdeck.updates.Look

/** SyncDeck's colors: the PC app's dark look with its blue, or its light one (Settings › Appearance). */
object Pd {
    val Background get() = Look.pick(Color(0xFF15161C), Color(0xFFF3F4F7))
    val Panel get() = Look.pick(Color(0xFF1D1F28), Color(0xFFFFFFFF))
    val Key get() = Look.pick(Color(0xFF262935), Color(0xFFEBEDF2))
    val Line get() = Look.pick(Color(0xFF353948), Color(0xFFD0D4DE))
    val Text get() = Look.pick(Color(0xFFF2F2F7), Color(0xFF1B1D24))
    val Muted get() = Look.pick(Color(0xFF9A9DB0), Color(0xFF5E6272))
    val Faint get() = Look.pick(Color(0xFF6E7186), Color(0xFF9195A3))
    val Accent = Color(0xFF2F80ED)
    val AccentSoft get() = Look.pick(Color(0xFF4FA3FF), Color(0xFF1F6FD9))
    val Good get() = Look.pick(Color(0xFF3DD68C), Color(0xFF16935A))
    val Warn get() = Look.pick(Color(0xFFF5A524), Color(0xFFB86E00))
    val Bad get() = Look.pick(Color(0xFFFF6B6B), Color(0xFFC9343A))
    val Warm get() = Look.pick(Color(0xFFFFD36E), Color(0xFFB07A00))
    val Gradient = Brush.linearGradient(listOf(Color(0xFF4FA3FF), Color(0xFF1E5FD6)))
}

@Composable
fun SyncDeckTheme(content: @Composable () -> Unit) {
    Look.init(LocalContext.current)   // every activity (share sheet, clipboard) gets the chosen look
    FollowLook()
    val scheme = if (Look.dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = scheme.copy(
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
            // messages at the bottom (snackbars) in the app's own colors, not Android's
            inverseSurface = Pd.Key,
            inverseOnSurface = Pd.Text,
            inversePrimary = Pd.Accent,
            outline = Pd.Line,
            outlineVariant = Pd.Line,
            error = Pd.Bad,
        ),
        content = content,
    )
}
