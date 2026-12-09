package com.shadow.assistant.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Crimson = Color(0xFFB3123A)
val CrimsonSoft = Color(0xFFFF5C7C)
val Indigo = Color(0xFF6C7BFF)
val Charcoal = Color(0xFF14141A)
val InkBlack = Color(0xFF050308)

private val ShadowColors = darkColorScheme(
    primary = CrimsonSoft,
    secondary = Indigo,
    background = InkBlack,
    surface = Color(0xFF16121C),
    onPrimary = Color.White,
    onSecondary = Color.White,
    onBackground = Color.White,
    onSurface = Color.White
)

@Composable
fun ShadowTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ShadowColors, content = content)
}
