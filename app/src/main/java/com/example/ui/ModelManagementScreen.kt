package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.RecognitionMode
import com.example.i18n.UiLocale
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.i18n.uiLanguageName
import com.example.translate.SupportedLanguage
import com.google.mlkit.nl.translate.TranslateLanguage
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import com.example.ui.components.ChoiceChip
import androidx.compose.ui.semantics.contentDescription

private class DeleteRequest(val title: String, val message: String, val onConfirm: () -> Unit)

@Composable
fun ModelManagementScreen(
    viewModel: AudioTranslatorViewModel,
    modifier: Modifier = Modifier
) {
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    val needsDetectorIds by viewModel.needsDetectorIds.collectAsStateWithLifecycle()
    val failedModelIds by viewModel.failedModelIds.collectAsStateWithLifecycle()
    val selectedAsrModel by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val readyModelIds by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val chosenModelIds by viewModel.chosenAsrModelIds.collectAsStateWithLifecycle()
    val lastDownloadId by viewModel.lastDownloadId.collectAsStateWithLifecycle()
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

    val downloadedLanguages by viewModel.downloadedLanguages.collectAsStateWithLifecycle()
    val downloadingPacks by viewModel.downloadingPacks.collectAsStateWithLifecycle()
    val packErrors by viewModel.packErrors.collectAsStateWithLifecycle()
    val spoken by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    // With Auto-Detect, the language it last heard
    val bestForCode = if (spoken.isAutoDetect) heardCode else spoken.code
    var groupsShowingAll by rememberSaveable { mutableStateOf(emptySet<RecognitionMode>()) }
    var showsAllPacks by rememberSaveable { mutableStateOf(false) }
    var packQuery by rememberSaveable { mutableStateOf("") }
    // Your languages first, then installed packs; the order is fixed while the screen is open,
    // so rows don't jump
    val packLanguages = remember {
        val chosen = setOfNotNull(viewModel.sourceLanguage.value.code, viewModel.targetLanguage.value.code, viewModel.heardLanguage.value)
        viewModel.subtitleLanguages.sortedWith(compareBy<SupportedLanguage>({ it.code !in chosen }, { it.code !in viewModel.downloadedLanguages.value }).thenBy(UiLocale.collator()) { it.uiName })
    }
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
                }) { Text(uiText(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text(uiText(R.string.cancel)) } }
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
            SectionHeader(
                title = uiText(R.string.speech_models),
                subtitle = uiText(R.string.speech_models_text)
            )
            StorageSummary(freeMb = availableStorageMb)
        }

        // Both kinds are listed; using a model of the other kind also switches the latency
        listOf(
            RecognitionMode.ACCURACY to uiText(R.string.group_accuracy),
            RecognitionMode.SPEED to uiText(R.string.group_speed)
        ).sortedBy { it.first != mode }.forEach { (groupMode, about) ->
        val offered = viewModel.modelManager.modelsFor(groupMode).filter { !it.isRetired || it.id in readyModelIds }
        fun isOnPhone(model: AsrModelConfig) = model.id in readyModelIds ||
            model.id == selectedAsrModel.id || model.id == activeDownloadId || model.id == lastDownloadId || model.id in partialDownloads
        val best = bestForCode?.let { code ->
            val inUse = offered.firstOrNull { it.id == chosenModelIds[groupMode] && it.id in readyModelIds }
            bestModelFor(code, inUse, viewModel.modelManager.suggestibleModels, groupMode)
        }
        // Always shown: the best one and what is on the phone or downloading. Of the rest, only what
        // hears the chosen language; with Auto-Detect, only what hears more than one.
        val (forYou, others) = offered.partition {
            it.id == best?.id || isOnPhone(it) || if (spoken.isAutoDetect) it.spokenCodes.size > 1 else it.understands(spoken.code)
        }
        val listed = forYou.sortedWith(compareBy({ it.id != best?.id }, { it.id != chosenModelIds[groupMode] || it.id !in readyModelIds }, { !isOnPhone(it) }))
        val showsOthers = groupMode in groupsShowingAll
        item(key = "group_${groupMode.name}") {
            Column(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    text = latencyLabel(groupMode),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (groupMode == mode) uiText(R.string.group_current, about) else about,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!spoken.isAutoDetect && offered.none { it.understands(spoken.code) }) {
                    Text(
                        text = uiText(R.string.group_none_hears, spoken.uiName),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        items(if (showsOthers) listed + others else listed, key = { it.id }) { model ->
            val isDownloadingThis = activeDownloadId == model.id
            val isInstalled = model.id in readyModelIds
            val isChosenForItsLatency = chosenModelIds[model.mode] == model.id
            SpeechModelCard(
                model = model,
                bestFor = if (model.id == best?.id && bestForCode != null) uiLanguageName(bestForCode) else null,
                isInUse = selectedVoskId == null && isInstalled && model.mode == mode && model.id == selectedAsrModel.id,
                pickedForOtherLatency = if (isInstalled && isChosenForItsLatency && model.mode != mode) latencyLabel(model.mode) else null,
                switchesLatencyTo = if (model.mode != mode) latencyLabel(model.mode) else null,
                isInstalled = isInstalled,
                downloadState = if (isDownloadingThis) downloadState else null,
                errorMessage = (downloadState as? ModelDownloadState.Error)?.errorMsg
                    ?.takeIf { model.id == lastDownloadId && !isDownloadingThis },
                partialBytes = partialDownloads[model.id] ?: 0L,
                needsDetector = model.id in needsDetectorIds,
                hasFailedHere = model.id in failedModelIds,
                isDownloadingThis = isDownloadingThis,
                anotherDownloadRunning = activeDownloadId != null && !isDownloadingThis,
                onSelect = {
                    viewModel.selectAsrModel(model)
                    android.widget.Toast.makeText(
                        context,
                        when {
                            isCapturing -> uiText(R.string.model_from_next_start, model.name)
                            model.mode != mode -> uiText(R.string.model_now_used_latency, model.name, latencyLabel(model.mode))
                            else -> uiText(R.string.model_now_used, model.name)
                        },
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onDownload = { viewModel.downloadAsrModel(model) },
                onCancel = { viewModel.cancelModelDownload() },
                onDiscard = { viewModel.discardPartialDownload(model) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = uiText(R.string.delete_question, model.name),
                        message = uiText(R.string.delete_model_text, formatMb(model.totalSizeBytes / BYTES_PER_MB))
                    ) { viewModel.deleteAsrModel(model) }
                }
            )
        }
        if (others.isNotEmpty()) {
            item(key = "others_${groupMode.name}") {
                TextButton(
                    onClick = { groupsShowingAll = if (showsOthers) groupsShowingAll - groupMode else groupsShowingAll + groupMode },
                    modifier = Modifier.testTag("other_models_${groupMode.name.lowercase()}")
                ) {
                    Text(
                        when {
                            spoken.isAutoDetect -> if (showsOthers) uiText(R.string.one_language_hide) else uiText(R.string.one_language_show, others.size)
                            showsOthers -> uiText(R.string.other_models_hide)
                            others.size == 1 -> uiText(R.string.other_models_show_one)
                            else -> uiText(R.string.other_models_show, others.size)
                        }
                    )
                }
            }
        }
        }

        item {
            VoskModelsCard(voskModels, selectedVoskId, voskImporting, voskImportError,
                onImport = { voskZipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                onSelect = { viewModel.selectVoskModel(it) },
                onDelete = { id ->
                    val name = voskModels.firstOrNull { it.id == id }?.name ?: uiText(R.string.this_vosk_model)
                    pendingDelete = DeleteRequest(
                        title = uiText(R.string.delete_question, name),
                        message = uiText(R.string.delete_vosk_text)
                    ) { viewModel.deleteVoskModel(id) }
                })
        }
        item {
            SectionHeader(
                title = uiText(R.string.translation_packs),
                subtitle = uiText(R.string.translation_packs_text)
            )
        }

        // Your languages and what is on the phone; the rest behind the button, with a search
        val ownPacks = packLanguages.filter {
            it.code == spoken.code || it.code == target.code || it.code == heardCode ||
                it.code in downloadedLanguages || it.code in downloadingPacks || it.code in packErrors
        }
        if (showsAllPacks) {
            item(key = "pack_search") {
                OutlinedTextField(
                    value = packQuery,
                    onValueChange = { packQuery = it },
                    placeholder = { Text(uiText(R.string.picker_search)) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().testTag("pack_search")
                )
            }
        }
        val query = packQuery.trim()
        val shownPacks = if (showsAllPacks) packLanguages.filter { it.uiName.contains(query, ignoreCase = true) } else ownPacks
        if (shownPacks.isEmpty()) {
            item(key = "pack_none") {
                Text(uiText(R.string.picker_none, query), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        items(shownPacks, key = { it.code }) { lang ->
            LanguagePackRow(
                language = lang,
                isDownloaded = lang.code in downloadedLanguages,
                isDownloading = lang.code in downloadingPacks,
                errorMessage = packErrors[lang.code],
                onDownload = { viewModel.downloadPacks(listOf(lang.code)) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = uiText(R.string.delete_pack_question, lang.uiName),
                        message = uiText(R.string.delete_pack_text)
                    ) { viewModel.deleteLanguagePack(lang.code) }
                }
            )
        }
        item(key = "all_packs") {
            TextButton(
                onClick = {
                    showsAllPacks = !showsAllPacks
                    packQuery = ""
                },
                modifier = Modifier.testTag("all_packs_button")
            ) { Text(if (showsAllPacks) uiText(R.string.packs_show_fewer) else uiText(R.string.packs_show_all, packLanguages.size)) }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

/**
 * uiText(R.string.preferred_latency): how soon subtitles appear. Instant uses a streaming model (words appear
 * while spoken); about 1 second uses a whole-phrase model (text appears when the speaker pauses,
 * with punctuation and far fewer mistakes). Shows the model used for the chosen latency.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LatencyPreference(
    // Null while an imported Vosk model is used: it has no latency setting
    mode: RecognitionMode?,
    modelName: String,
    isModelInstalled: Boolean,
    onSelect: (RecognitionMode) -> Unit,
    onOpenModels: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(uiText(R.string.preferred_latency), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                RecognitionMode.SPEED to uiText(R.string.latency_instant),
                RecognitionMode.ACCURACY to uiText(R.string.latency_second)
            ).forEach { (option, label) ->
                ChoiceChip(label, isSelected = mode == option, modifier = Modifier.testTag("latency_${option.name.lowercase()}")) { onSelect(option) }
            }
        }
        Text(
            text = when (mode) {
                RecognitionMode.SPEED -> uiText(R.string.latency_instant_text)
                RecognitionMode.ACCURACY -> uiText(R.string.latency_second_text)
                null -> uiText(R.string.latency_vosk_text)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Icon(
                imageVector = if (isModelInstalled) Icons.Default.CheckCircle else Icons.Default.CloudDownload,
                contentDescription = null,
                tint = if (isModelInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (isModelInstalled) uiText(R.string.model_name, modelName) else uiText(R.string.model_name_missing, modelName),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            if (!isModelInstalled && onOpenModels != null) {
                androidx.compose.material3.TextButton(onClick = onOpenModels) { Text(uiText(R.string.get_it)) }
            }
        }
    }
}

@Composable
private fun VoskModelsCard(models: List<com.example.asr.VoskLocalModel>, selectedId: String?, isImporting: Boolean, errorMessage: String?, onImport: () -> Unit, onSelect: (String?) -> Unit, onDelete: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("vosk_models_card")) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(uiText(R.string.vosk_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(uiText(R.string.vosk_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(10.dp))
            models.forEach { model ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        if (selectedId == model.id) Text(uiText(R.string.in_use), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (selectedId != model.id) OutlinedButton(onClick = { onSelect(model.id) }) { Text(uiText(R.string.use)) }
                    IconButton(onClick = { onDelete(model.id) }) { Icon(Icons.Default.DeleteOutline, contentDescription = uiText(R.string.delete_name, model.name), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            if (selectedId != null) OutlinedButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.use_built_in)) }
            OutlinedButton(onClick = onImport, enabled = !isImporting, modifier = Modifier.testTag("import_vosk")) {
                if (isImporting) { CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(modifier = Modifier.width(8.dp)); Text(uiText(R.string.importing)) } else Text(uiText(R.string.import_zip))
            }
            if (errorMessage != null) Text(errorMessage, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
@Composable
private fun StorageSummary(freeMb: Long) {
    if (freeMb <= 0) return
    val isLow = freeMb < 500
    Text(
        text = if (isLow) uiText(R.string.storage_low, formatMb(freeMb)) else uiText(R.string.storage_free, formatMb(freeMb)),
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
        color = if (isLow) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 6.dp).testTag("storage_overview_card")
    )
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp)
        )
    }
}

@Composable
private fun SpeechModelCard(
    model: AsrModelConfig,
    // Name of the language this is the best model for at its latency, else null
    bestFor: String?,
    // The model transcribing right now
    isInUse: Boolean,
    // Latency name when this is the model kept for the other latency, else null
    pickedForOtherLatency: String?,
    // Latency name when using this model also switches the latency, else null
    switchesLatencyTo: String?,
    isInstalled: Boolean,
    downloadState: ModelDownloadState?,
    errorMessage: String?,
    // Already downloaded part of an interrupted download
    partialBytes: Long,
    // Complete, except for the small shared speech detector
    needsDetector: Boolean,
    // The last file fetched for it didn't work on this phone
    hasFailedHere: Boolean,
    isDownloadingThis: Boolean,
    anotherDownloadRunning: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDiscard: () -> Unit,
    onDelete: () -> Unit
) {
    var showsDetails by rememberSaveable(model.id) { mutableStateOf(false) }
    val size = formatMb(model.totalSizeBytes / BYTES_PER_MB)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("asr_card_${model.id}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (isInUse) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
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
                Spacer(modifier = Modifier.width(8.dp))
                when {
                    isDownloadingThis -> Unit
                    isInUse -> Text(
                        uiText(R.string.in_use),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    isInstalled -> OutlinedButton(
                        onClick = onSelect,
                        modifier = Modifier.semantics { contentDescription = uiText(R.string.use_model, model.name) }.testTag("select_asr_${model.id}")
                    ) { Text(uiText(R.string.use)) }
                    else -> FilledTonalButton(
                        onClick = onDownload,
                        enabled = !anotherDownloadRunning,
                        contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
                        modifier = Modifier
                            .semantics {
                                contentDescription = if (anotherDownloadRunning) uiText(R.string.download_name_busy, model.name, size)
                                    else uiText(R.string.download_name, model.name, size)
                            }
                            .testTag("download_asr_${model.id}")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                needsDetector -> uiText(R.string.one_mb)
                                partialBytes > 0 -> uiText(R.string.continue_short)
                                else -> size
                            }
                        )
                    }
                }
                if (isInstalled) {
                    IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_asr_${model.id}")) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = uiText(R.string.delete_name, model.name),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val note = when {
                isDownloadingThis -> null
                needsDetector -> uiText(R.string.note_detector)
                hasFailedHere && !isInstalled -> uiText(R.string.note_failed_here)
                partialBytes > 0 -> uiText(R.string.note_partial, formatMb(partialBytes / BYTES_PER_MB), size)
                pickedForOtherLatency != null -> uiText(R.string.note_other_latency, pickedForOtherLatency)
                switchesLatencyTo != null && isInstalled -> uiText(R.string.note_switches, switchesLatencyTo)
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))

            if (isDownloadingThis && downloadState is ModelDownloadState.Downloading) {
                ProgressBlock(
                    progress = downloadState.progress,
                    label = if (downloadState.isWaiting) uiText(R.string.progress_waiting, downloadState.bytesDownloaded / BYTES_PER_MB, downloadState.totalBytes / BYTES_PER_MB)
                        else uiText(R.string.progress_mb, downloadState.bytesDownloaded / BYTES_PER_MB, downloadState.totalBytes / BYTES_PER_MB),
                    onCancel = onCancel
                )
            } else if (isDownloadingThis && downloadState is ModelDownloadState.Extracting) {
                ProgressBlock(
                    progress = downloadState.progress,
                    label = uiText(R.string.progress_unpacking, (downloadState.progress * 100).toInt()),
                    onCancel = onCancel
                )
            } else if (isDownloadingThis && downloadState is ModelDownloadState.Testing) {
                ProgressBlock(progress = 1f, label = uiText(R.string.testing_model), onCancel = onCancel)
            }

            if (errorMessage != null) {
                Row(modifier = Modifier.padding(top = 6.dp, end = 6.dp)) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClickLabel = if (showsDetails) uiText(R.string.hide_details) else uiText(R.string.show_details)) { showsDetails = !showsDetails }
                    .testTag("details_asr_${model.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(uiText(R.string.details), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(
                    if (showsDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            if (showsDetails) {
                Column(modifier = Modifier.padding(end = 6.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(uiText(model.about), style = MaterialTheme.typography.bodySmall)
                    Text(
                        if (model.hasPunctuation) uiText(R.string.details_punctuation, size, model.memoryMb, model.license)
                        else uiText(R.string.details_no_punctuation, size, model.memoryMb, model.license),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (partialBytes > 0 && !isDownloadingThis) {
                        TextButton(onClick = onDiscard, modifier = Modifier.testTag("discard_asr_${model.id}")) {
                            Text(uiText(R.string.discard_download))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguagePackRow(
    language: SupportedLanguage,
    isDownloaded: Boolean,
    isDownloading: Boolean,
    errorMessage: String?,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().testTag("lang_pack_${language.code}")) {
        Column {
            Row(modifier = Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = language.uiName,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                when {
                    isDownloading -> {
                        Text(uiText(R.string.downloading), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(10.dp))
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp).height(48.dp))
                    }
                    isDownloaded && language.code == TranslateLanguage.ENGLISH -> Text(
                        text = uiText(R.string.built_in),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp, top = 14.dp, bottom = 14.dp)
                    )
                    isDownloaded -> {
                        Text(
                            text = uiText(R.string.installed),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_lang_${language.code}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = uiText(R.string.delete_pack, language.uiName),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    else -> TextButton(
                        onClick = onDownload,
                        modifier = Modifier
                            .semantics { contentDescription = uiText(R.string.download_the_pack, language.uiName) }
                            .testTag("download_lang_${language.code}")
                    ) { Text(uiText(R.string.download)) }
                }
            }
            if (errorMessage != null) {
                Text(
                    errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ProgressBlock(progress: Float, label: String, onCancel: () -> Unit) {
    Column(modifier = Modifier.padding(top = 8.dp, end = 6.dp)) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onCancel, modifier = Modifier.testTag("cancel_download")) { Text(uiText(R.string.cancel)) }
        }
    }
}

private const val BYTES_PER_MB = 1024L * 1024L
private const val LANGUAGES_SHOWN = 6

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
