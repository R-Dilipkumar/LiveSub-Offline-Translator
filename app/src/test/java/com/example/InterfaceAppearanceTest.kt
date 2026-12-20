package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppearanceRepository
import com.example.data.InterfaceAppearance
import com.example.data.InterfacePalette
import com.example.data.SettingsRepository
import com.example.ui.theme.interfaceColorScheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class InterfaceAppearanceTest {

    @Test
    fun presetAndAdjustmentsPersistWithoutTouchingSubtitleSettings() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val subtitleSettings = SettingsRepository(context)
        val before = subtitleSettings.settingsFlow.first()
        val repo = AppearanceRepository(context)
        repo.reset()
        assertEquals(InterfaceAppearance(), repo.appearance.first())

        repo.selectPalette(InterfacePalette.SAGE)
        repo.setWarmth(8)
        repo.setHue(-6)
        repo.setCompact(true)
        assertEquals(
            InterfaceAppearance(InterfacePalette.SAGE, warmth = 8, hue = -6, compact = true),
            AppearanceRepository(context).appearance.first()
        )
        repo.selectPalette(InterfacePalette.SLATE)
        assertEquals(InterfaceAppearance(InterfacePalette.SLATE, compact = true), repo.appearance.first())
        repo.reset()
        assertEquals(InterfaceAppearance(), repo.appearance.first())
        assertEquals(before, subtitleSettings.settingsFlow.first())
    }

    @Test
    fun warmthAndHueChangeDifferentPartsOfThePalette() {
        for (dark in listOf(false, true)) {
            val base = interfaceColorScheme(InterfaceAppearance(), dark)
            val warm = interfaceColorScheme(InterfaceAppearance(warmth = 10), dark)
            val shifted = interfaceColorScheme(InterfaceAppearance(hue = 10), dark)
            assertNotEquals(base.background, warm.background)
            assertEquals(base.primary, warm.primary)
            assertNotEquals(base.primary, shifted.primary)
            assertEquals(base.background, shifted.background)
        }
    }

    @Test
    fun primaryAndNeutralTextPassFourPointFiveToOneContrast() {
        for (palette in InterfacePalette.entries) {
            for (dark in listOf(false, true)) {
                for (warmth in -10..10) {
                    for (hue in -10..10) {
                        val scheme = interfaceColorScheme(InterfaceAppearance(palette, warmth, hue), dark)
                        listOf(
                            scheme.onPrimary to scheme.primary,
                            scheme.onPrimaryContainer to scheme.primaryContainer,
                            scheme.onBackground to scheme.background,
                            scheme.onSurface to scheme.surface,
                            scheme.onSurfaceVariant to scheme.surfaceVariant
                        ).forEach { (text, background) ->
                            assertTrue("$palette dark=$dark warmth=$warmth hue=$hue", contrast(text, background) >= 4.5f)
                        }
                    }
                }
            }
        }
    }

    private fun contrast(a: Color, b: Color): Float {
        val first = a.luminance()
        val second = b.luminance()
        return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
    }
}
