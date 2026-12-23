package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Every surface role is set: the ones left out fall back to Material's lavender
private val LightColorScheme = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE7FE),
    onPrimaryContainer = Color(0xFF14306E),
    secondary = Blue,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCE7FE),
    onSecondaryContainer = Color(0xFF14306E),
    tertiary = Blue,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFDCE7FE),
    onTertiaryContainer = Color(0xFF14306E),
    background = Color(0xFFF4F6FA),
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFE6EAF2),
    onSurfaceVariant = Color(0xFF4A5468),
    surfaceTint = Blue,
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFD9DFEA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F6FA),
    surfaceContainer = Color(0xFFECEFF5),
    surfaceContainerHigh = Color(0xFFE6EAF2),
    surfaceContainerHighest = Color(0xFFDFE4EE),
    outline = Color(0xFF747E92),
    outlineVariant = Color(0xFFD0D7E3),
    inverseSurface = Ink,
    inverseOnSurface = Color.White,
    inversePrimary = BlueOnDark
)

private val DarkColorScheme = darkColorScheme(
    primary = BlueOnDark,
    onPrimary = Color(0xFF06245C),
    primaryContainer = Color(0xFF24407C),
    onPrimaryContainer = Color(0xFFDCE7FE),
    secondary = BlueOnDark,
    onSecondary = Color(0xFF06245C),
    secondaryContainer = Color(0xFF24407C),
    onSecondaryContainer = Color(0xFFDCE7FE),
    tertiary = BlueOnDark,
    onTertiary = Color(0xFF06245C),
    tertiaryContainer = Color(0xFF24407C),
    onTertiaryContainer = Color(0xFFDCE7FE),
    background = Color(0xFF13172B),
    onBackground = Color(0xFFF1F4FA),
    surface = Color(0xFF1C2139),
    onSurface = Color(0xFFF1F4FA),
    surfaceVariant = Color(0xFF2B3252),
    onSurfaceVariant = Color(0xFFB4BDD2),
    surfaceTint = BlueOnDark,
    surfaceBright = Color(0xFF323A5E),
    surfaceDim = Color(0xFF13172B),
    surfaceContainerLowest = Color(0xFF0E1122),
    surfaceContainerLow = Color(0xFF171B31),
    surfaceContainer = Color(0xFF1A1F36),
    surfaceContainerHigh = Color(0xFF232946),
    surfaceContainerHighest = Color(0xFF2B3252),
    outline = Color(0xFF8893AC),
    outlineVariant = Color(0xFF3A4265),
    inverseSurface = Color(0xFFF1F4FA),
    inverseOnSurface = Ink,
    inversePrimary = Blue
)

/** A fixed palette, so the app looks the same on every phone. */
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = Typography,
        content = content
    )
}
