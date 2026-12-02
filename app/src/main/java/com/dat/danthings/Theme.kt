package com.dat.danthings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Dan {
    val BgTop = Color(0xFF0B0C07)
    val Bg = Color(0xFF12130C)
    val BgBottom = Color(0xFF1B1E0E)
    val Surface = Color(0xFF1C1D15)
    val Surface2 = Color(0xFF282A1E)
    val Lime = Color(0xFFD1E56C)
    val OnLime = Color(0xFF1F2600)
    val Text = Color(0xFFF2F3EA)
    val Muted = Color(0xFF9C9E8D)
    val Warn = Color(0xFFFF9E80)
}

@Composable
fun DanTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Dan.Lime,
            onPrimary = Dan.OnLime,
            background = Dan.Bg,
            onBackground = Dan.Text,
            surface = Dan.Surface,
            onSurface = Dan.Text,
            surfaceVariant = Dan.Surface2,
            onSurfaceVariant = Dan.Muted,
            error = Dan.Warn
        ),
        content = content
    )
}
