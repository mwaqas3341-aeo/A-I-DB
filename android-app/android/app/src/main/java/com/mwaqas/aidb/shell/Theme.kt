package com.mwaqas.aidb.shell

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Palette from the project plan, section 6.1: deep navy, professional orange, restrained green. */
object AidbColors {
    val Navy = Color(0xFF14213D)
    val NavyDark = Color(0xFF0B1426)
    val Orange = Color(0xFFF97316)
    val Green = Color(0xFF2E9E6B)
    val Page = Color(0xFFF4F5F7)
    val Card = Color(0xFFFFFFFF)
    val Line = Color(0xFFD5D9E0)
    val Ink = Color(0xFF1B1F27)
    val InkSoft = Color(0xFF5B6472)
}

private val LightColors = lightColorScheme(
    primary = AidbColors.Navy,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE3F2),
    onPrimaryContainer = AidbColors.Navy,
    secondary = AidbColors.Orange,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE6D3),
    onSecondaryContainer = Color(0xFF7A2E00),
    tertiary = AidbColors.Green,
    onTertiary = Color.White,
    background = AidbColors.Page,
    onBackground = AidbColors.Ink,
    surface = AidbColors.Card,
    onSurface = AidbColors.Ink,
    surfaceVariant = Color(0xFFE7E9EE),
    onSurfaceVariant = AidbColors.InkSoft,
    outline = AidbColors.Line,
)

// Prepared for later (plan 6.4); not switched on yet.
private val DarkColors = darkColorScheme(
    primary = Color(0xFFAFC2F0),
    onPrimary = AidbColors.NavyDark,
    secondary = AidbColors.Orange,
    tertiary = Color(0xFF5CC79A),
    background = Color(0xFF10151F),
    surface = Color(0xFF171D2A),
)

@Composable
fun AidbTheme(darkTheme: Boolean = false, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography(),   // Roboto (system default) per plan 6.2
        content = content,
    )
}
