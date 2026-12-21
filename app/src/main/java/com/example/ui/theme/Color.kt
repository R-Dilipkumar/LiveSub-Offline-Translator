package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import com.example.data.InterfaceAppearance
import com.example.data.InterfacePalette
import kotlin.math.abs

private fun wrapHue(hue: Float): Float = (hue % 360f + 360f) % 360f

internal fun interfaceColorScheme(appearance: InterfaceAppearance, dark: Boolean): ColorScheme {
    if (appearance.palette == InterfacePalette.ORIGINAL) return originalColorScheme(dark)
    val warmth = appearance.warmth.coerceIn(-10, 10) / 10f
    val accentHue = wrapHue(appearance.palette.accentHue + appearance.hue.coerceIn(-10, 10) * 4f)
    val baseHue = appearance.palette.neutralHue
    val targetHue = if (warmth >= 0f) 38f else 218f
    val delta = wrapHue(targetHue - baseHue + 180f) - 180f
    val neutralHue = wrapHue(baseHue + delta * abs(warmth))
    val neutralSaturation = 0.10f + 0.10f * abs(warmth)
    fun neutral(lightness: Float) = Color.hsl(neutralHue, neutralSaturation, lightness)
    fun accent(s: Float, l: Float) = Color.hsl(accentHue, s, l)
    val primary = if (dark) accent(.33f, .74f) else accent(.43f, .32f)
    val onPrimary = if (dark) accent(.18f, .10f) else Color.White
    val primaryContainer = if (dark) accent(.21f, .26f) else accent(.30f, .88f)
    val onPrimaryContainer = if (dark) accent(.14f, .92f) else accent(.26f, .17f)
    val background = neutral(if (dark) .105f else .965f)
    val surface = neutral(if (dark) .135f else .990f)
    val onSurface = neutral(if (dark) .94f else .13f)
    val onSurfaceVariant = neutral(if (dark) .75f else .35f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = onPrimary,
        primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
        secondary = primary, onSecondary = onPrimary,
        secondaryContainer = primaryContainer, onSecondaryContainer = onPrimaryContainer,
        tertiary = primary, onTertiary = onPrimary,
        tertiaryContainer = primaryContainer, onTertiaryContainer = onPrimaryContainer,
        background = background, onBackground = onSurface,
        surface = surface, onSurface = onSurface,
        surfaceVariant = neutral(if (dark) .24f else .885f),
        onSurfaceVariant = onSurfaceVariant,
        surfaceTint = primary,
        outline = neutral(if (dark) .55f else .46f),
        outlineVariant = neutral(if (dark) .30f else .80f),
        inverseSurface = neutral(if (dark) .92f else .17f),
        inverseOnSurface = neutral(if (dark) .14f else .94f),
        inversePrimary = if (dark) accent(.43f, .32f) else accent(.33f, .74f),
        surfaceBright = neutral(if (dark) .24f else .99f),
        surfaceDim = neutral(if (dark) .105f else .86f),
        surfaceContainerLowest = neutral(if (dark) .075f else 1f),
        surfaceContainerLow = neutral(if (dark) .135f else .97f),
        surfaceContainer = neutral(if (dark) .17f else .94f),
        surfaceContainerHigh = neutral(if (dark) .20f else .91f),
        surfaceContainerHighest = neutral(if (dark) .24f else .88f)
    )
}
