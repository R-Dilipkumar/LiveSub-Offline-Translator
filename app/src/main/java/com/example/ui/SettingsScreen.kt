package com.example.ui

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.asr.RecognitionMode
import com.example.audio.NoiseReduction
import com.example.data.AppSettings
import com.example.data.SettingKeys
import com.example.i18n.UiLanguage
import com.example.i18n.UiLocale
import com.example.i18n.uiText
import com.example.overlay.MAX_FONT_SP
import com.example.overlay.MAX_OVERLAY_LINES
import com.example.overlay.MIN_FONT_SP
import com.example.overlay.OVERLAY_BACKGROUND_OPACITY_RANGE
import com.example.overlay.ROLL_UP_HISTORY_CHOICES
import com.example.overlay.SubtitleAlignment
import com.example.service.NotificationHelper
import com.example.service.paceOf
import com.example.translate.TranslationPace
import kotlin.math.abs
import kotlin.math.round

/**
 * Settings tab. The main page only has what a user needs to read subtitles comfortably.
 * Everything that changes how audio is recognized lives under Developer settings, with its own
 * reset, so a normal user cannot accidentally break transcription.
 */
@Composable
fun SettingsScreen(
    viewModel: AudioTranslatorViewModel,
    // Opens the Models tab (the "Get it" button when the chosen latency's model is missing)
    onOpenModels: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var showDeveloper by rememberSaveable { mutableStateOf(false) }
    if (showDeveloper) {
        BackHandler { showDeveloper = false }
        DeveloperSettings(viewModel = viewModel, onBack = { showDeveloper = false }, modifier = modifier)
    } else {
        UserSettings(viewModel = viewModel, onOpenDeveloper = { showDeveloper = true }, onOpenModels = onOpenModels, modifier = modifier)
    }
}

@Composable
private fun UserSettings(
    viewModel: AudioTranslatorViewModel,
    onOpenDeveloper: () -> Unit,
    onOpenModels: (() -> Unit)?,
    modifier: Modifier
) {
    val settings by viewModel.appSettings.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_screen_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ListeningSettings(settings, viewModel, onOpenModels)

        SubtitleSettings(settings, viewModel)

        DeveloperSettingsLink(onOpenDeveloper)

        InterfaceSettings()

        ResetButton(
            text = uiText(R.string.reset_settings),
            question = uiText(R.string.reset_settings_question),
            detail = uiText(R.string.reset_settings_detail),
            tag = "reset_settings_button"
        ) {
            viewModel.resetUserSettings()
        }

        Text(
            uiText(R.string.app_version, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("app_version")
        )

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun ListeningSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel, onOpenModels: (() -> Unit)?) {
    SettingsGroup(uiText(R.string.settings_listening)) {
        val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
        val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
        val ready by viewModel.readyModelIds.collectAsStateWithLifecycle()
        val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
        val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
        val noiseRemovalNote by viewModel.noiseRemovalNote.collectAsStateWithLifecycle()
        LatencyPreference(
            mode = mode.takeIf { voskId == null },
            modelName = modelName,
            isModelInstalled = voskId != null || model.id in ready,
            onSelect = { viewModel.setRecognitionMode(it) },
            onOpenModels = onOpenModels,
            modifier = Modifier.padding(bottom = 10.dp)
        )

        ChoiceSetting(
            title = uiText(R.string.noise_removal),
            subtitle = uiText(R.string.noise_removal_text) + noiseRemovalNote?.let { uiText(it) }.orEmpty(),
            options = NoiseReduction.entries.map { it.code to uiText(it.labelRes) },
            selected = NoiseReduction.fromCode(settings.noiseReduction).code,
            tagPrefix = "chip_noise_reduction_"
        ) { viewModel.changeSetting(SettingKeys.NOISE_REDUCTION, it) }
    }
}

@Composable
private fun SubtitleSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    SettingsGroup(uiText(R.string.subtitles)) {
        PaceSetting(settings, viewModel)

        SliderSetting(
            title = uiText(R.string.text_size),
            value = settings.fontSizeSp,
            valueText = { "${it.toInt()}" },
            range = MIN_FONT_SP..MAX_FONT_SP,
            steps = (MAX_FONT_SP - MIN_FONT_SP).toInt() - 1,
            tag = "slider_font_size"
        ) { viewModel.changeSetting(SettingKeys.FONT_SIZE, it) }

        SliderSetting(
            title = uiText(R.string.lines_shown),
            value = settings.maxDisplayLines.toFloat(),
            valueText = { "${round(it).toInt()}" },
            range = 1f..MAX_OVERLAY_LINES.toFloat(),
            steps = MAX_OVERLAY_LINES - 2,
            tag = "slider_max_lines",
            subtitle = uiText(R.string.lines_shown_text)
        ) { viewModel.changeSetting(SettingKeys.MAX_LINES, round(it).toInt()) }

        SwitchSetting(
            title = uiText(R.string.window_grows),
            subtitle = uiText(R.string.window_grows_text),
            checked = settings.isWindowGrowing,
            tag = "toggle_window_grows"
        ) { viewModel.changeSetting(SettingKeys.WINDOW_GROWS, it) }

        SubtitleStyleSettings(settings, viewModel)

        SliderSetting(
            title = uiText(R.string.background),
            subtitle = uiText(R.string.background_text),
            value = settings.overlayOpacity,
            valueText = { "${(it * 100).toInt()}%" },
            range = OVERLAY_BACKGROUND_OPACITY_RANGE,
            tag = "slider_overlay_opacity"
        ) { viewModel.changeSetting(SettingKeys.OPACITY, it) }

        SwitchSetting(
            title = uiText(R.string.float_on_start),
            subtitle = uiText(R.string.float_on_start_text),
            checked = settings.isAutoOverlayEnabled,
            tag = "toggle_auto_overlay"
        ) { viewModel.changeSetting(SettingKeys.AUTO_OVERLAY, it) }

        SwitchSetting(
            title = uiText(R.string.show_original),
            subtitle = uiText(R.string.show_original_text),
            checked = settings.showOriginalSpeech,
            tag = "toggle_show_original"
        ) { viewModel.changeSetting(SettingKeys.SHOW_ORIGINAL, it) }
    }
}

@Composable
private fun PaceSetting(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val pace = paceOf(settings, isWordByWord = voskId != null || mode == RecognitionMode.SPEED)
    ChoiceSetting(
        title = uiText(R.string.translation_pace),
        subtitle = uiText(if (pace == TranslationPace.SMOOTH) R.string.pace_smooth_text else R.string.pace_fast_text),
        options = listOf(TranslationPace.SMOOTH to uiText(R.string.pace_smooth), TranslationPace.FAST to uiText(R.string.pace_fast)),
        selected = pace,
        tagPrefix = "chip_pace_"
    ) { viewModel.changeSetting(SettingKeys.TRANSLATION_PACE, it.code) }
}

@Composable
private fun SubtitleStyleSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    ChoiceSetting(
        title = uiText(R.string.scroll_back_limit),
        subtitle = uiText(R.string.scroll_back_limit_text),
        options = ROLL_UP_HISTORY_CHOICES.map { it to "$it" },
        selected = settings.rollUpHistory,
        tagPrefix = "chip_roll_up_history_"
    ) { viewModel.changeSetting(SettingKeys.ROLL_UP_HISTORY, it) }

    ChoiceSetting(
        title = uiText(R.string.subtitle_style),
        subtitle = when (settings.subtitleStyle) {
            0 -> uiText(R.string.style_movie_text)
            2 -> uiText(R.string.style_live_text)
            else -> uiText(R.string.style_roll_up_text)
        },
        options = listOf(1 to uiText(R.string.style_roll_up), 0 to uiText(R.string.style_movie), 2 to uiText(R.string.style_live)),
        selected = settings.subtitleStyle,
        tagPrefix = "chip_subtitle_style_"
    ) { viewModel.changeSetting(SettingKeys.SUBTITLE_STYLE, it) }

    ChoiceSetting(
        title = uiText(R.string.text_position),
        subtitle = uiText(R.string.text_position_text),
        options = SubtitleAlignment.entries.map { it.code to uiText(it.labelRes) },
        selected = settings.subtitleAlignment,
        tagPrefix = "chip_subtitle_alignment_"
    ) { viewModel.changeSetting(SettingKeys.SUBTITLE_ALIGNMENT, it) }

    ChoiceSetting(
        title = uiText(R.string.keep_on_screen_title),
        options = listOf(2f to uiText(R.string.seconds_2), 4f to uiText(R.string.seconds_4), 7f to uiText(R.string.seconds_7), 0f to uiText(R.string.until_next)),
        selected = LINGER_CHOICES.minByOrNull { abs(it - settings.subtitleLingerTimeSeconds) } ?: 4f,
        tagPrefix = "chip_linger_"
    ) { viewModel.changeSetting(SettingKeys.LINGER_TIME, it) }
}

@Composable
private fun DeveloperSettingsLink(onOpenDeveloper: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpenDeveloper)
            .testTag("open_developer_settings")
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(uiText(R.string.developer_settings), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    uiText(R.string.developer_settings_text),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
    }
}

@Composable
private fun InterfaceSettings() {
    val context = LocalContext.current
    val current = UiLocale.get(context)
    SettingsGroup(uiText(R.string.interface_group)) {
        ChoiceSetting(
            title = uiText(R.string.interface_language),
            subtitle = uiText(R.string.interface_language_text),
            // Each language in its own words, so it can be found again after a wrong tap
            options = listOf(
                UiLanguage.SYSTEM to uiText(R.string.interface_language_system),
                UiLanguage.ENGLISH to "English",
                UiLanguage.RUSSIAN to "Русский"
            ),
            selected = current,
            tagPrefix = "chip_interface_language_"
        ) { language ->
            if (language != current) {
                UiLocale.set(context, language)
                NotificationHelper.createNotificationChannels(context)
                // Newer versions recreate the screen by themselves
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) (context as? Activity)?.recreate()
            }
        }
    }
}

private val LINGER_CHOICES = listOf(2f, 4f, 7f, 0f)
