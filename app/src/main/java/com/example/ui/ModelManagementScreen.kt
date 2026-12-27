package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.RecognitionMode
import com.example.i18n.uiText
import com.example.translate.FirefoxCatalog
import com.example.ui.components.ConfirmDialog

/** What the user is about to delete. */
class DeleteRequest(val title: String, val message: String, val onConfirm: () -> Unit)

/** The Models tab: speech models by latency, imported Vosk models, the translation model, and translation packs. */
@Composable
fun ModelManagementScreen(
    viewModel: AudioTranslatorViewModel,
    modifier: Modifier = Modifier
) {
    val mode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val availableStorageMb by viewModel.availableStorageMb.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<DeleteRequest?>(null) }
    pendingDelete?.let { ConfirmDialog(it.title, it.message, uiText(R.string.delete), it.onConfirm, onDismiss = { pendingDelete = null }) }

    // Both kinds are listed, the one in use first; using a model of the other kind also switches the latency
    val groups = listOf(RecognitionMode.ACCURACY, RecognitionMode.SPEED).sortedBy { it != mode }.map { key(it) { speechModelGroup(viewModel, it) } }
    val packs = languagePackList(viewModel)
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("model_management_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            SectionHeader(uiText(R.string.speech_models), uiText(R.string.speech_models_text))
            StorageSummary(freeMb = availableStorageMb)
        }
        groups.forEach { speechModels(viewModel, it, onDelete = { request -> pendingDelete = request }) }
        item { VoskModelsCard(viewModel, onDelete = { pendingDelete = it }) }
        item { SectionHeader(uiText(R.string.translation), uiText(R.string.translation_text)) }
        item(key = "translator_chooser") { TranslatorChooser(viewModel) }
        item(key = "translator_model") { TranslatorModelCard(viewModel, onDelete = { pendingDelete = it }) }
        item { SectionHeader(uiText(R.string.translation_packs), uiText(R.string.translation_packs_text)) }
        if (viewModel.firefoxPacks.catalog.languages.isNotEmpty()) item { FirefoxCredit() }
        languagePacks(viewModel, packs, onDelete = { pendingDelete = it })
        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

@Composable
private fun FirefoxCredit() {
    val links = LocalUriHandler.current
    Column {
        TextButton(onClick = { links.openUri(FirefoxCatalog.PROJECT_URL) }) { Text(uiText(R.string.firefox_credit)) }
        TextButton(onClick = { links.openUri(FirefoxCatalog.ENGINE_URL) }) { Text(uiText(R.string.firefox_engine_credit)) }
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
