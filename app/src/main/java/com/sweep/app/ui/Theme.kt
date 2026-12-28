package com.sweep.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF0E0F13)
val Surface1 = Color(0xFF171920)
val Surface2 = Color(0xFF21242C)
val Line = Color(0xFF2C3039)
val TextHi = Color(0xFFF3F4F6)
val TextLo = Color(0xFF9CA3AF)
val KeepGreen = Color(0xFF22C55E)
val BinRed = Color(0xFFFF4D5E)
val Accent = Color(0xFF8B7BFF)
val Accent2 = Color(0xFFC4BBFF)
val AccentDeep = Color(0xFF5B4BDB)
val Amber = Color(0xFFFFB547)
val Pink = Color(0xFFFF6FB5)
val Sky = Color(0xFF38BDF8)

@Composable
fun SweepTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color.White,
            secondary = Amber,
            background = Bg,
            onBackground = TextHi,
            surface = Surface1,
            onSurface = TextHi,
            surfaceVariant = Surface2,
            onSurfaceVariant = TextLo,
            surfaceContainerHigh = Surface2,
            error = BinRed,
        ),
        content = content,
    )
}
