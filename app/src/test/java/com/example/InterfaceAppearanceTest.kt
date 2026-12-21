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
        repo.selectPalette(InterfacePalette.ORIGINAL)
        assertEquals(InterfaceAppearance(InterfacePalette.ORIGINAL, compact = true), repo.appearance.first())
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
        // The exact upstream colors are intentionally not adjusted by the fork's contrast policy.
        for (palette in InterfacePalette.entries.filter { it.allowsTuning }) {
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

    @Test
    fun originalPreservesUpstreamSwatchesInBothModes() {
        val appearance = InterfaceAppearance(InterfacePalette.ORIGINAL, warmth = 10, hue = -10)
        val light = interfaceColorScheme(appearance, dark = false)
        val dark = interfaceColorScheme(appearance, dark = true)
        assertEquals(Color(0xFF2563EB), light.primary)
        assertEquals(Color(0xFF4F46E5), light.secondary)
        assertEquals(Color(0xFF0284C7), light.tertiary)
        assertEquals(Color(0xFFF8FAFC), light.background)
        assertEquals(Color(0xFFE2E8F0), light.surfaceVariant)
        assertEquals(Color(0xFF60A5FA), dark.primary)
        assertEquals(Color(0xFF818CF8), dark.secondary)
        assertEquals(Color(0xFF38BDF8), dark.tertiary)
        assertEquals(Color(0xFF0F172A), dark.background)
        assertEquals(Color(0xFF334155), dark.surfaceVariant)
    }

    private fun contrast(a: Color, b: Color): Float {
        val first = a.luminance()
        val second = b.luminance()
        return (maxOf(first, second) + 0.05f) / (minOf(first, second) + 0.05f)
    }
}
