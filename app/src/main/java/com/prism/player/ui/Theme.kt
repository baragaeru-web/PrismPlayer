package com.prism.player.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFFFF4FA3)
val Accent2 = Color(0xFF7C5CFF)
val Bg = Color(0xFF0B0B12)
val Surface1 = Color(0xFF15141F)
val Surface2 = Color(0xFF1E1C2B)

private val scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    secondary = Accent2,
    onSecondary = Color.White,
    background = Bg,
    onBackground = Color(0xFFECEAF5),
    surface = Surface1,
    onSurface = Color(0xFFECEAF5),
    surfaceVariant = Surface2,
    onSurfaceVariant = Color(0xFFB4B0C8),
    surfaceContainer = Surface1,
    surfaceContainerHigh = Surface2,
    secondaryContainer = Color(0xFF3A2550),
    onSecondaryContainer = Color.White,
)

@Composable
fun PrismTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

fun formatTime(ms: Long): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** 曲名から決まる色(ジャケットが無いときのアイコン色) */
fun colorFor(key: String): Color {
    val hue = ((key.hashCode() and 0x7FFFFFFF) % 360).toFloat()
    return Color.hsv(hue, 0.55f, 0.75f)
}
