package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppSettings
import com.example.data.SettingKeys
import com.example.i18n.uiText
import java.util.Locale

private val defaults = AppSettings()

private fun format1(value: Float) = String.format(Locale.US, "%.1f", value)

/** What changes how audio is recognized. Used from the next Start. */
@Composable
fun DeveloperSettings(
    viewModel: AudioTranslatorViewModel,
    onBack: () -> Unit,
    modifier: Modifier
) {
    val settings by viewModel.appSettings.collectAsStateWithLifecycle()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("developer_settings_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        DeveloperHeader(onBack)
        AudioSettings(settings, viewModel)

        RecognitionSettings(settings, viewModel)

        InstantLatencySettings(settings, viewModel)

        SubtitleTextSettings(settings, viewModel)

        ResetButton(
            text = uiText(R.string.reset_developer),
            question = uiText(R.string.reset_developer_question),
            detail = uiText(R.string.reset_developer_detail),
            tag = "reset_developer_settings_button"
        ) {
            viewModel.resetDeveloperSettings()
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun DeveloperHeader(onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.testTag("developer_settings_back")) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = uiText(R.string.back))
        }
        Column {
            Text(uiText(R.string.developer_settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                uiText(R.string.applies_next_start),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AudioSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    SettingsGroup(uiText(R.string.dev_audio)) {
        SwitchSetting(
            title = uiText(R.string.quiet_boost),
            subtitle = uiText(R.string.quiet_boost_text),
            checked = settings.isQuietVoiceBoostEnabled,
            tag = "toggle_quiet_boost"
        ) { viewModel.changeSetting(SettingKeys.QUIET_BOOST, it) }

        SwitchSetting(
            title = uiText(R.string.low_rumble),
            subtitle = uiText(R.string.low_rumble_text),
            checked = settings.isVoiceIsolationEnabled,
            tag = "toggle_voice_isolation"
        ) { viewModel.changeSetting(SettingKeys.VOICE_ISOLATION, it) }

        SliderSetting(
            title = uiText(R.string.noise_gate),
            subtitle = uiText(R.string.noise_gate_text),
            value = settings.noiseGateThreshold,
            valueText = { if (it < 0.001f) uiText(R.string.off) else "${(it * 1000).toInt()}" },
            range = 0f..0.05f,
            tag = "slider_noise_gate"
        ) { viewModel.changeSetting(SettingKeys.NOISE_GATE, if (it < 0.001f) 0f else it) }
    }
}

@Composable
private fun RecognitionSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    SettingsGroup(uiText(R.string.dev_recognition)) {
        SwitchSetting(
            title = uiText(R.string.whole_sentences),
            subtitle = uiText(R.string.whole_sentences_text),
            checked = settings.isSentenceJoiningEnabled,
            tag = "toggle_sentence_joining"
        ) { viewModel.changeSetting(SettingKeys.SENTENCE_JOINING, it) }

        SwitchSetting(
            title = uiText(R.string.noise_text_filter),
            subtitle = uiText(R.string.noise_text_filter_text),
            checked = settings.isNoiseTextFilterEnabled,
            tag = "toggle_noise_text_filter"
        ) { viewModel.changeSetting(SettingKeys.NOISE_TEXT_FILTER, it) }

        SliderSetting(
            title = uiText(R.string.auto_detect_certainty),
            subtitle = uiText(R.string.auto_detect_certainty_text, (defaults.languageIdConfidence * 100).toInt()),
            value = settings.languageIdConfidence,
            valueText = { "${(it * 100).toInt()}%" },
            range = 0.3f..0.9f,
            steps = 11,
            tag = "slider_lang_confidence"
        ) { viewModel.changeSetting(SettingKeys.LANG_CONFIDENCE, it) }

        SwitchSetting(
            title = uiText(R.string.save_audio),
            subtitle = uiText(R.string.save_audio_text),
            checked = settings.isDebugAudioRecordingEnabled,
            tag = "toggle_debug_record"
        ) { viewModel.changeSetting(SettingKeys.DEBUG_RECORD, it) }
    }
}

@Composable
private fun InstantLatencySettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    SettingsGroup(uiText(R.string.dev_instant)) {
        Text(
            uiText(R.string.dev_instant_text),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SliderSetting(
            title = uiText(R.string.pause_length),
            subtitle = uiText(R.string.pause_length_text, format1(defaults.silenceEndpointDelay)),
            value = settings.silenceEndpointDelay,
            valueText = { uiText(R.string.seconds_value, format1(it)) },
            range = 0.5f..2.5f,
            steps = 19,
            tag = "slider_endpoint_delay"
        ) { viewModel.changeSetting(SettingKeys.ENDPOINT_DELAY, it) }

        SliderSetting(
            title = uiText(R.string.no_speech_restart),
            subtitle = uiText(R.string.no_speech_restart_text, format1(defaults.noSpeechRestartDelay)),
            value = settings.noSpeechRestartDelay,
            valueText = { uiText(R.string.seconds_value, format1(it)) },
            range = 0.5f..3f,
            steps = 24,
            tag = "slider_no_speech_restart"
        ) { viewModel.changeSetting(SettingKeys.NO_SPEECH_RESTART, it) }

        SentenceLengthSettings(settings, viewModel)
    }
}

@Composable
private fun SentenceLengthSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    SliderSetting(
        title = uiText(R.string.shortest_sentence),
        subtitle = uiText(R.string.shortest_sentence_text),
        value = settings.minSentenceLength,
        valueText = { if (it < 0.05f) uiText(R.string.off) else uiText(R.string.seconds_value, format1(it)) },
        range = 0f..3f,
        steps = 29,
        tag = "slider_min_sentence"
    ) { viewModel.changeSetting(SettingKeys.MIN_SENTENCE, it) }

    ChoiceSetting(
        title = uiText(R.string.one_character),
        subtitle = uiText(R.string.one_character_text),
        options = listOf(0 to uiText(R.string.one_character_join), 1 to uiText(R.string.one_character_drop), 2 to uiText(R.string.one_character_keep)),
        selected = settings.singleCharacterMode,
        tagPrefix = "chip_single_char_"
    ) { viewModel.changeSetting(SettingKeys.SINGLE_CHAR_MODE, it) }

    SliderSetting(
        title = uiText(R.string.longest_sentence),
        subtitle = uiText(R.string.longest_sentence_text, defaults.maxUtteranceWindow.toInt()),
        value = settings.maxUtteranceWindow,
        valueText = { uiText(R.string.seconds_value, it.toInt()) },
        range = 5f..25f,
        steps = 19,
        tag = "slider_max_utterance"
    ) { viewModel.changeSetting(SettingKeys.MAX_UTTERANCE, it) }

    SwitchSetting(
        title = uiText(R.string.stall_recovery),
        subtitle = uiText(R.string.stall_recovery_text),
        checked = settings.isAntiFreezeWatchdogEnabled,
        tag = "toggle_anti_freeze"
    ) { viewModel.changeSetting(SettingKeys.ANTI_FREEZE, it) }
}

@Composable
private fun SubtitleTextSettings(settings: AppSettings, viewModel: AudioTranslatorViewModel) {
    SettingsGroup(uiText(R.string.dev_subtitle_text)) {
        SwitchSetting(
            title = uiText(R.string.text_shadow),
            subtitle = uiText(R.string.text_shadow_text),
            checked = settings.isTextOutlineShadowEnabled,
            tag = "toggle_text_shadow"
        ) { viewModel.changeSetting(SettingKeys.TEXT_OUTLINE_SHADOW, it) }

        SliderSetting(
            title = uiText(R.string.shadow_softness),
            value = settings.textShadowRadius,
            valueText = { format1(it) },
            range = 0f..10f,
            steps = 9,
            tag = "slider_shadow_radius"
        ) { viewModel.changeSetting(SettingKeys.TEXT_SHADOW_RADIUS, it) }
    }
}
