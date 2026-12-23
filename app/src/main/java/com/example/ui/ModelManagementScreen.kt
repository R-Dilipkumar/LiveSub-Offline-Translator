package com.example.ui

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.asr.AsrModelConfig
import com.example.asr.ModelDownloadState
import com.example.asr.RecognitionMode
import com.example.translate.SupportedLanguage
import com.google.mlkit.nl.translate.TranslateLanguage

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
    // Installed packs first; the order is fixed while the screen is open, so rows don't jump
    val packLanguages = remember {
        viewModel.subtitleLanguages.sortedBy { it.code !in viewModel.downloadedLanguages.value }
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
            Spacer(modifier = Modifier.height(4.dp))
            StorageSummary(freeMb = availableStorageMb)
        }

        item {
            SectionHeader(
                icon = Icons.Default.Mic,
                title = "Speech recognition",
                subtitle = "The app transcribes with one model at a time: the one marked In use. " +
                    "Each latency keeps its own model. Downloading a model doesn't switch to it."
            )
        }

        // Both kinds are listed; using a model of the other kind also switches the latency
        listOf(
            RecognitionMode.SPEED to "Instant (live words)",
            RecognitionMode.ACCURACY to "About 1 second (whole phrases, most accurate)"
        ).forEach { (groupMode, groupTitle) ->
        item(key = "group_${groupMode.name}") {
            Column(modifier = Modifier.padding(top = 6.dp, start = 4.dp)) {
                Text(
                    text = groupTitle + if (groupMode == mode) "  ·  your latency" else "",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (groupMode == mode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (groupMode != mode) {
                    Text(
                        text = "Using one of these also switches Preferred latency to ${latencyLabel(groupMode)}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        items(
            viewModel.modelManager.modelsFor(groupMode).filter { !it.isRetired || it.id in readyModelIds },
            key = { it.id }
        ) { model ->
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
                        if (isCapturing) "${model.name} · ${latencyLabel(model.mode)} will be used the next time you press Start"
                        else "Now transcribing with ${model.name} · ${latencyLabel(model.mode)}",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                },
                onDownload = { viewModel.downloadAsrModel(model) },
                onCancel = { viewModel.cancelModelDownload() },
                onDiscard = { viewModel.discardPartialDownload(model) },
                onDelete = {
                    pendingDelete = DeleteRequest(
                        title = "Delete ${model.name}?",
                        message = "It is removed from this phone. To use it again you have to download it again."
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
                    val name = voskModels.firstOrNull { it.id == id }?.name ?: "this Vosk model"
                    pendingDelete = DeleteRequest(
                        title = "Delete $name?",
                        message = "LiveSub can't download it again. To use it later, import its ZIP file again."
                    ) { viewModel.deleteVoskModel(id) }
                })
        }
        item {
            SectionHeader(
                icon = Icons.Default.Translate,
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            listOf(
                RecognitionMode.SPEED to "Instant",
                RecognitionMode.ACCURACY to "About 1 second"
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
                tint = if (isModelInstalled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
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
    Card(modifier = Modifier.fillMaxWidth().testTag("vosk_models_card"), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text("Vosk models", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Import a downloaded ZIP model from your device. Runs fully offline.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(10.dp))
            if (models.isEmpty()) Text("No local Vosk models imported yet.", style = MaterialTheme.typography.bodyMedium)
            models.forEach { model ->
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                        Text(if (selectedId == model.id) "In use" else "Imported locally", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    if (selectedId != model.id) OutlinedButton(onClick = { onSelect(model.id) }) { Text("Use") }
                    IconButton(onClick = { onDelete(model.id) }) { Icon(Icons.Default.DeleteOutline, contentDescription = "Delete Vosk model", tint = MaterialTheme.colorScheme.error) }
                }
            }
            if (selectedId != null) OutlinedButton(onClick = { onSelect(null) }, modifier = Modifier.fillMaxWidth()) { Text("Use the built-in models instead") }
            Button(onClick = onImport, enabled = !isImporting, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                if (isImporting) { CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(modifier = Modifier.width(8.dp)); Text("Importing ZIP…") } else Text("Import Vosk ZIP model")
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
                text = if (freeMb > 0) "${formatMb(freeMb)} free on this device" else "Checking free space…",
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
                LanguageBadge(text = if (model.isMultilingual) "ALL" else model.languageCode.uppercase())
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = model.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (isActive) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Pill(text = "In use", container = MaterialTheme.colorScheme.primary, content = MaterialTheme.colorScheme.onPrimary)
                        } else if (pickedForOtherLatency != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            Pill(
                                text = "Kept for $pickedForOtherLatency",
                                container = MaterialTheme.colorScheme.secondaryContainer,
                                content = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    ModelLanguages(model)
                }
            }

            Text(
                text = model.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(top = 8.dp)
            ) {
                InfoChip("Download ${formatMb(model.totalSizeBytes / (1024L * 1024L))}")
                InfoChip("~${model.memoryMb} MB memory")
                if (model.hasPunctuation) InfoChip("Punctuation")
                if (model.license != "Apache-2.0") InfoChip(model.license)
            }

            // Status and actions
            when {
                isDownloadingThis && downloadState is ModelDownloadState.Downloading -> {
                    ProgressBlock(
                        progress = downloadState.progress,
                        left = "${downloadState.bytesDownloaded / (1024 * 1024)} of ${downloadState.totalBytes / (1024 * 1024)} MB",
                        right = "${(downloadState.progress * 100).toInt()}%",
                        onCancel = onCancel
                    )
                }
                isDownloadingThis && downloadState is ModelDownloadState.Extracting -> {
                    ProgressBlock(
                        progress = downloadState.progress,
                        left = "Unpacking. Big models take a few minutes",
                        right = "${(downloadState.progress * 100).toInt()}%",
                        onCancel = onCancel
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
                            text = if (isActive) "Installed · transcribing with this model" else "Installed",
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
                                contentDescription = "Delete ${model.name} model",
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
                                if (switchesLatencyTo != null) "Use this model (switches to $switchesLatencyTo)"
                                else "Use this model"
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
                        Text(
                            when {
                                anotherDownloadRunning -> "Another download is running"
                                needsDetector -> "Download the missing part (1 MB)"
                                partialBytes > 0 -> "Continue (${formatMb(partialBytes / BYTES_PER_MB)} of ${formatMb(model.totalSizeBytes / BYTES_PER_MB)} done)"
                                else -> "Download"
                            }
                        )
                    }
                    if (partialBytes > 0 && !anotherDownloadRunning) {
                        TextButton(onClick = onDiscard, modifier = Modifier.fillMaxWidth().testTag("discard_asr_${model.id}")) {
                            Text("Delete the unfinished download")
                        }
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
    isDownloading: Boolean,
    errorMessage: String?,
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
                    text = language.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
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
                            color = MaterialTheme.colorScheme.primary
                        )
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.testTag("delete_lang_${language.code}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Delete ${language.displayName} pack",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                    else -> OutlinedButton(
                        onClick = onDownload,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("download_lang_${language.code}")
                    ) { Text("Download") }
                }
            }
            if (errorMessage != null) {
                Text(
                    errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 4.dp)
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
private fun ProgressBlock(progress: Float, left: String, right: String, onCancel: () -> Unit) {
    Column(modifier = Modifier.padding(top = 10.dp)) {
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(left, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(right, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.End).testTag("cancel_download")) { Text("Cancel") }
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
