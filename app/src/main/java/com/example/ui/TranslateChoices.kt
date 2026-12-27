package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.RecognitionMode
import com.example.asr.betterModelFor
import com.example.i18n.uiLanguageName
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.translate.MissingPacks
import com.example.translate.SupportedLanguage
import com.example.translate.Translator
import com.example.ui.components.LanguagePair

/** Languages, speech model and audio source, with a notice for whatever needs attention. */
@Composable
fun Choices(viewModel: AudioTranslatorViewModel, onOpenModels: () -> Unit, onlyLanguages: Boolean = false) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    Notices(viewModel, onOpenModels)
    LanguageChoice(viewModel)
    if (onlyLanguages) return
    HeardLanguageOffer(viewModel)
    Spacer(modifier = Modifier.height(8.dp))
    ModelChoice(viewModel, onOpenModels)
    TranslatorLine(viewModel)
    Spacer(modifier = Modifier.height(10.dp))
    AudioSourceSelector(isMicMode = isMicMode, enabled = !isCapturing, onSelect = { viewModel.chooseMicrophone(it) })
}

@Composable
private fun Notices(viewModel: AudioTranslatorViewModel, onOpenModels: () -> Unit) {
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val isTooSlow by viewModel.isSpeechModelTooSlow.collectAsStateWithLifecycle()
    val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
    setupStep?.let { step ->
        if (step is SetupStep.GetPacks) PacksNotice(viewModel, step.missing, source.isAutoDetect) else ModelNotice(step)
    }
    if (isCapturing && isTooSlow) {
        val hasOtherModel = source.isAutoDetect || viewModel.suggestibleModels.any { it.id != model.id && !it.isRetired && it.understands(source.code) }
        SlowModelNotice(modelName, if (hasOtherModel) null else source.uiName, onOpenModels)
    }
}

@Composable
private fun LanguageChoice(viewModel: AudioTranslatorViewModel) {
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val spokenLanguages by viewModel.spokenLanguages.collectAsStateWithLifecycle()
    val detectedCode by viewModel.lastDetectedLanguage.collectAsStateWithLifecycle()
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val latency by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val installed by viewModel.readyModelIds.collectAsStateWithLifecycle()
    LanguagePair(
        source = source,
        target = target,
        spokenLanguages = spokenLanguages,
        subtitleLanguages = viewModel.subtitleLanguages,
        detectedCode = detectedCode.takeIf { isCapturing },
        spokenNote = { language -> spokenLanguageNote(language, model, modelName.takeIf { voskId != null }, viewModel.suggestibleModels, installed, latency) },
        onSourceSelected = { viewModel.setSourceLanguage(it) },
        onTargetSelected = { viewModel.setTargetLanguage(it) },
        onSwap = { viewModel.swapLanguages() }
    )
}

/** Which model a spoken language needs, or which would hear it better; null if the current one is right. */
private fun spokenLanguageNote(
    language: SupportedLanguage, model: AsrModelConfig, voskName: String?,
    suggestible: List<AsrModelConfig>, installed: Set<String>, latency: RecognitionMode
): String? {
    if (language.isAutoDetect) return null
    val voskLanguage = voskName?.let(::voskLanguageOf)
    if (voskName != null && (voskLanguage == null || voskLanguage.code == language.code)) return null
    if (voskName == null && model.understands(language.code)) {
        return betterModelFor(language.code, model, suggestible, installed)?.let { uiText(R.string.language_better_model, it.name) }
    }
    return suggestModelFor(language.code, suggestible, installed, latency)?.let {
        if (it.id in installed) uiText(R.string.language_uses_model, it.name) else uiText(R.string.language_needs_model, it.name)
    }
}

/** Auto-Detect settled on a language: offers to listen for that one only. */
@Composable
private fun HeardLanguageOffer(viewModel: AudioTranslatorViewModel) {
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val spokenLanguages by viewModel.spokenLanguages.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    val detectedCode by viewModel.lastDetectedLanguage.collectAsStateWithLifecycle()
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    if (!source.isAutoDetect || voskId != null || (isCapturing && detectedCode != heardCode)) return
    val heard = spokenLanguages.firstOrNull { it.code == heardCode } ?: return
    OfferLine(
        text = uiText(if (isCapturing) R.string.hearing_language else R.string.last_heard_language, heard.uiName),
        button = uiText(R.string.pick_language, heard.uiName),
        tag = "heard_language"
    ) { viewModel.setSourceLanguage(heard) }
}

@Composable
private fun ModelChoice(viewModel: AudioTranslatorViewModel, onOpenModels: () -> Unit) {
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val model by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val modelName by viewModel.selectedSpeechModelName.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val latency by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val installed by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val languageWaits by viewModel.languageWaitsForStart.collectAsStateWithLifecycle()
    SpeechModelLine(
        modelName = modelName,
        latency = if (voskId != null) "Vosk" else latencyLabel(latency),
        isInstalled = voskId != null || model.id in installed,
        help = if (voskId != null) voskHelp(modelName) else languageHelp(source, model, languageWaits),
        onChange = onOpenModels
    )
    if (isCapturing || source.isAutoDetect || voskId != null) return
    betterModelFor(source.code, model, viewModel.suggestibleModels, installed)?.let { better ->
        BetterModelLine(viewModel, better, source.uiName, isInstalled = better.id in installed, isCurrentInstalled = model.id in installed)
    }
}

private fun voskHelp(modelName: String): String {
    val language = voskLanguageOf(modelName) ?: return uiText(R.string.vosk_help_unknown)
    return uiText(R.string.vosk_help, language.uiName)
}

/**
 * Which speech model is transcribing, at which latency, and what the spoken-language choice
 * does with it. Tap to change the model.
 */
@Composable
private fun SpeechModelLine(
    modelName: String,
    latency: String,
    isInstalled: Boolean,
    help: String,
    onChange: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = uiText(R.string.change_speech_model), onClick = onChange)
            .testTag("speech_model_line")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = uiText(R.string.speech_model_line, latency),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (isInstalled) modelName else uiText(R.string.name_not_downloaded, modelName),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isInstalled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = uiText(R.string.change),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = help,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/** Another model hears the chosen language clearly better. Only an offer: Start works without it. */
@Composable
private fun BetterModelLine(
    viewModel: AudioTranslatorViewModel,
    better: AsrModelConfig,
    language: String,
    isInstalled: Boolean,
    isCurrentInstalled: Boolean
) {
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    OfferLine(
        text = uiText(R.string.better_model, better.name, language),
        button = when {
            isInstalled -> uiText(R.string.use)
            activeDownloadId == better.id -> downloadLabel(downloadState)
            else -> uiText(R.string.get_size, formatSize(better.totalSizeBytes))
        },
        tag = "better_model",
        enabled = isInstalled || activeDownloadId == null
    ) {
        // While the current model works, a download leaves it in use; the button then says Use
        if (isInstalled || !isCurrentInstalled) viewModel.selectAsrModel(better)
        if (!isInstalled) viewModel.downloadModel(better)
    }
}

/** A quiet line with one button, for something helpful that isn't needed. */
@Composable
private fun OfferLine(text: String, button: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp).testTag("${tag}_line")
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag("${tag}_button")) { Text(button) }
    }
}

/** Says what is missing; the big button below fixes it. */
@Composable
private fun ModelNotice(step: SetupStep) {
    val (title, text) = when (step) {
        is SetupStep.GetPacks -> return
        is SetupStep.GetModel -> if (step.isRightChoice) {
            uiText(R.string.setup_model_missing, step.model.name) to uiText(R.string.setup_model_missing_text)
        } else {
            uiText(R.string.setup_no_model) to uiText(R.string.setup_no_model_text)
        }
        is SetupStep.ChangeModel -> uiText(R.string.setup_wrong_model, step.current, step.language.uiName) to
            if (step.isInstalled) uiText(R.string.setup_fix_installed, step.fix.name) else uiText(R.string.setup_fix, step.fix.name)
    }
    Notice(title, text, Icons.Default.Download, isProblem = false, tag = "setup_notice")
}

@Composable
private fun PacksNotice(viewModel: AudioTranslatorViewModel, missing: MissingPacks, isAutoDetect: Boolean) {
    val names = missing.languages.joinToString(uiText(R.string.list_and), transform = ::uiLanguageName)
    val title = when {
        missing.translator == Translator.VOXNEXUS -> uiText(R.string.setup_translator_missing, names, missing.translator.label)
        missing.languages.size == 1 -> uiText(R.string.setup_pack_missing, names)
        else -> uiText(R.string.setup_packs_missing, names)
    }
    val isVoxNexusInstalled by viewModel.isTranslatorInstalled.collectAsStateWithLifecycle()
    val size = sizeMb(viewModel, missing)
    val error = translationError(viewModel, missing)
    val text = when {
        error != null -> error
        missing.translator != Translator.VOXNEXUS && isAutoDetect -> uiText(R.string.setup_pack_size_auto, size)
        missing.translator == Translator.VOXNEXUS && isVoxNexusInstalled -> uiText(R.string.setup_translator_off)
        else -> uiText(R.string.setup_pack_size, size)
    }
    Notice(title, text, if (error != null) Icons.Default.ErrorOutline else Icons.Default.Download, isProblem = error != null, tag = "setup_notice")
}

/** The speech model takes longer than the speech itself, so subtitles lag and speech is skipped. */
@Composable
private fun SlowModelNotice(modelName: String, onlyModelFor: String?, onOpenModels: () -> Unit) {
    Notice(
        title = uiText(R.string.model_too_slow, modelName),
        text = if (onlyModelFor == null) uiText(R.string.model_too_slow_text)
            else uiText(R.string.model_too_slow_only, onlyModelFor),
        icon = Icons.Default.GraphicEq,
        isProblem = true,
        tag = "speech_model_too_slow_card",
        action = if (onlyModelFor == null) ({ TextButton(onClick = onOpenModels) { Text(uiText(R.string.tab_models)) } }) else null
    )
}

@Composable
private fun Notice(
    title: String,
    text: String,
    icon: ImageVector,
    isProblem: Boolean,
    tag: String,
    action: (@Composable () -> Unit)? = null
) {
    val container = if (isProblem) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val content = if (isProblem) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = container,
        contentColor = content,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).testTag(tag)
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            action?.invoke()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioSourceSelector(isMicMode: Boolean, enabled: Boolean, onSelect: (isMic: Boolean) -> Unit) {
    // While listening the choice is fixed: the source in use stays clear, the other one is faint
    val colors = SegmentedButtonDefaults.colors(
        disabledActiveContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        disabledActiveContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        disabledInactiveContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    )
    Column {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !isMicMode,
                onClick = { onSelect(false) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                colors = colors,
                icon = { SourceIcon(Icons.AutoMirrored.Filled.VolumeUp, isChosen = !isMicMode) },
                label = { Text(uiText(R.string.phone_audio)) },
                modifier = Modifier.testTag("chip_internal_audio")
            )
            SegmentedButton(
                selected = isMicMode,
                onClick = { onSelect(true) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                colors = colors,
                icon = { SourceIcon(Icons.Default.Mic, isChosen = isMicMode) },
                label = { Text(uiText(R.string.microphone)) },
                modifier = Modifier.testTag("chip_microphone")
            )
        }
        Text(
            text = if (isMicMode) uiText(R.string.hears_people) else uiText(R.string.hears_phone),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
        )
    }
}

/** A tick marks the chosen source, so it doesn't depend on seeing the tint. */
@Composable
private fun SourceIcon(icon: ImageVector, isChosen: Boolean) {
    Icon(if (isChosen) Icons.Default.Check else icon, contentDescription = null, modifier = Modifier.size(18.dp))
}
