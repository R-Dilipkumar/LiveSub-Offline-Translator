package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.i18n.uiLanguageName
import com.example.i18n.uiText
import com.example.service.DownloadService
import com.example.translate.MissingPacks
import com.example.translate.Translator
import com.example.translate.VoxNexusModel
import com.example.ui.components.ChoiceChip

private const val GOOGLE_PACK_MB = 30

fun sizeMb(viewModel: AudioTranslatorViewModel, missing: MissingPacks): Long = when (missing.translator) {
    Translator.VOXNEXUS -> VoxNexusModel.totalSizeBytes / (1024L * 1024L)
    Translator.FIREFOX -> missing.languages.sumOf { viewModel.firefoxPacks.bytesToDownload(it) } / (1024L * 1024L)
    Translator.GOOGLE -> missing.languages.size * GOOGLE_PACK_MB.toLong()
}

fun download(viewModel: AudioTranslatorViewModel, missing: MissingPacks) = when (missing.translator) {
    // Installed but switched off: only switched on
    Translator.VOXNEXUS -> if (viewModel.isTranslatorInstalled.value) viewModel.preferTranslator(Translator.VOXNEXUS) else viewModel.downloadModel(VoxNexusModel)
    Translator.FIREFOX -> {
        missing.languages.forEach { viewModel.firefoxPacks.download(it) }
        DownloadService.start(viewModel.getApplication())
    }
    Translator.GOOGLE -> missing.languages.forEach { viewModel.googlePacks.download(it) }
}

/** How far the download of [missing] is, or null when it isn't running. */
@Composable
fun translationDownload(viewModel: AudioTranslatorViewModel, missing: MissingPacks): String? {
    val googlePacks by viewModel.googlePacks.downloading.collectAsStateWithLifecycle()
    val firefoxPacks by viewModel.firefoxPacks.downloading.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    return when (missing.translator) {
        Translator.VOXNEXUS -> if (activeDownloadId == VoxNexusModel.id) downloadLabel(downloadState) else null
        Translator.FIREFOX -> firefoxPacks.filterKeys { it in missing.languages }.values.minOrNull()?.let { uiText(R.string.downloading_percent, it) }
        // ML Kit doesn't say how far it is
        Translator.GOOGLE -> if (missing.languages.any { it in googlePacks }) uiText(R.string.downloading_dots) else null
    }
}

@Composable
fun translationError(viewModel: AudioTranslatorViewModel, missing: MissingPacks): String? {
    val googleErrors by viewModel.googlePacks.errors.collectAsStateWithLifecycle()
    val firefoxErrors by viewModel.firefoxPacks.errors.collectAsStateWithLifecycle()
    val errors = when (missing.translator) {
        Translator.VOXNEXUS -> emptyMap()
        Translator.FIREFOX -> firefoxErrors
        Translator.GOOGLE -> googleErrors
    }
    return missing.languages.firstNotNullOfOrNull { errors[it] }
}

/** The translators that have the chosen languages. One tap uses another one, and gets it if it isn't here yet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TranslatorLine(viewModel: AudioTranslatorViewModel) {
    val source by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    val preferred by viewModel.translators.preferred.collectAsStateWithLifecycle()
    val spoken = if (source.isAutoDetect) heardCode else source.code
    val missing = missingPerTranslator(viewModel, spoken, target.code)
    if (missing.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("translator_line")
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(uiText(R.string.translator), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(uiText(R.string.translator_best), isSelected = preferred == null, modifier = Modifier.testTag("translator_BEST")) { viewModel.preferTranslator(null) }
                // Always in the same place, whichever is chosen
                for (translator in Translator.entries.filter { it in missing }) {
                    TranslatorChip(viewModel, translator, missing[translator], isSelected = preferred == translator)
                }
            }
            val error = missing[preferred]?.let { translationError(viewModel, it) }
            Text(
                text = error ?: translatorHelp(preferred, missing, spoken, target.code),
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("translator_help")
            )
        }
    }
}

/** Every translator with both languages, the one used first in front, and what it still needs (null: nothing). */
@Composable
private fun missingPerTranslator(viewModel: AudioTranslatorViewModel, spoken: String?, target: String): Map<Translator, MissingPacks?> {
    // Read here so the line follows downloads, deletes and the choice
    val googlePacks by viewModel.googlePacks.downloaded.collectAsStateWithLifecycle()
    val firefoxPacks by viewModel.firefoxPacks.installed.collectAsStateWithLifecycle()
    val isVoxNexusInstalled by viewModel.isTranslatorInstalled.collectAsStateWithLifecycle()
    val usesVoxNexus by viewModel.usesTranslator.collectAsStateWithLifecycle()
    val preferred by viewModel.translators.preferred.collectAsStateWithLifecycle()
    return remember(googlePacks, firefoxPacks, isVoxNexusInstalled, usesVoxNexus, preferred, spoken, target) {
        viewModel.translators.inOrder(spoken, target).associateWith { viewModel.translators.missingFor(it, spoken, target) }
    }
}

@Composable
private fun TranslatorChip(viewModel: AudioTranslatorViewModel, translator: Translator, needs: MissingPacks?, isSelected: Boolean) {
    // A switched-off VoxNexus is here already
    val isInstalled by viewModel.isTranslatorInstalled.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val toDownload = needs?.takeUnless { translator == Translator.VOXNEXUS && isInstalled }
    val state = toDownload?.let { translationDownload(viewModel, it) ?: formatMb(sizeMb(viewModel, it)) }
    ChoiceChip(
        label = if (state == null) translator.label else uiText(R.string.translator_with_state, translator.label, state),
        isSelected = isSelected,
        modifier = Modifier.testTag("translator_${translator.name}"),
        // One model at a time
        enabled = translator != Translator.VOXNEXUS || toDownload == null || activeDownloadId == null
    ) {
        viewModel.preferTranslator(translator)
        toDownload?.let { download(viewModel, it) }
    }
}

private fun translatorHelp(preferred: Translator?, missing: Map<Translator, MissingPacks?>, spoken: String?, target: String): String {
    val ready = missing.filterValues { it == null }.keys.toList()
    // VoxNexus does whole sentences; the next one helps while someone is still speaking
    val used = if (ready.firstOrNull() == Translator.VOXNEXUS) ready.take(2) else ready.take(1)
    val names = used.joinToString(uiText(R.string.list_and)) { it.label }
    return when {
        preferred != null && preferred !in missing -> {
            val lacking = uiText(R.string.translator_lacks, preferred.label, listOfNotNull(spoken, target).joinToString(uiText(R.string.list_and), transform = ::uiLanguageName))
            if (used.isEmpty()) lacking else lacking + " " + uiText(R.string.translator_now, names)
        }
        spoken == null -> uiText(R.string.translator_depends)
        used.isEmpty() -> uiText(R.string.translator_none_ready)
        preferred != null && missing[preferred] != null -> uiText(R.string.translator_until_then, preferred.label, names)
        else -> uiText(R.string.translator_now, names)
    }
}
