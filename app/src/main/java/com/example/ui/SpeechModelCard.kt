package com.example.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.DownloadableModel
import com.example.asr.ModelDownloadState
import com.example.i18n.uiText

private const val BYTES_PER_MB = 1024L * 1024L
private const val LANGUAGES_SHOWN = 6

/** One speech model: what it hears, and the button for what can be done with it. */
@Composable
fun SpeechModelCard(viewModel: AudioTranslatorViewModel, model: AsrModelConfig, bestFor: String?, onDelete: (DeleteRequest) -> Unit) {
    val installed by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val selected by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val voskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val lastDownloadId by viewModel.lastDownloadId.collectAsStateWithLifecycle()
    val isInstalled = model.id in installed
    val isInUse = isInstalled && voskId == null && model.id == selected.id
    val isDownloading = model.id == activeDownloadId
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("asr_card_${model.id}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (isInUse) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModelTitle(model, bestFor, modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(8.dp))
                when {
                    isDownloading -> Unit
                    isInUse -> InUseLabel()
                    isInstalled -> UseButton(viewModel, model)
                    else -> DownloadButton(viewModel, model, isAnotherRunning = activeDownloadId != null)
                }
                if (isInstalled) DeleteButton(viewModel, model, onDelete)
            }
            if (isDownloading) DownloadProgress(viewModel) else ModelNote(viewModel, model, isInstalled)
            if (model.id == lastDownloadId && !isDownloading) DownloadError(viewModel)
            ModelDetails(viewModel, model, isDownloading)
        }
    }
}

@Composable
private fun ModelTitle(model: AsrModelConfig, bestFor: String?, modifier: Modifier) {
    Column(modifier = modifier) {
        if (bestFor != null) {
            Text(
                text = uiText(R.string.best_for, bestFor),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("best_for_${model.id}")
            )
        }
        Text(text = model.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        ModelLanguages(model)
    }
}

@Composable
internal fun InUseLabel() {
    Text(
        uiText(R.string.in_use),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 6.dp)
    )
}

@Composable
private fun UseButton(viewModel: AudioTranslatorViewModel, model: AsrModelConfig) {
    val context = LocalContext.current
    val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    OutlinedButton(
        onClick = {
            val message = when {
                isCapturing -> uiText(R.string.model_from_next_start, model.name)
                model.mode != mode -> uiText(R.string.model_now_used_latency, model.name, latencyLabel(model.mode))
                else -> uiText(R.string.model_now_used, model.name)
            }
            viewModel.selectAsrModel(model)
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier.semantics { contentDescription = uiText(R.string.use_model, model.name) }.testTag("select_asr_${model.id}")
    ) { Text(uiText(R.string.use)) }
}

@Composable
internal fun DownloadButton(viewModel: AudioTranslatorViewModel, model: DownloadableModel, isAnotherRunning: Boolean) {
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    val needsDetectorIds by viewModel.needsDetectorIds.collectAsStateWithLifecycle()
    val size = formatSize(model.totalSizeBytes)
    FilledTonalButton(
        onClick = { viewModel.downloadModel(model) },
        enabled = !isAnotherRunning,
        contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
        modifier = Modifier
            .semantics { contentDescription = uiText(if (isAnotherRunning) R.string.download_name_busy else R.string.download_name, model.name, size) }
            .testTag("download_asr_${model.id}")
    ) {
        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            when (model.id) {
                in needsDetectorIds -> uiText(R.string.one_mb)
                in partialDownloads -> uiText(R.string.continue_short)
                else -> size
            }
        )
    }
}

@Composable
internal fun DeleteButton(viewModel: AudioTranslatorViewModel, model: DownloadableModel, onDelete: (DeleteRequest) -> Unit) {
    IconButton(
        onClick = {
            val message = uiText(R.string.delete_model_text, formatSize(model.totalSizeBytes))
            onDelete(DeleteRequest(uiText(R.string.delete_question, model.name), message) { viewModel.deleteModel(model) })
        },
        modifier = Modifier.testTag("delete_asr_${model.id}")
    ) {
        Icon(Icons.Default.DeleteOutline, contentDescription = uiText(R.string.delete_name, model.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** What is special about this model right now, if anything. */
@Composable
private fun ModelNote(viewModel: AudioTranslatorViewModel, model: AsrModelConfig, isInstalled: Boolean) {
    val needsDetectorIds by viewModel.needsDetectorIds.collectAsStateWithLifecycle()
    val failedIds by viewModel.failedModelIds.collectAsStateWithLifecycle()
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    val chosenIds by viewModel.chosenAsrModelIds.collectAsStateWithLifecycle()
    val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val partialBytes = partialDownloads[model.id]
    val note = when {
        model.id in needsDetectorIds -> uiText(R.string.note_detector)
        model.id in failedIds && !isInstalled -> uiText(R.string.note_failed_here)
        partialBytes != null -> uiText(R.string.note_partial, formatSize(partialBytes), formatSize(model.totalSizeBytes))
        !isInstalled || model.mode == mode -> return
        chosenIds[model.mode] == model.id -> uiText(R.string.note_other_latency, latencyLabel(model.mode))
        else -> uiText(R.string.note_switches, latencyLabel(model.mode))
    }
    Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
}

@Composable
internal fun DownloadProgress(viewModel: AudioTranslatorViewModel) {
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val (progress, label) = when (val state = downloadState) {
        is ModelDownloadState.Downloading ->
            state.progress to uiText(if (state.isWaiting) R.string.progress_waiting else R.string.progress_mb, state.bytesDownloaded / BYTES_PER_MB, state.totalBytes / BYTES_PER_MB)
        is ModelDownloadState.Extracting -> state.progress to uiText(R.string.progress_unpacking, (state.progress * 100).toInt())
        is ModelDownloadState.Testing -> 1f to uiText(R.string.testing_model)
        else -> return
    }
    Column(modifier = Modifier.padding(top = 8.dp, end = 6.dp)) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { viewModel.cancelModelDownload() }, modifier = Modifier.testTag("cancel_download")) { Text(uiText(R.string.cancel)) }
        }
    }
}

@Composable
internal fun DownloadError(viewModel: AudioTranslatorViewModel) {
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val message = (downloadState as? ModelDownloadState.Error)?.errorMsg ?: return
    Row(modifier = Modifier.padding(top = 6.dp, end = 6.dp)) {
        Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}

/** Size, licence and what the model is good at, behind a tap. */
@Composable
private fun ModelDetails(viewModel: AudioTranslatorViewModel, model: AsrModelConfig, isDownloading: Boolean) {
    var isOpen by rememberSaveable(model.id) { mutableStateOf(false) }
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClickLabel = uiText(if (isOpen) R.string.hide_details else R.string.show_details)) { isOpen = !isOpen }
            .testTag("details_asr_${model.id}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(uiText(R.string.details), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(
            if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
    if (!isOpen) return
    Column(modifier = Modifier.padding(end = 6.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(uiText(model.about), style = MaterialTheme.typography.bodySmall)
        Text(
            uiText(if (model.hasPunctuation) R.string.details_punctuation else R.string.details_no_punctuation, formatSize(model.totalSizeBytes), model.memoryMb, model.license),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (model.id in partialDownloads && !isDownloading) {
            TextButton(onClick = { viewModel.discardPartialDownload(model) }, modifier = Modifier.testTag("discard_asr_${model.id}")) {
                Text(uiText(R.string.discard_download))
            }
        }
    }
}

/** The model's languages; a long list opens with a tap. */
@Composable
private fun ModelLanguages(model: AsrModelConfig) {
    var isOpen by rememberSaveable(model.id) { mutableStateOf(false) }
    val isLong = model.languages.size > LANGUAGES_SHOWN + 2
    val names = (if (isLong && !isOpen) model.languages.take(LANGUAGES_SHOWN) else model.languages).joinToString(", ")
    Text(
        text = if (isLong && !isOpen) uiText(R.string.languages_and_more, names, model.languages.size - LANGUAGES_SHOWN) else names,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (isLong) Modifier.clickable(onClickLabel = if (isOpen) uiText(R.string.languages_fewer) else uiText(R.string.languages_all)) { isOpen = !isOpen } else Modifier
    )
}
