package com.example.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.i18n.uiText
import com.example.translate.VoxNexusModel

/** The downloadable translator, listed with the speech models. */
@Composable
fun TranslatorModelCard(viewModel: AudioTranslatorViewModel, onDelete: (DeleteRequest) -> Unit) {
    val model = VoxNexusModel
    val isInstalled by viewModel.isTranslatorInstalled.collectAsStateWithLifecycle()
    val isChosen by viewModel.usesTranslator.collectAsStateWithLifecycle()
    val activeDownloadId by viewModel.activeDownloadId.collectAsStateWithLifecycle()
    val lastDownloadId by viewModel.lastDownloadId.collectAsStateWithLifecycle()
    val isDownloading = activeDownloadId == model.id
    val isInUse = isInstalled && isChosen
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("translator_card"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = if (isInUse) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Column(modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TranslatorTitle(modifier = Modifier.weight(1f))
                Spacer(modifier = Modifier.width(8.dp))
                when {
                    isDownloading -> Unit
                    isInUse -> InUseLabel()
                    isInstalled -> UseTranslatorButton(viewModel)
                    else -> DownloadButton(viewModel, model, isAnotherRunning = activeDownloadId != null)
                }
                if (isInstalled) DeleteButton(viewModel, model, onDelete)
            }
            if (isDownloading) DownloadProgress(viewModel)
            if (lastDownloadId == model.id && !isDownloading) DownloadError(viewModel)
            TranslatorDetails(viewModel, isInUse, isDownloading)
        }
    }
}

@Composable
private fun UseTranslatorButton(viewModel: AudioTranslatorViewModel) {
    val context = LocalContext.current
    OutlinedButton(
        onClick = {
            viewModel.setUsesTranslator(true)
            Toast.makeText(context, uiText(R.string.model_from_next_start, VoxNexusModel.name), Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier.testTag("use_translator")
    ) { Text(uiText(R.string.use)) }
}

@Composable
private fun TranslatorTitle(modifier: Modifier) {
    Column(modifier = modifier) {
        Text(
            uiText(R.string.translator_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(VoxNexusModel.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun TranslatorDetails(viewModel: AudioTranslatorViewModel, isInUse: Boolean, isDownloading: Boolean) {
    val partialDownloads by viewModel.partialDownloads.collectAsStateWithLifecycle()
    val failedIds by viewModel.failedModelIds.collectAsStateWithLifecycle()
    val links = LocalUriHandler.current
    val model = VoxNexusModel
    Column(modifier = Modifier.padding(top = 4.dp, end = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (model.id in failedIds && !isDownloading) Text(uiText(R.string.note_failed_here), style = MaterialTheme.typography.bodySmall)
        Text(uiText(R.string.about_translator, model.languageCodes.size), style = MaterialTheme.typography.bodySmall)
        Text(
            uiText(R.string.translator_details, formatSize(model.totalSizeBytes), model.memoryMb, VoxNexusModel.LICENSE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Row {
        TextButton(onClick = { links.openUri(VoxNexusModel.LICENSE_URL) }) { Text(uiText(R.string.translator_license)) }
        if (isInUse) {
            TextButton(onClick = { viewModel.setUsesTranslator(false) }, modifier = Modifier.testTag("stop_translator")) { Text(uiText(R.string.translator_stop)) }
        }
        if (model.id in partialDownloads && !isDownloading) {
            TextButton(onClick = { viewModel.discardPartialDownload(model) }) { Text(uiText(R.string.discard_download)) }
        }
    }
}
