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
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.RecognitionMode
import com.example.translate.SupportedLanguage
import com.google.mlkit.nl.translate.TranslateLanguage
import androidx.compose.material3.FilledTonalButton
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
    var groupsShowingAll by rememberSaveable { mutableStateOf(emptySet<RecognitionMode>()) }
    // Your languages first, then installed packs; the order is fixed while the screen is open,
    // so rows don't jump
    val packLanguages = remember {
        val chosen = setOf(viewModel.sourceLanguage.value.code, viewModel.targetLanguage.value.code)
        viewModel.subtitleLanguages.sortedWith(compareBy({ it.code !in chosen }, { it.code !in viewModel.downloadedLanguages.value }))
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
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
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
                title = "Speech models",
                subtitle = "They turn speech into text on your phone. One is used at a time, and each latency remembers its own."
            )
            StorageSummary(freeMb = availableStorageMb)
        }

        // Both kinds are listed; using a model of the other kind also switches the latency
        listOf(
            RecognitionMode.ACCURACY to "Whole sentences with the fewest mistakes.",
            RecognitionMode.SPEED to "Words appear while they are spoken, with more mistakes."
        ).sortedBy { it.first != mode }.forEach { (groupMode, about) ->
        val offered = viewModel.modelManager.modelsFor(groupMode).filter { !it.isRetired || it.id in readyModelIds }
        // What is on the phone, in use or downloading always shows; the rest only if it hears the language
        val (forYou, others) = offered.partition {
            spoken.isAutoDetect || it.understands(spoken.code) || it.id in readyModelIds ||
                it.id == selectedAsrModel.id || it.id == activeDownloadId || it.id == lastDownloadId || it.id in partialDownloads
        }
        val showsOthers = groupMode in groupsShowingAll
        item(key = "group_${groupMode.name}") {
            Column(modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    text = latencyLabel(groupMode),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = about + if (groupMode == mode) " Your current latency." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!spoken.isAutoDetect && offered.none { it.understands(spoken.code) }) {
                    Text(
                        text = "None of these hears ${spoken.displayName}.",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        items(if (showsOthers) forYou + others else forYou, key = { it.id }) { model ->
            val isDownloadingThis = activeDownloadId == model.id
            val isInstalled = model.id in readyModelIds
            val isChosenForItsLatency = chosenModelIds[model.mode] == model.id
            SpeechModelCard(
                model = model,
                isInUse = selectedVoskId == null && isInstalled && model.mode == mode && model.id == selectedAsrModel.id,
                pickedForOtherLatency = if (isInstalled && isChosenForItsLatency && model.mode != mode) latencyLabel(model.mode) else null,
                switchesLatencyTo = if (model.mode != mode) latencyLabel(model.mode) else null,
                isInstalled = isInstalled,
                downloadState = if (isDownloadingThis) downloadState else null,
                errorMessage = (downloadState as? ModelDownloadState.Error)?.errorMsg
                    ?.takeIf { model.id == lastDownloadId && !isDownloadingThis },
                partialBytes = partialDownloads[model.id] ?: 0L,
                needsDetector = model.id in needsDetectorIds,
                isDownloadingThis = isDownloadingThis,
                anotherDownloadRunning = activeDownloadId != null && !isDownloadingThis,
                onSelect = {
                    viewModel.selectAsrModel(model)
                    android.widget.Toast.makeText(
                        context,
                        if (isCapturing) "${model.name} is used from the next Start"
                        else "Using ${model.name}" + if (model.mode != mode) ", latency: ${latencyLabel(model.mode)}" else "",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onDownload = { viewModel.downloadAsrModel(model) },
                onCancel = { viewModel.cancelModelDownload() },
                onDiscard = { viewModel.discardPartialDownload(model) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = "Delete ${model.name}?",
                        message = "To use it again, you'd download ${formatMb(model.totalSizeBytes / BYTES_PER_MB)} again."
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
                            showsOthers -> "Hide models for other languages"
                            others.size == 1 -> "Show 1 model for other languages"
                            else -> "Show ${others.size} models for other languages"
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
                    val name = voskModels.firstOrNull { it.id == id }?.name ?: "this Vosk model"
                    pendingDelete = DeleteRequest(
                        title = "Delete $name?",
                        message = "LiveSub can't download it again. To use it later, import its ZIP file again."
                    ) { viewModel.deleteVoskModel(id) }
                })
        }
        item {
            SectionHeader(
                title = "Translation packs",
                subtitle = "From Google, about 30 MB each. You need the language you listen to and the one you read. English is built in."
            )
        }

        items(packLanguages, key = { it.code }) { lang ->
            LanguagePackRow(
                language = lang,
                isDownloaded = lang.code in downloadedLanguages,
                isDownloading = lang.code in downloadingPacks,
                errorMessage = packErrors[lang.code],
                onDownload = { viewModel.downloadPacks(listOf(lang.code)) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = "Delete the ${lang.displayName} pack?",
                        message = "Lines in this language can't be translated until you download it again (about 30 MB)."
                    ) { viewModel.deleteLanguagePack(lang.code) }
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
        Text("Preferred latency", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                RecognitionMode.SPEED to "Instant",
                RecognitionMode.ACCURACY to "About 1 second"
            ).forEach { (option, label) ->
                ChoiceChip(label, isSelected = mode == option, modifier = Modifier.testTag("latency_${option.name.lowercase()}")) { onSelect(option) }
            }
        }
        Text(
            text = when (mode) {
                RecognitionMode.SPEED -> "Words appear while they are spoken. Quickest, but mishears more."
                RecognitionMode.ACCURACY -> "Text appears sentence by sentence, usually within a few seconds, with fewer mistakes."
                null -> "Your imported Vosk model is in use. Choosing one of these switches back to a built-in model."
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
                text = if (isModelInstalled) "Model: $modelName" else "Model: $modelName (not downloaded)",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f)
            )
            if (!isModelInstalled && onOpenModels != null) {
                androidx.compose.material3.TextButton(onClick = onOpenModels) { Text("Get it") }
            }
        }
    }
}

@Composable
private fun VoskModelsCard(models: List<com.example.asr.VoskLocalModel>, selectedId: String?, isImporting: Boolean, errorMessage: String?, onImport: () -> Unit, onSelect: (String?) -> Unit, onDelete: (String) -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("vosk_models_card")) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Your own Vosk model", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("For a language missing above: download a small model as a ZIP from alphacephei.com/vosk/models, then import it here.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(10.dp))
            models.forEach { model ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        if (selectedId == model.id) Text("In use", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (selectedId != model.id) OutlinedButton(onClick = { onSelect(model.id) }) { Text("Use") }
                    IconButton(onClick = { onDelete(model.id) }) { Icon(Icons.Default.DeleteOutline, contentDescription = "Delete ${model.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            if (selectedId != null) OutlinedButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) { Text("Use the built-in models instead") }
            OutlinedButton(onClick = onImport, enabled = !isImporting, modifier = Modifier.testTag("import_vosk")) {
                if (isImporting) { CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(modifier = Modifier.width(8.dp)); Text("Importing…") } else Text("Import a ZIP")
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
        text = "${formatMb(freeMb)} free on this phone" + if (isLow) ", too little for most models" else "",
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
                    Text(text = model.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    ModelLanguages(model)
                }
                Spacer(modifier = Modifier.width(8.dp))
                when {
                    isDownloadingThis -> Unit
                    isInUse -> Text(
                        "In use",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    isInstalled -> OutlinedButton(
                        onClick = onSelect,
                        modifier = Modifier.semantics { contentDescription = "Use ${model.name}" }.testTag("select_asr_${model.id}")
                    ) { Text("Use") }
                    else -> FilledTonalButton(
                        onClick = onDownload,
                        enabled = !anotherDownloadRunning,
                        contentPadding = PaddingValues(start = 12.dp, end = 16.dp),
                        modifier = Modifier
                            .semantics {
                                contentDescription = "Download ${model.name}, $size" +
                                    if (anotherDownloadRunning) ". Another download is running" else ""
                            }
                            .testTag("download_asr_${model.id}")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            when {
                                needsDetector -> "1 MB"
                                partialBytes > 0 -> "Continue"
                                else -> size
                            }
                        )
                    }
                }
                if (isInstalled) {
                    IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_asr_${model.id}")) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete ${model.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            val note = when {
                isDownloadingThis -> null
                needsDetector -> "Almost there: a small shared part is missing."
                partialBytes > 0 -> "${formatMb(partialBytes / BYTES_PER_MB)} of $size downloaded."
                pickedForOtherLatency != null -> "Your model for $pickedForOtherLatency."
                switchesLatencyTo != null && isInstalled -> "Using it switches Preferred latency to $switchesLatencyTo."
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))

            if (isDownloadingThis && downloadState is ModelDownloadState.Downloading) {
                ProgressBlock(
                    progress = downloadState.progress,
                    label = "${downloadState.bytesDownloaded / BYTES_PER_MB} of ${downloadState.totalBytes / BYTES_PER_MB} MB" +
                        if (downloadState.isWaiting) ". Waiting for the internet…" else "",
                    onCancel = onCancel
                )
            } else if (isDownloadingThis && downloadState is ModelDownloadState.Extracting) {
                ProgressBlock(
                    progress = downloadState.progress,
                    label = "Unpacking, ${(downloadState.progress * 100).toInt()}%. Big models take a few minutes.",
                    onCancel = onCancel
                )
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
                    .clickable(onClickLabel = if (showsDetails) "Hide details" else "Show details") { showsDetails = !showsDetails }
                    .testTag("details_asr_${model.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Details", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(
                    if (showsDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            if (showsDetails) {
                Column(modifier = Modifier.padding(end = 6.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(model.description, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "$size to download, about ${model.memoryMb} MB of memory while listening. " +
                            (if (model.hasPunctuation) "Writes punctuation. " else "Writes no punctuation. ") +
                            "License: ${model.license}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (partialBytes > 0 && !isDownloadingThis) {
                        TextButton(onClick = onDiscard, modifier = Modifier.testTag("discard_asr_${model.id}")) {
                            Text("Delete the unfinished download")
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
                    text = language.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f)
                )
                when {
                    isDownloading -> {
                        Text("Downloading", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(modifier = Modifier.width(10.dp))
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp).height(48.dp))
                    }
                    isDownloaded && language.code == TranslateLanguage.ENGLISH -> Text(
                        text = "Built in",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp, top = 14.dp, bottom = 14.dp)
                    )
                    isDownloaded -> {
                        Text(
                            text = "Installed",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_lang_${language.code}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Delete the ${language.displayName} pack",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    else -> TextButton(
                        onClick = onDownload,
                        modifier = Modifier
                            .semantics { contentDescription = "Download the ${language.displayName} pack" }
                            .testTag("download_lang_${language.code}")
                    ) { Text("Download") }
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
            TextButton(onClick = onCancel, modifier = Modifier.testTag("cancel_download")) { Text("Cancel") }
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
    val shown = if (isLong && !isOpen) model.languages.take(LANGUAGES_SHOWN) else model.languages
    Text(
        text = shown.joinToString(", ") + if (isLong && !isOpen) " and ${model.languages.size - LANGUAGES_SHOWN} more" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (isLong) Modifier.clickable(onClickLabel = if (isOpen) "Show fewer languages" else "Show all languages") { isOpen = !isOpen } else Modifier
    )
}
