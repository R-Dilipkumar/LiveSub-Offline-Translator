package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.i18n.uiText
import com.example.ui.components.AudioVisualizer
import com.example.translate.MissingPacks
import com.example.translate.Translator
import kotlinx.coroutines.flow.StateFlow

/** Start or Stop, and the floating window's button. */
@Composable
fun Controls(
    viewModel: AudioTranslatorViewModel,
    onRequestCapturePermission: (isMic: Boolean) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onOpenModels: () -> Unit
) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    val isOverlayActive by viewModel.isFloatingOverlayActive.collectAsStateWithLifecycle()
    val settings by viewModel.appSettings.collectAsStateWithLifecycle()
    Column(modifier = Modifier.padding(top = 10.dp, bottom = 12.dp)) {
        if (isCapturing) SoundLevel(isMicMode, viewModel.audioLevelDb)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isCapturing) {
                val red = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                BigButton(uiText(R.string.stop), Icons.Default.Stop, "stop_capture_button", colors = red) { viewModel.stopCapture() }
            }
            else NextStepButton(viewModel, onStart = { onRequestCapturePermission(isMicMode) }, onOpenModels)
            Spacer(modifier = Modifier.width(10.dp))
            FloatingWindowButton(isOverlayActive) { if (isOverlayActive) viewModel.stopFloatingOverlay() else onRequestOverlayPermission() }
        }
        if (!isCapturing) {
            Text(
                text = if (settings.isAutoOverlayEnabled) uiText(R.string.floats_on_start) else uiText(R.string.floats_by_button),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
            )
        }
    }
}

/** Start. While something is missing, the same button does the next thing needed. */
@Composable
private fun RowScope.NextStepButton(viewModel: AudioTranslatorViewModel, onStart: () -> Unit, onOpenModels: () -> Unit) {
    val setupStep by viewModel.setupStep.collectAsStateWithLifecycle()
    when (val step = setupStep) {
        null -> BigButton(uiText(R.string.start_subtitles), Icons.Default.PlayArrow, "start_capture_button", onClick = onStart)
        is SetupStep.GetPacks -> GetPacksButton(viewModel, step.missing)
        is SetupStep.ChangeModel -> GetModelButton(viewModel, step.fix, step.isInstalled, isRightChoice = true, onOpenModels)
        is SetupStep.GetModel -> GetModelButton(viewModel, step.model, isInstalled = false, step.isRightChoice, onOpenModels)
    }
}

@Composable
private fun RowScope.GetPacksButton(viewModel: AudioTranslatorViewModel, missing: MissingPacks) {
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val isVoxNexusInstalled by viewModel.isTranslatorInstalled.collectAsStateWithLifecycle()
    val needsModel = missing.translator == Translator.VOXNEXUS
    // Another model may be on its way: one at a time
    val progress = translationDownload(viewModel, missing) ?: if (needsModel && activeDownloadId != null) downloadLabel(downloadState) else null
    val text = when {
        progress != null -> progress
        needsModel && isVoxNexusInstalled -> uiText(R.string.use_model, missing.translator.label)
        needsModel -> uiText(R.string.get_model, missing.translator.label, formatMb(sizeMb(viewModel, missing)))
        missing.languages.size == 1 -> uiText(R.string.download_pack)
        else -> uiText(R.string.download_packs, missing.languages.size)
    }
    BigButton(text, Icons.Default.Download, "setup_button", enabled = progress == null) { download(viewModel, missing) }
}

/** [isRightChoice]: the model can be fetched right here; otherwise the user picks one on the Models tab. */
@Composable
private fun RowScope.GetModelButton(viewModel: AudioTranslatorViewModel, model: AsrModelConfig, isInstalled: Boolean, isRightChoice: Boolean, onOpenModels: () -> Unit) {
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    when {
        activeDownloadId != null -> BigButton(downloadLabel(downloadState), Icons.Default.Download, "setup_button", onClick = onOpenModels)
        isInstalled -> BigButton(uiText(R.string.use_model, model.name), Icons.Default.GraphicEq, "setup_button") { viewModel.selectAsrModel(model) }
        !isRightChoice -> BigButton(uiText(R.string.choose_speech_model), Icons.Default.Download, "setup_button", onClick = onOpenModels)
        else -> {
            val size = formatSize(model.totalSizeBytes)
            val text = partialDownloads[model.id]?.let { uiText(R.string.continue_download, formatSize(it), size) } ?: uiText(R.string.get_model, model.name, size)
            BigButton(text, Icons.Default.Download, "setup_button") {
                viewModel.selectAsrModel(model)
                viewModel.downloadModel(model)
            }
        }
    }
}

@Composable
private fun SoundLevel(isMicMode: Boolean, level: StateFlow<Float>) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        Text(
            text = if (isMicMode) uiText(R.string.microphone) else uiText(R.string.phone_audio),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(92.dp)
        )
        AudioVisualizer(level, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun FloatingWindowButton(isOpen: Boolean, onClick: () -> Unit) {
    FilledTonalIconToggleButton(
        checked = isOpen,
        onCheckedChange = { onClick() },
        modifier = Modifier.size(56.dp).testTag("toggle_floating_overlay_button")
    ) {
        Icon(Icons.Default.Subtitles, contentDescription = if (isOpen) uiText(R.string.hide_floating) else uiText(R.string.show_floating))
    }
}

fun downloadLabel(state: ModelDownloadState): String = when (state) {
    is ModelDownloadState.Downloading -> if (state.isWaiting) uiText(R.string.waiting_for_internet) else uiText(R.string.downloading_percent, (state.progress * 100).toInt())
    is ModelDownloadState.Extracting -> uiText(R.string.unpacking_percent, (state.progress * 100).toInt())
    is ModelDownloadState.Testing -> uiText(R.string.testing_model)
    else -> uiText(R.string.downloading_dots)
}

@Composable
private fun RowScope.BigButton(
    text: String,
    icon: ImageVector,
    tag: String,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = colors,
        shape = RoundedCornerShape(28.dp),
        modifier = Modifier.weight(1f).heightIn(min = 56.dp).testTag(tag)
    ) {
        Icon(icon, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}
