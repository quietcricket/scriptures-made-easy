package com.fojing.reader.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Paper = Color(0xFFF7F5F0)
private val Ink = Color(0xFF23201B)
private val Accent = Color(0xFFB5854B)
private val Muted = Color(0xFF8A7F6D)

private val FojingColors = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    onSurfaceVariant = Muted,
)

@Composable
fun FojingTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FojingColors, content = content)
}
