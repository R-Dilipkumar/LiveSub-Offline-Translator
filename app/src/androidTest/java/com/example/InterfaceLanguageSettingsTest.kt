package com.example

import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.i18n.UiLanguage
import com.example.i18n.UiLocale
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InterfaceLanguageSettingsTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(EmulatorOnly()).around(compose)

    private lateinit var originalLanguage: UiLanguage

    @Before
    fun rememberLocale() {
        compose.activityRule.scenario.onActivity { originalLanguage = UiLocale.get(it) }
    }

    @After
    fun restoreLocale() {
        compose.activityRule.scenario.onActivity { UiLocale.set(it, originalLanguage) }
    }

    @Test
    fun canSwitchToRussianAndBackFromSettings() {
        compose.onNodeWithTag("tab_settings").performClick()
        compose.onNodeWithTag("chip_interface_language_RUSSIAN").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithText("Язык приложения").fetchSemanticsNode() }.isSuccess
        }

        compose.onNodeWithTag("app_version").performScrollTo()
            .assertTextEquals("Версия ${BuildConfig.VERSION_NAME}")

        compose.onNodeWithTag("chip_interface_language_ENGLISH").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            runCatching { compose.onNodeWithText("App language").fetchSemanticsNode() }.isSuccess
        }
        compose.onNodeWithTag("app_version").performScrollTo()
            .assertTextEquals("Version ${BuildConfig.VERSION_NAME}")
    }
}
