package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.asr.ModelCatalog
import com.example.R
import com.example.asr.AsrModelConfig
import com.example.asr.RecognitionMode
import com.example.i18n.uiLanguageName
import com.example.i18n.uiName
import com.example.i18n.uiText

/** The models of one latency, as the Models tab lists them. */
class SpeechModelGroup(
    val mode: RecognitionMode,
    val isCurrent: Boolean,
    // The best one for the spoken language, and that language's name
    val best: AsrModelConfig?,
    val bestFor: String?,
    // The spoken language when no model of this latency hears it
    val unheardLanguage: String?,
    val listed: List<AsrModelConfig>,
    // Models that don't hear the spoken language (with Auto-Detect: that hear only one)
    val others: List<AsrModelConfig>,
    val isAutoDetect: Boolean,
    val showsOthers: Boolean,
    val onToggleOthers: () -> Unit
)

@Composable
fun speechModelGroup(viewModel: AudioTranslatorViewModel, mode: RecognitionMode): SpeechModelGroup {
    val installed by viewModel.readyModelIds.collectAsStateWithLifecycle()
    val chosenIds by viewModel.chosenAsrModelIds.collectAsStateWithLifecycle()
    val selected by viewModel.selectedAsrModel.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val lastDownloadId by viewModel.lastDownloadId.collectAsStateWithLifecycle()
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    val currentMode by viewModel.recognitionMode.collectAsStateWithLifecycle()
    val spoken by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    var showsOthers by rememberSaveable(mode) { mutableStateOf(false) }

    val offered = ModelCatalog.modelsFor(mode).filter { !it.isRetired || it.id in installed }
    val onPhone = installed + partialDownloads.keys + setOfNotNull(selected.id, activeDownloadId, lastDownloadId)
    val inUse = offered.firstOrNull { it.id == chosenIds[mode] && it.id in installed }
    // With Auto-Detect, the language it last heard
    val bestForCode = if (spoken.isAutoDetect) heardCode else spoken.code
    val best = bestForCode?.let { bestModelFor(it, inUse, viewModel.suggestibleModels, mode) }
    // Always shown: the best one and what is on the phone or downloading. Of the rest, only what
    // hears the chosen language; with Auto-Detect, only what hears more than one.
    val (forYou, others) = offered.partition {
        it.id == best?.id || it.id in onPhone || if (spoken.isAutoDetect) it.spokenCodes.size > 1 else it.understands(spoken.code)
    }
    return SpeechModelGroup(
        mode, isCurrent = mode == currentMode,
        best = best, bestFor = bestForCode?.let(::uiLanguageName),
        unheardLanguage = spoken.uiName.takeIf { !spoken.isAutoDetect && offered.none { model -> model.understands(spoken.code) } },
        listed = forYou.sortedWith(compareBy({ it.id != best?.id }, { it.id != inUse?.id }, { it.id !in onPhone })),
        others = others, isAutoDetect = spoken.isAutoDetect,
        showsOthers = showsOthers, onToggleOthers = { showsOthers = !showsOthers }
    )
}

fun LazyListScope.speechModels(viewModel: AudioTranslatorViewModel, group: SpeechModelGroup, onDelete: (DeleteRequest) -> Unit) {
    val tag = group.mode.name.lowercase()
    item(key = "group_$tag") { GroupHeader(group) }
    items(if (group.showsOthers) group.listed + group.others else group.listed, key = { it.id }) { model ->
        SpeechModelCard(viewModel, model, bestFor = group.bestFor.takeIf { model.id == group.best?.id }, onDelete = onDelete)
    }
    if (group.others.isEmpty()) return
    item(key = "others_$tag") {
        TextButton(onClick = group.onToggleOthers, modifier = Modifier.testTag("other_models_$tag")) {
            Text(
                when {
                    group.isAutoDetect -> if (group.showsOthers) uiText(R.string.one_language_hide) else uiText(R.string.one_language_show, group.others.size)
                    group.showsOthers -> uiText(R.string.other_models_hide)
                    group.others.size == 1 -> uiText(R.string.other_models_show_one)
                    else -> uiText(R.string.other_models_show, group.others.size)
                }
            )
        }
    }
}

@Composable
private fun GroupHeader(group: SpeechModelGroup) {
    val about = uiText(if (group.mode == RecognitionMode.ACCURACY) R.string.group_accuracy else R.string.group_speed)
    Column(modifier = Modifier.padding(top = 8.dp)) {
        Text(latencyLabel(group.mode), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Text(
            text = if (group.isCurrent) uiText(R.string.group_current, about) else about,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        group.unheardLanguage?.let {
            Text(uiText(R.string.group_none_hears, it), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
    }
}
