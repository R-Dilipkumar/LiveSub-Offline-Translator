package com.example.ui

import com.example.asr.HelperModel
import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.audio.NoiseReduction
import com.example.data.AppSettings
import com.example.i18n.UiLanguage
import com.example.i18n.UiLocale
import com.example.i18n.uiText
import com.example.overlay.OVERLAY_BACKGROUND_OPACITY_RANGE
import com.example.service.NotificationHelper
import com.example.ui.components.ChoiceChip
import java.util.Locale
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag("settings_screen_container"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsGroup(uiText(R.string.settings_listening)) {
            val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
            val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
            val ready by viewModel.readyModelIds.collectAsStateWithLifecycle()
            val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
            val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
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
                subtitle = uiText(R.string.noise_removal_text) +
                    when {
                        !viewModel.modelManager.crashGuard.isDenoiserAllowed() -> uiText(R.string.noise_removal_off_crash)
                        !viewModel.modelManager.storage.isInstalled(HelperModel.DENOISER) -> uiText(R.string.noise_removal_not_yet)
                        else -> ""
                    },
                options = NoiseReduction.entries.map { it.code to uiText(it.labelRes) },
                selected = NoiseReduction.fromCode(settings.noiseReduction).code,
                tagPrefix = "chip_noise_reduction_"
            ) { scope.launch { repo.updateNoiseReduction(it) } }
        }

        SettingsGroup(uiText(R.string.subtitles)) {
            SliderSetting(
                title = uiText(R.string.text_size),
                value = settings.fontSizeSp,
                valueText = { "${it.toInt()}" },
                range = com.example.overlay.MIN_FONT_SP..com.example.overlay.MAX_FONT_SP,
                steps = (com.example.overlay.MAX_FONT_SP - com.example.overlay.MIN_FONT_SP).toInt() - 1,
                tag = "slider_font_size"
            ) { scope.launch { repo.updateFontSize(it) } }

            SliderSetting(
                title = uiText(R.string.lines_shown),
                value = settings.maxDisplayLines.toFloat(),
                valueText = { "${kotlin.math.round(it).toInt()}" },
                range = 1f..com.example.overlay.MAX_OVERLAY_LINES.toFloat(),
                steps = com.example.overlay.MAX_OVERLAY_LINES - 2,
                tag = "slider_max_lines",
                subtitle = uiText(R.string.lines_shown_text)
            ) { scope.launch { repo.updateMaxDisplayLines(kotlin.math.round(it).toInt()) } }

            ChoiceSetting(
                title = uiText(R.string.scroll_back_limit),
                subtitle = uiText(R.string.scroll_back_limit_text),
                options = com.example.overlay.ROLL_UP_HISTORY_CHOICES.map { it to "$it" },
                selected = settings.rollUpHistory,
                tagPrefix = "chip_roll_up_history_"
            ) { scope.launch { repo.updateRollUpHistory(it) } }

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
            ) { scope.launch { repo.updateSubtitleStyle(it) } }

            ChoiceSetting(
                title = uiText(R.string.text_position),
                subtitle = uiText(R.string.text_position_text),
                options = com.example.overlay.SubtitleAlignment.entries.map { it.code to uiText(it.labelRes) },
                selected = settings.subtitleAlignment,
                tagPrefix = "chip_subtitle_alignment_"
            ) { scope.launch { repo.updateSubtitleAlignment(it) } }

            ChoiceSetting(
                title = uiText(R.string.keep_on_screen_title),
                options = listOf(2f to uiText(R.string.seconds_2), 4f to uiText(R.string.seconds_4), 7f to uiText(R.string.seconds_7), 0f to uiText(R.string.until_next)),
                selected = LINGER_CHOICES.minByOrNull { kotlin.math.abs(it - settings.subtitleLingerTimeSeconds) } ?: 4f,
                tagPrefix = "chip_linger_"
            ) { scope.launch { repo.updateSubtitleLingerTime(it) } }

            SliderSetting(
                title = uiText(R.string.background),
                subtitle = uiText(R.string.background_text),
                value = settings.overlayOpacity,
                valueText = { "${(it * 100).toInt()}%" },
                range = OVERLAY_BACKGROUND_OPACITY_RANGE,
                tag = "slider_overlay_opacity"
            ) { scope.launch { repo.updateOverlayOpacity(it) } }

            SwitchSetting(
                title = uiText(R.string.float_on_start),
                subtitle = uiText(R.string.float_on_start_text),
                checked = settings.isAutoOverlayEnabled,
                tag = "toggle_auto_overlay"
            ) { scope.launch { repo.updateAutoOverlay(it) } }

            SwitchSetting(
                title = uiText(R.string.show_original),
                subtitle = uiText(R.string.show_original_text),
                checked = settings.showOriginalSpeech,
                tag = "toggle_show_original"
            ) { scope.launch { repo.updateShowOriginalSpeech(it) } }
        }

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

        InterfaceSettings()

        ResetButton(
            text = uiText(R.string.reset_settings),
            question = uiText(R.string.reset_settings_question),
            detail = uiText(R.string.reset_settings_detail),
            tag = "reset_settings_button"
        ) {
            scope.launch { repo.resetUserDefaults() }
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

        SettingsGroup(uiText(R.string.dev_audio)) {
            SwitchSetting(
                title = uiText(R.string.quiet_boost),
                subtitle = uiText(R.string.quiet_boost_text),
                checked = settings.isQuietVoiceBoostEnabled,
                tag = "toggle_quiet_boost"
            ) { scope.launch { repo.updateQuietVoiceBoost(it) } }

            SwitchSetting(
                title = uiText(R.string.low_rumble),
                subtitle = uiText(R.string.low_rumble_text),
                checked = settings.isVoiceIsolationEnabled,
                tag = "toggle_voice_isolation"
            ) { scope.launch { repo.updateVoiceIsolation(it) } }

            SliderSetting(
                title = uiText(R.string.noise_gate),
                subtitle = uiText(R.string.noise_gate_text),
                value = settings.noiseGateThreshold,
                valueText = { if (it < 0.001f) uiText(R.string.off) else "${(it * 1000).toInt()}" },
                range = 0f..0.05f,
                tag = "slider_noise_gate"
            ) { scope.launch { repo.updateNoiseGateThreshold(if (it < 0.001f) 0f else it) } }
        }

        SettingsGroup(uiText(R.string.dev_recognition)) {
            SwitchSetting(
                title = uiText(R.string.whole_sentences),
                subtitle = uiText(R.string.whole_sentences_text),
                checked = settings.isSentenceJoiningEnabled,
                tag = "toggle_sentence_joining"
            ) { scope.launch { repo.updateSentenceJoining(it) } }

            SwitchSetting(
                title = uiText(R.string.noise_text_filter),
                subtitle = uiText(R.string.noise_text_filter_text),
                checked = settings.isNoiseTextFilterEnabled,
                tag = "toggle_noise_text_filter"
            ) { scope.launch { repo.updateNoiseTextFilter(it) } }

            SliderSetting(
                title = uiText(R.string.auto_detect_certainty),
                subtitle = uiText(R.string.auto_detect_certainty_text, (defaults.languageIdConfidence * 100).toInt()),
                value = settings.languageIdConfidence,
                valueText = { "${(it * 100).toInt()}%" },
                range = 0.3f..0.9f,
                steps = 11,
                tag = "slider_lang_confidence"
            ) { scope.launch { repo.updateLanguageIdConfidence(it) } }

            SwitchSetting(
                title = uiText(R.string.save_audio),
                subtitle = uiText(R.string.save_audio_text),
                checked = settings.isDebugAudioRecordingEnabled,
                tag = "toggle_debug_record"
            ) { scope.launch { repo.updateDebugAudioRecording(it) } }
        }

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
            ) { scope.launch { repo.updateSilenceEndpointDelay(it) } }

            SliderSetting(
                title = uiText(R.string.no_speech_restart),
                subtitle = uiText(R.string.no_speech_restart_text, format1(defaults.noSpeechRestartDelay)),
                value = settings.noSpeechRestartDelay,
                valueText = { uiText(R.string.seconds_value, format1(it)) },
                range = 0.5f..3f,
                steps = 24,
                tag = "slider_no_speech_restart"
            ) { scope.launch { repo.updateNoSpeechRestartDelay(it) } }

            SliderSetting(
                title = uiText(R.string.shortest_sentence),
                subtitle = uiText(R.string.shortest_sentence_text),
                value = settings.minSentenceLength,
                valueText = { if (it < 0.05f) uiText(R.string.off) else uiText(R.string.seconds_value, format1(it)) },
                range = 0f..3f,
                steps = 29,
                tag = "slider_min_sentence"
            ) { scope.launch { repo.updateMinSentenceLength(it) } }

            ChoiceSetting(
                title = uiText(R.string.one_character),
                subtitle = uiText(R.string.one_character_text),
                options = listOf(0 to uiText(R.string.one_character_join), 1 to uiText(R.string.one_character_drop), 2 to uiText(R.string.one_character_keep)),
                selected = settings.singleCharacterMode,
                tagPrefix = "chip_single_char_"
            ) { scope.launch { repo.updateSingleCharacterMode(it) } }

            SliderSetting(
                title = uiText(R.string.longest_sentence),
                subtitle = uiText(R.string.longest_sentence_text, defaults.maxUtteranceWindow.toInt()),
                value = settings.maxUtteranceWindow,
                valueText = { uiText(R.string.seconds_value, it.toInt()) },
                range = 5f..25f,
                steps = 19,
                tag = "slider_max_utterance"
            ) { scope.launch { repo.updateMaxUtteranceWindow(it) } }

            SwitchSetting(
                title = uiText(R.string.stall_recovery),
                subtitle = uiText(R.string.stall_recovery_text),
                checked = settings.isAntiFreezeWatchdogEnabled,
                tag = "toggle_anti_freeze"
            ) { scope.launch { repo.updateAntiFreezeWatchdog(it) } }

        }

        SettingsGroup(uiText(R.string.dev_subtitle_text)) {
            SwitchSetting(
                title = uiText(R.string.text_shadow),
                subtitle = uiText(R.string.text_shadow_text),
                checked = settings.isTextOutlineShadowEnabled,
                tag = "toggle_text_shadow"
            ) { scope.launch { repo.updateTextOutlineShadow(it) } }

            SliderSetting(
                title = uiText(R.string.shadow_softness),
                value = settings.textShadowRadius,
                valueText = { format1(it) },
                range = 0f..10f,
                steps = 9,
                tag = "slider_shadow_radius"
            ) { scope.launch { repo.updateTextShadowRadius(it) } }
        }

        ResetButton(
            text = uiText(R.string.reset_developer),
            question = uiText(R.string.reset_developer_question),
            detail = uiText(R.string.reset_developer_detail),
            tag = "reset_developer_settings_button"
        ) {
            scope.launch { repo.resetDeveloperDefaults() }
        }

        Spacer(modifier = Modifier.height(24.dp))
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

private fun format1(value: Float) = String.format(Locale.US, "%.1f", value)

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
        )
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), content = content)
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
    valueText: (Float) -> String,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    subtitle: String? = null,
    steps: Int = 0,
    onChange: (Float) -> Unit
) {
    // Saved once, when the finger lifts. Saving every step of a drag queued dozens of writes,
    // whose older values came back and pulled the slider back.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = dragged ?: value.coerceIn(range.start, range.endInclusive)
    LaunchedEffect(value) { dragged = null }
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        SettingTitle(title, valueText(shown), subtitle)
        Slider(
            value = shown,
            onValueChange = { dragged = it },
            onValueChangeFinished = { dragged?.let(onChange) },
            valueRange = range,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = title
                    stateDescription = valueText(shown)
                }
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
                ChoiceChip(label, isSelected = value == selected, modifier = Modifier.testTag("$tagPrefix$value")) { onSelect(value) }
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
            // The whole row is the switch, so a screen reader reads its name and state together
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 6.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            SettingTitle(title, null, subtitle)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun ResetButton(text: String, question: String, detail: String, tag: String, onConfirm: () -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { isAsking = true }, contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.testTag(tag)) { Text(text) }
    if (isAsking) {
        AlertDialog(
            onDismissRequest = { isAsking = false },
            title = { Text(question) },
            text = { Text(detail) },
            confirmButton = {
                TextButton(onClick = {
                    isAsking = false
                    onConfirm()
                }, modifier = Modifier.testTag("confirm_$tag")) { Text(uiText(R.string.reset)) }
            },
            dismissButton = { TextButton(onClick = { isAsking = false }) { Text(uiText(R.string.cancel)) } }
        )
    }
}
