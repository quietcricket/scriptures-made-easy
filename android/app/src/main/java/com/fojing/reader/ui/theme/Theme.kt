package com.fojing.reader.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Accent and muted text are both at least 4.5:1 against the page and the cards.
private val Paper = Color.White
private val Ink = Color(0xFF161413)
private val Wash = Color(0xFFF4F2F1)

/** The cinnabar panel on the opening screen, always under white text. */
val Cinnabar = Color(0xFFB92817)
val CinnabarNight = Color(0xFF8C1F12)

private val LightColors = lightColorScheme(
    primary = Color(0xFFC02A18),
    onPrimary = Color.White,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    onSurfaceVariant = Color(0xFF5A5552),
    // Cards and sheets default to Material's tinted containers without these.
    surfaceContainerHighest = Wash,
    surfaceContainerHigh = Paper,
    surfaceContainerLow = Paper,
    secondaryContainer = Color(0xFFF6DBD6),
    onSecondaryContainer = Ink,
    outlineVariant = Color(0xFFDEDAD8),
)

private val Night = Color(0xFF121212)
private val NightCard = Color(0xFF1E1C1B)
private val NightInk = Color(0xFFECE9E6)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF7A62),
    onPrimary = Night,
    background = Night,
    onBackground = NightInk,
    surface = NightCard,
    onSurface = NightInk,
    onSurfaceVariant = Color(0xFFA8A29D),
    surfaceContainerHighest = NightCard,
    surfaceContainerHigh = NightCard,
    surfaceContainerLow = Night,
    secondaryContainer = Color(0xFF4A231C),
    onSecondaryContainer = NightInk,
    outlineVariant = Color(0xFF353130),
)

@Composable
fun FojingTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}
