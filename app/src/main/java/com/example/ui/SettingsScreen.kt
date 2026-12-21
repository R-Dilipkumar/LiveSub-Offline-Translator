package com.example.ui

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.audio.NoiseReduction
import com.example.data.AppSettings
import com.example.data.AppearanceRepository
import com.example.data.InterfacePalette
import com.example.ui.theme.LocalInterfaceAppearance
import com.example.i18n.UiLanguage
import com.example.i18n.UiLocale
import com.example.i18n.uiLabel
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.overlay.OVERLAY_BACKGROUND_OPACITY_RANGE
import com.example.service.NotificationHelper
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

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
    val repo = viewModel.settingsRepository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val compact = LocalInterfaceAppearance.current.compact

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_screen_container"),
        verticalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 18.dp)
    ) {
        SettingsGroup(icon = Icons.Default.Translate, title = uiText(R.string.ui_language_group)) {
            ChoiceSetting(
                title = uiText(R.string.ui_language_setting),
                subtitle = uiText(R.string.ui_language_help),
                options = listOf(
                    UiLanguage.SYSTEM.ordinal to uiText(R.string.ui_language_system),
                    UiLanguage.ENGLISH.ordinal to uiText(R.string.ui_language_english),
                    UiLanguage.RUSSIAN.ordinal to uiText(R.string.ui_language_russian)
                ),
                selected = UiLocale.get(context).ordinal,
                tagPrefix = "chip_interface_language_"
            ) { choice ->
                val language = UiLanguage.entries[choice]
                if (UiLocale.get(context) != language) {
                    UiLocale.set(context, language)
                    NotificationHelper.createNotificationChannels(context)
                    if (Build.VERSION.SDK_INT < 33) (context as? Activity)?.recreate()
                }
            }
        }

        AppearanceSettings()

        SettingsGroup(icon = Icons.Default.Subtitles, title = uiText(R.string.ui_recognition)) {
            val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
            val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
            val ready by viewModel.readyModelIds.collectAsStateWithLifecycle()
            LatencyPreference(
                mode = mode,
                modelName = model.uiName(),
                isModelInstalled = model.id in ready,
                onSelect = { viewModel.setRecognitionMode(it) },
                onOpenModels = onOpenModels
            )

            ChoiceSetting(
                title = uiText(R.string.ui_background_noise_removal),
                subtitle = uiText(R.string.ui_cleans_crowd_street_and_other_background_sound) +
                    uiText(R.string.ui_strong_removes_the_most_but_can_blur) +
                    if (viewModel.modelManager.isDenoiserAllowed()) "" else
                        uiText(R.string.ui_noff_on_this_phone_until_the_next),
                options = NoiseReduction.entries.map { it.code to it.uiLabel() },
                selected = NoiseReduction.fromCode(settings.noiseReduction).code,
                tagPrefix = "chip_noise_reduction_"
            ) { scope.launch { repo.updateNoiseReduction(it) } }
        }

        SettingsGroup(icon = Icons.Default.Subtitles, title = uiText(R.string.ui_subtitles)) {
            SliderSetting(
                title = uiText(R.string.ui_text_size),
                value = settings.fontSizeSp,
                valueText = "${settings.fontSizeSp.toInt()}",
                range = 12f..26f,
                steps = 13,
                tag = "slider_font_size"
            ) { scope.launch { repo.updateFontSize(it) } }

            SliderSetting(
                title = uiText(R.string.ui_lines_shown),
                value = settings.maxDisplayLines.toFloat(),
                valueText = "${settings.maxDisplayLines}",
                range = 1f..com.example.overlay.MAX_OVERLAY_LINES.toFloat(),
                steps = com.example.overlay.MAX_OVERLAY_LINES - 2,
                tag = "slider_max_lines",
                subtitle = uiText(R.string.ui_you_can_also_drag_the_corner_of)
            ) { value ->
                val lines = kotlin.math.round(value).toInt()
                if (lines != settings.maxDisplayLines) scope.launch { repo.updateMaxDisplayLines(lines) }
            }

            ChoiceSetting(
                title = uiText(R.string.ui_scroll_back_limit),
                subtitle = uiText(R.string.ui_roll_up_style_how_many_past_subtitles),
                options = com.example.overlay.ROLL_UP_HISTORY_CHOICES.map { it to "$it" },
                selected = settings.rollUpHistory,
                tagPrefix = "chip_roll_up_history_"
            ) { scope.launch { repo.updateRollUpHistory(it) } }

            ChoiceSetting(
                title = uiText(R.string.ui_subtitle_style),
                subtitle = uiText(R.string.ui_roll_up_lines_stack_and_roll_up),
                options = listOf(1 to uiText(R.string.ui_roll_up), 0 to uiText(R.string.ui_movie), 2 to uiText(R.string.ui_live)),
                selected = settings.subtitleStyle,
                tagPrefix = "chip_subtitle_style_"
            ) { scope.launch { repo.updateSubtitleStyle(it) } }

            ChoiceSetting(
                title = uiText(R.string.ui_text_position),
                subtitle = uiText(R.string.ui_auto_puts_right_to_left_languages_such),
                options = com.example.overlay.SubtitleAlignment.entries.map { it.code to it.uiLabel() },
                selected = settings.subtitleAlignment,
                tagPrefix = "chip_subtitle_alignment_"
            ) { scope.launch { repo.updateSubtitleAlignment(it) } }

            ChoiceSetting(
                title = uiText(R.string.ui_keep_subtitles_on_screen),
                options = listOf(2f to uiText(R.string.ui_2_s), 4f to uiText(R.string.ui_4_s), 7f to uiText(R.string.ui_7_s), 0f to uiText(R.string.ui_until_next)),
                selected = LINGER_CHOICES.minByOrNull { kotlin.math.abs(it - settings.subtitleLingerTimeSeconds) } ?: 4f,
                tagPrefix = "chip_linger_"
            ) { scope.launch { repo.updateSubtitleLingerTime(it) } }

            SliderSetting(
                title = uiText(R.string.ui_background),
                value = settings.overlayOpacity,
                valueText = "${(settings.overlayOpacity * 100).roundToInt()}%",
                range = OVERLAY_BACKGROUND_OPACITY_RANGE,
                tag = "slider_overlay_opacity"
            ) { scope.launch { repo.updateOverlayOpacity(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_open_subtitles_when_starting),
                subtitle = uiText(R.string.ui_show_the_floating_subtitles_over_other_apps),
                checked = settings.isAutoOverlayEnabled,
                tag = "toggle_auto_overlay"
            ) { scope.launch { repo.updateAutoOverlay(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_show_original_speech),
                subtitle = uiText(R.string.ui_show_what_was_said_above_the_translation),
                checked = settings.showOriginalSpeech,
                tag = "toggle_show_original"
            ) { scope.launch { repo.updateShowOriginalSpeech(it) } }
        }

        ResetButton(text = uiText(R.string.ui_reset_to_defaults), tag = "reset_settings_button") {
            scope.launch { repo.resetUserDefaults() }
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenDeveloper)
                .testTag("open_developer_settings")
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Build, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(uiText(R.string.ui_developer_settings), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        uiText(R.string.ui_audio_and_recognition_tuning_the_defaults_work),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }

        Text(
            text = uiText(R.string.ui_app_version, BuildConfig.VERSION_NAME),
            modifier = Modifier.padding(horizontal = 4.dp).testTag("app_version"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun AppearanceSettings() {
    val context = LocalContext.current.applicationContext
    val repo = remember(context) { AppearanceRepository(context) }
    val appearance = LocalInterfaceAppearance.current
    val scope = rememberCoroutineScope()
    var showFineTuning by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(icon = Icons.Default.Palette, title = uiText(R.string.ui_appearance_group)) {
        ChoiceSetting(
            title = uiText(R.string.ui_palette_title),
            subtitle = uiText(R.string.ui_appearance_scope),
            options = InterfacePalette.entries.map { palette ->
                palette to uiText(when (palette) {
                    InterfacePalette.SAND -> R.string.ui_palette_sand
                    InterfacePalette.SAGE -> R.string.ui_palette_sage
                    InterfacePalette.SLATE -> R.string.ui_palette_slate
                    InterfacePalette.LAVENDER -> R.string.ui_palette_lavender
                    InterfacePalette.ORIGINAL -> R.string.ui_palette_original
                })
            },
            selected = appearance.palette,
            tagPrefix = "appearance_palette_"
        ) { palette -> scope.launch { repo.selectPalette(palette) } }

        ChoiceSetting(
            title = uiText(R.string.ui_density_title),
            options = listOf(
                false to uiText(R.string.ui_density_comfortable),
                true to uiText(R.string.ui_density_compact)
            ),
            selected = appearance.compact,
            tagPrefix = "appearance_compact_"
        ) { compact -> scope.launch { repo.setCompact(compact) } }

        if (appearance.palette.allowsTuning) {
            TextButton(
                onClick = { showFineTuning = !showFineTuning },
                modifier = Modifier.testTag("appearance_fine_tuning")
            ) {
                Text(uiText(if (showFineTuning) R.string.ui_appearance_hide_tuning else R.string.ui_appearance_show_tuning))
            }
            if (showFineTuning) {
                SliderSetting(
                    title = uiText(R.string.ui_appearance_warmth),
                    value = appearance.warmth.toFloat(),
                    valueText = appearance.warmth.toString(),
                    range = -10f..10f, steps = 19, tag = "appearance_warmth"
                ) { scope.launch { repo.setWarmth(it.roundToInt()) } }
                SliderSetting(
                    title = uiText(R.string.ui_appearance_hue),
                    value = appearance.hue.toFloat(),
                    valueText = appearance.hue.toString(),
                    range = -10f..10f, steps = 19, tag = "appearance_hue"
                ) { scope.launch { repo.setHue(it.roundToInt()) } }
            }
        } else {
            Text(
                uiText(R.string.ui_palette_original_fixed),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (showFineTuning || !appearance.palette.allowsTuning) {
            TextButton(
                onClick = { scope.launch { repo.reset() } },
                modifier = Modifier.testTag("appearance_reset")
            ) { Text(uiText(R.string.ui_appearance_reset)) }
        }
    }
}

@Composable
private fun DeveloperSettings(
    viewModel: AudioTranslatorViewModel,
    onBack: () -> Unit,
    modifier: Modifier
) {
    val settings by viewModel.appSettings.collectAsStateWithLifecycle()
    val repo = viewModel.settingsRepository
    val scope = rememberCoroutineScope()
    val defaults = AppSettings()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("developer_settings_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("developer_settings_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = uiText(R.string.ui_back))
            }
            Column {
                Text(uiText(R.string.ui_developer_settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    uiText(R.string.ui_changes_apply_the_next_time_subtitles_start),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        SettingsGroup(icon = Icons.Default.GraphicEq, title = uiText(R.string.ui_audio)) {
            SwitchSetting(
                title = uiText(R.string.ui_boost_quiet_voices),
                subtitle = uiText(R.string.ui_raises_soft_breathy_or_husky_speech_to),
                checked = settings.isQuietVoiceBoostEnabled,
                tag = "toggle_quiet_boost"
            ) { scope.launch { repo.updateQuietVoiceBoost(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_remove_low_rumble),
                subtitle = uiText(R.string.ui_filters_hum_and_deep_bass_below_80),
                checked = settings.isVoiceIsolationEnabled,
                tag = "toggle_voice_isolation"
            ) { scope.launch { repo.updateVoiceIsolation(it) } }

            SliderSetting(
                title = uiText(R.string.ui_background_noise_gate),
                subtitle = uiText(R.string.ui_turns_down_quiet_sound_between_sentences_can),
                value = settings.noiseGateThreshold,
                valueText = if (settings.noiseGateThreshold <= 0.0005f) uiText(R.string.ui_off) else "${(settings.noiseGateThreshold * 1000).toInt()}",
                range = 0f..0.05f,
                tag = "slider_noise_gate"
            ) { scope.launch { repo.updateNoiseGateThreshold(if (it < 0.001f) 0f else it) } }
        }

        SettingsGroup(icon = Icons.Default.RecordVoiceOver, title = uiText(R.string.ui_recognition_and_translation)) {
            SliderSetting(
                title = uiText(R.string.ui_pause_that_ends_a_sentence),
                subtitle = uiText(R.string.ui_longer_keeps_sentences_together_shorter_shows_translations, format1(defaults.silenceEndpointDelay)),
                value = settings.silenceEndpointDelay,
                valueText = uiText(R.string.ui_s, format1(settings.silenceEndpointDelay)),
                range = 0.5f..2.5f,
                steps = 19,
                tag = "slider_endpoint_delay"
            ) { scope.launch { repo.updateSilenceEndpointDelay(it) } }

            SliderSetting(
                title = uiText(R.string.ui_restart_after_no_words),
                subtitle = uiText(R.string.ui_how_long_with_no_recognized_words_before, format1(defaults.noSpeechRestartDelay)),
                value = settings.noSpeechRestartDelay,
                valueText = uiText(R.string.ui_s, format1(settings.noSpeechRestartDelay)),
                range = 0.5f..3f,
                steps = 24,
                tag = "slider_no_speech_restart"
            ) { scope.launch { repo.updateNoSpeechRestartDelay(it) } }

            SliderSetting(
                title = uiText(R.string.ui_shortest_sentence),
                subtitle = uiText(R.string.ui_a_pause_only_ends_a_sentence_once),
                value = settings.minSentenceLength,
                valueText = if (settings.minSentenceLength < 0.05f) uiText(R.string.ui_off) else uiText(R.string.ui_s, format1(settings.minSentenceLength)),
                range = 0f..3f,
                steps = 29,
                tag = "slider_min_sentence"
            ) { scope.launch { repo.updateMinSentenceLength(it) } }

            ChoiceSetting(
                title = uiText(R.string.ui_one_character_lines),
                subtitle = uiText(R.string.ui_when_a_sentence_ends_after_one_character),
                options = listOf(0 to uiText(R.string.ui_join_next), 1 to uiText(R.string.ui_drop), 2 to uiText(R.string.ui_keep)),
                selected = settings.singleCharacterMode,
                tagPrefix = "chip_single_char_"
            ) { scope.launch { repo.updateSingleCharacterMode(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_translate_whole_sentences),
                subtitle = uiText(R.string.ui_hold_the_pieces_of_a_sentence_that),
                checked = settings.isSentenceJoiningEnabled,
                tag = "toggle_sentence_joining"
            ) { scope.launch { repo.updateSentenceJoining(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_filter_music_and_noise),
                subtitle = uiText(R.string.ui_drop_recognized_text_that_looks_like_music),
                checked = settings.isNoiseTextFilterEnabled,
                tag = "toggle_noise_text_filter"
            ) { scope.launch { repo.updateNoiseTextFilter(it) } }

            SliderSetting(
                title = uiText(R.string.ui_longest_sentence),
                subtitle = uiText(R.string.ui_non_stop_speech_is_split_after_this, defaults.maxUtteranceWindow.toInt()),
                value = settings.maxUtteranceWindow,
                valueText = uiText(R.string.ui_s, settings.maxUtteranceWindow.toInt()),
                range = 5f..25f,
                steps = 19,
                tag = "slider_max_utterance"
            ) { scope.launch { repo.updateMaxUtteranceWindow(it) } }

            SliderSetting(
                title = uiText(R.string.ui_auto_detect_certainty),
                subtitle = uiText(R.string.ui_how_sure_language_detection_must_be_before, (defaults.languageIdConfidence * 100).toInt()),
                value = settings.languageIdConfidence,
                valueText = "${(settings.languageIdConfidence * 100).toInt()}%",
                range = 0.3f..0.9f,
                steps = 11,
                tag = "slider_lang_confidence"
            ) { scope.launch { repo.updateLanguageIdConfidence(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_recover_from_stalls),
                subtitle = uiText(R.string.ui_restart_recognition_if_audio_flows_but_no),
                checked = settings.isAntiFreezeWatchdogEnabled,
                tag = "toggle_anti_freeze"
            ) { scope.launch { repo.updateAntiFreezeWatchdog(it) } }

            SwitchSetting(
                title = uiText(R.string.ui_save_recognizer_audio),
                subtitle = uiText(R.string.ui_records_up_to_2_minutes_of_the),
                checked = settings.isDebugAudioRecordingEnabled,
                tag = "toggle_debug_record"
            ) { scope.launch { repo.updateDebugAudioRecording(it) } }
        }

        SettingsGroup(icon = Icons.Default.TextFields, title = uiText(R.string.ui_subtitle_rendering)) {
            SwitchSetting(
                title = uiText(R.string.ui_text_shadow),
                subtitle = uiText(R.string.ui_keeps_text_readable_over_bright_video_default),
                checked = settings.isTextOutlineShadowEnabled,
                tag = "toggle_text_shadow"
            ) { scope.launch { repo.updateTextOutlineShadow(it) } }

            SliderSetting(
                title = uiText(R.string.ui_shadow_softness),
                value = settings.textShadowRadius,
                valueText = format1(settings.textShadowRadius),
                range = 0f..10f,
                steps = 9,
                tag = "slider_shadow_radius"
            ) { scope.launch { repo.updateTextShadowRadius(it) } }
        }

        ResetButton(text = uiText(R.string.ui_reset_developer_settings), tag = "reset_developer_settings_button") {
            scope.launch { repo.resetDeveloperDefaults() }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

private val LINGER_CHOICES = listOf(2f, 4f, 7f, 0f)

private fun format1(value: Float) = String.format(Locale.US, "%.1f", value)

@Composable
private fun SettingsGroup(
    icon: ImageVector,
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(if (LocalInterfaceAppearance.current.compact) 16.dp else 19.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun SettingTitle(title: String, valueText: String?, subtitle: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (valueText != null) {
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (subtitle != null) {
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SliderSetting(
    title: String,
    value: Float,
    valueText: String,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    subtitle: String? = null,
    steps: Int = 0,
    onChange: (Float) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        SettingTitle(title, valueText, subtitle)
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun <T> ChoiceSetting(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    tagPrefix: String,
    subtitle: String? = null,
    onSelect: (T) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        SettingTitle(title, null, subtitle)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onSelect(value) },
                    label = { Text(label, maxLines = 1) },
                    modifier = Modifier.testTag("$tagPrefix$value")
                )
            }
        }
    }
}

@Composable
private fun SwitchSetting(
    title: String,
    subtitle: String?,
    checked: Boolean,
    tag: String,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            SettingTitle(title, null, subtitle)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

@Composable
private fun ResetButton(text: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag(tag)
    ) {
        Icon(Icons.Default.Restore, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(text)
    }
}
