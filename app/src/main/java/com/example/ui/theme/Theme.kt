package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.example.data.InterfaceAppearance

internal val LocalInterfaceAppearance = staticCompositionLocalOf { InterfaceAppearance() }

@Composable
fun MyApplicationTheme(
    appearance: InterfaceAppearance = InterfaceAppearance(),
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = remember(appearance.palette, appearance.warmth, appearance.hue, darkTheme) {
        interfaceColorScheme(appearance, darkTheme)
    }
    CompositionLocalProvider(LocalInterfaceAppearance provides appearance) {
        MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
    }
}
