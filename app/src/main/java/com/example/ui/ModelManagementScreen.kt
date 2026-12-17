package com.example.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.RecognitionMode
import com.example.i18n.UiLocale
import com.example.i18n.uiDescription
import com.example.i18n.uiLanguages
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.translate.SupportedLanguage

private class DeleteRequest(val title: String, val message: String, val onConfirm: () -> Unit)

@Composable
fun ModelManagementScreen(
    viewModel: AudioTranslatorViewModel,
    modifier: Modifier = Modifier
) {
    val downloadState by viewModel.asrDownloadState.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeAsrDownloadId.collectAsStateWithLifecycle()
    val selectedAsrModel by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val readyModelIds by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val chosenModelIds by viewModel.chosenAsrModelIds.collectAsStateWithLifecycle()
    val lastDownloadId by viewModel.lastAsrDownloadId.collectAsStateWithLifecycle()
    val availableStorageMb by viewModel.availableStorageMb.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val voskModels by viewModel.voskModelStore.models.collectAsStateWithLifecycle()
    val selectedVoskId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val voskImporting by viewModel.voskModelStore.importing.collectAsStateWithLifecycle()
    val voskImportError by viewModel.voskModelStore.error.collectAsStateWithLifecycle()
    val voskZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val fileName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            viewModel.importVoskModel(uri, fileName)
        }
    }
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()

    val packLanguages = viewModel.targetAvailableLanguages
    val downloadedLanguages by viewModel.downloadedLanguages.collectAsStateWithLifecycle()
    val downloadingPacks by viewModel.downloadingPacks.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<DeleteRequest?>(null) }

    pendingDelete?.let { request ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(request.title) },
            text = { Text(request.message) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    request.onConfirm()
                }) { Text(uiText(R.string.ui_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(uiText(R.string.ui_cancel)) } }
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("model_management_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(4.dp))
            StorageSummary(freeMb = availableStorageMb)
        }

        item {
            SectionHeader(
                icon = Icons.Default.Mic,
                title = uiText(R.string.ui_speech_recognition),
                subtitle = uiText(R.string.ui_the_app_transcribes_with_one_model_at) +
                    uiText(R.string.ui_each_latency_keeps_its_own_model_downloading)
            )
        }

        // Both kinds are listed; using a model of the other kind also switches the latency
        listOf(
            RecognitionMode.SPEED to uiText(R.string.ui_instant_live_words),
            RecognitionMode.ACCURACY to uiText(R.string.ui_about_1_second_whole_phrases_most_accurate)
        ).forEach { (groupMode, groupTitle) ->
        item(key = "group_${groupMode.name}") {
            Column(modifier = Modifier.padding(top = 6.dp, start = 4.dp)) {
                Text(
                    text = groupTitle + if (groupMode == mode) uiText(R.string.ui_your_latency) else "",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (groupMode == mode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (groupMode != mode) {
                    Text(
                        text = uiText(R.string.ui_using_one_of_these_also_switches_preferred, latencyLabel(groupMode)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        items(viewModel.availableAsrModels.filter { it.mode == groupMode }, key = { it.id }) { model ->
            val isDownloadingThis = activeDownloadId == model.id
            val isInstalled = model.id in readyModelIds
            val isChosenForItsLatency = chosenModelIds[model.mode] == model.id
            // A download error belongs to the model that was being downloaded
            val errorModelId = lastDownloadId ?: selectedAsrModel.id
            SpeechModelCard(
                model = model,
                isInUse = selectedVoskId == null && isInstalled && model.mode == mode && model.id == selectedAsrModel.id,
                pickedForOtherLatency = if (isInstalled && isChosenForItsLatency && model.mode != mode) latencyLabel(model.mode) else null,
                switchesLatencyTo = if (model.mode != mode) latencyLabel(model.mode) else null,
                isInstalled = isInstalled,
                downloadState = if (isDownloadingThis) downloadState else null,
                errorMessage = (downloadState as? ModelDownloadState.Error)?.errorMsg
                    ?.takeIf { model.id == errorModelId && !isDownloadingThis },
                isDownloadingThis = isDownloadingThis,
                anotherDownloadRunning = activeDownloadId != null && !isDownloadingThis,
                onSelect = {
                    viewModel.selectAsrModel(model)
                    android.widget.Toast.makeText(
                        context,
                        if (isCapturing) uiText(R.string.ui_will_be_used_the_next_time_you, model.uiName(), latencyLabel(model.mode))
                        else uiText(R.string.ui_now_transcribing_with, model.uiName(), latencyLabel(model.mode)),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onDownload = { viewModel.downloadAsrModel(model) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = uiText(R.string.ui_delete_137cdc, model.uiName()),
                        message = uiText(R.string.ui_it_is_removed_from_this_phone_to)
                    ) { viewModel.deleteAsrModel(model) }
                }
            )
        }
        }

        item {
            VoskModelsCard(voskModels, selectedVoskId, voskImporting, voskImportError,
                onImport = { voskZipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                onSelect = { viewModel.selectVoskModel(it) },
                onDelete = { id ->
                    val name = voskModels.firstOrNull { it.id == id }?.name ?: uiText(R.string.ui_this_vosk_model)
                    pendingDelete = DeleteRequest(
                        title = uiText(R.string.ui_delete_137cdc, name),
                        message = uiText(R.string.ui_livesub_can_t_download_it_again_to)
                    ) { viewModel.deleteVoskModel(id) }
                })
        }
        item {
            SectionHeader(
                icon = Icons.Default.Translate,
                title = uiText(R.string.ui_translation_packs),
                subtitle = uiText(R.string.ui_google_ml_kit_about_30_mb_each)
            )
        }

        items(packLanguages, key = { it.code }) { lang ->
            LanguagePackRow(
                language = lang,
                isDownloaded = lang.code in downloadedLanguages,
                downloadProgress = downloadingPacks[lang.code],
                onDownload = { viewModel.downloadSingleLanguagePack(lang.code) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = uiText(R.string.ui_delete_the_pack, lang.uiName()),
                        message = uiText(R.string.ui_lines_in_this_language_can_t_be)
                    ) { viewModel.deleteLanguageModel(lang.code) }
                }
            )
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

/**
 * "Preferred latency": how soon subtitles appear. Instant uses a streaming model (words appear
 * while spoken); about 1 second uses a whole-phrase model (text appears when the speaker pauses,
 * with punctuation and far fewer mistakes). Shows the model used for the chosen latency.
 */
@Composable
fun LatencyPreference(
    mode: RecognitionMode,
    modelName: String,
    isModelInstalled: Boolean,
    onSelect: (RecognitionMode) -> Unit,
    onOpenModels: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(uiText(R.string.ui_preferred_latency), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                RecognitionMode.SPEED to uiText(R.string.ui_instant),
                RecognitionMode.ACCURACY to uiText(R.string.ui_about_1_second)
            ).forEach { (option, label) ->
                androidx.compose.material3.FilterChip(
                    selected = mode == option,
                    onClick = { onSelect(option) },
                    label = { Text(label) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("latency_${option.name.lowercase()}")
                )
            }
        }
        Text(
            text = if (mode == RecognitionMode.SPEED) {
                uiText(R.string.ui_words_appear_while_they_are_spoken_quickest)
            } else {
                uiText(R.string.ui_text_appears_sentence_by_sentence_usually_within)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Icon(
                imageVector = if (isModelInstalled) Icons.Default.CheckCircle else Icons.Default.CloudDownload,
                contentDescription = null,
                tint = if (isModelInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isModelInstalled) uiText(R.string.ui_model, modelName) else uiText(R.string.ui_model_not_downloaded, modelName),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            if (!isModelInstalled && onOpenModels != null) {
                androidx.compose.material3.TextButton(onClick = onOpenModels) { Text(uiText(R.string.ui_get_it)) }
            }
        }
    }
}

@Composable
private fun VoskModelsCard(models: List<com.example.asr.VoskLocalModel>, selectedId: String?, isImporting: Boolean, errorMessage: String?, onImport: () -> Unit, onSelect: (String?) -> Unit, onDelete: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().testTag("vosk_models_card"), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(uiText(R.string.ui_vosk_models), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(uiText(R.string.ui_import_a_downloaded_zip_model_from_your), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(10.dp))
            if (models.isEmpty()) Text(uiText(R.string.ui_no_local_vosk_models_imported_yet), style = MaterialTheme.typography.bodyMedium)
            models.forEach { model ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text(if (selectedId == model.id) uiText(R.string.ui_in_use) else uiText(R.string.ui_imported_locally), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (selectedId != model.id) OutlinedButton(onClick = { onSelect(model.id) }) { Text(uiText(R.string.ui_use)) }
                    IconButton(onClick = { onDelete(model.id) }) { Icon(Icons.Default.DeleteOutline, contentDescription = uiText(R.string.ui_delete_vosk_model), tint = MaterialTheme.colorScheme.error) }
                }
            }
            if (selectedId != null) OutlinedButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.ui_switch_back_to_sherpa_onnx_models)) }
            Button(onClick = onImport, enabled = !isImporting, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                if (isImporting) { CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(modifier = Modifier.width(8.dp)); Text(uiText(R.string.ui_importing_zip)) } else Text(uiText(R.string.ui_import_vosk_zip_model))
            }
            if (errorMessage != null) Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
@Composable
private fun StorageSummary(freeMb: Long) {
    val low = freeMb in 1 until 500
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("storage_overview_card")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Storage,
                contentDescription = null,
                tint = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = if (freeMb > 0) uiText(R.string.ui_free_on_this_device, formatMb(freeMb)) else uiText(R.string.ui_checking_free_space),
                style = MaterialTheme.typography.bodyMedium,
                color = if (low) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String, subtitle: String) {
    Column(modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, start = 28.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeechModelCard(
    model: AsrModelConfig,
    // The model transcribing right now
    isInUse: Boolean,
    // Latency name when this is the model kept for the other latency, else null
    pickedForOtherLatency: String?,
    // Latency name when using this model also switches the latency, else null
    switchesLatencyTo: String?,
    isInstalled: Boolean,
    downloadState: ModelDownloadState?,
    errorMessage: String?,
    isDownloadingThis: Boolean,
    anotherDownloadRunning: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    val isActive = isInUse
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("asr_card_${model.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LanguageBadge(text = if (model.isMultilingual) uiText(R.string.ui_all_languages_badge) else model.languageCode.uppercase())
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = model.uiName(),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (isActive) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Pill(text = uiText(R.string.ui_in_use), container = MaterialTheme.colorScheme.primary, content = MaterialTheme.colorScheme.onPrimary)
                        } else if (pickedForOtherLatency != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Pill(
                                text = uiText(R.string.ui_kept_for, pickedForOtherLatency),
                                container = MaterialTheme.colorScheme.secondaryContainer,
                                content = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    Text(
                        text = model.uiLanguages().joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Text(
                text = model.uiDescription(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                InfoChip(uiText(R.string.ui_download, formatMb(model.totalSizeBytes / (1024L * 1024L))))
                InfoChip(uiText(R.string.ui_mb_memory, model.memoryMb))
                if (model.hasPunctuation) InfoChip(uiText(R.string.ui_punctuation))
                if (model.license != "Apache-2.0") InfoChip(model.license)
            }

            // Status and actions
            when {
                isDownloadingThis && downloadState is ModelDownloadState.Downloading -> {
                    ProgressBlock(
                        progress = downloadState.progress,
                        left = uiText(R.string.ui_of_mb, downloadState.bytesDownloaded / (1024 * 1024), downloadState.totalBytes / (1024 * 1024)),
                        right = "${(downloadState.progress * 100).toInt()}%"
                    )
                }
                isDownloadingThis && downloadState is ModelDownloadState.Extracting -> {
                    ProgressBlock(
                        progress = downloadState.progress,
                        left = uiText(R.string.ui_unpacking_big_models_can_take_a_few),
                        right = "${(downloadState.progress * 100).toInt()}%"
                    )
                }
                isInstalled -> Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isActive) uiText(R.string.ui_installed_transcribing_with_this_model) else uiText(R.string.ui_installed),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_asr_${model.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = uiText(R.string.ui_delete_model, model.uiName()),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    if (!isActive) {
                        OutlinedButton(
                            onClick = onSelect,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("select_asr_${model.id}")
                        ) {
                            Text(
                                if (switchesLatencyTo != null) uiText(R.string.ui_use_this_model_switches_to, switchesLatencyTo)
                                else uiText(R.string.ui_use_this_model)
                            )
                        }
                    }
                }
                else -> {
                    Button(
                        onClick = onDownload,
                        enabled = !anotherDownloadRunning,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .testTag("download_asr_${model.id}"),
                        contentPadding = ButtonDefaults.ButtonWithIconContentPadding
                    ) {
                        Icon(
                            imageVector = Icons.Default.CloudDownload,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (anotherDownloadRunning) uiText(R.string.ui_another_download_is_running) else uiText(R.string.ui_download_a479c9))
                    }
                }
            }

            if (errorMessage != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun LanguagePackRow(
    language: SupportedLanguage,
    isDownloaded: Boolean,
    downloadProgress: Int?,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lang_pack_${language.code}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = language.flagEmoji, fontSize = 22.sp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = language.uiName(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                when {
                    downloadProgress != null -> CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp
                    )
                    isDownloaded -> {
                        Text(
                            text = uiText(R.string.ui_installed),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_lang_${language.code}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = uiText(R.string.ui_delete_pack, language.uiName()),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    else -> OutlinedButton(
                        onClick = onDownload,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("download_lang_${language.code}")
                    ) { Text(uiText(R.string.ui_download_a479c9)) }
                }
            }
            if (downloadProgress != null) {
                LinearProgressIndicator(
                    progress = { (downloadProgress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 2.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

@Composable
private fun LanguageBadge(text: String) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun Pill(text: String, container: Color, content: Color) {
    Surface(shape = RoundedCornerShape(50), color = container) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = content,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun InfoChip(text: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ProgressBlock(progress: Float?, left: String, right: String) {
    Column(modifier = Modifier.padding(top = 10.dp)) {
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        } else {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(left, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(right, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private fun formatMb(mb: Long): String =
    if (mb >= 1024) String.format(java.util.Locale.US, uiText(R.string.ui_1f_gb), mb / 1024f) else uiText(R.string.ui_mb, mb)
