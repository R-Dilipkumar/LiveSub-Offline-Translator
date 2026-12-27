package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.asr.VoskLocalModel
import com.example.i18n.uiText

/** Models the user imported as a Vosk .zip. */
@Composable
fun VoskModelsCard(viewModel: AudioTranslatorViewModel, onDelete: (DeleteRequest) -> Unit) {
    val models by viewModel.voskModelStore.models.collectAsStateWithLifecycle()
    val selectedId by viewModel.voskModelStore.selectedId.collectAsStateWithLifecycle()
    val isImporting by viewModel.voskModelStore.importing.collectAsStateWithLifecycle()
    val importError by viewModel.voskModelStore.error.collectAsStateWithLifecycle()
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importVoskModel(uri)
    }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("vosk_models_card")) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(uiText(R.string.vosk_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(uiText(R.string.vosk_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(modifier = Modifier.height(10.dp))
            models.forEach { model ->
                VoskModelRow(model, isSelected = selectedId == model.id, onSelect = { viewModel.selectVoskModel(model.id) }) {
                    onDelete(DeleteRequest(uiText(R.string.delete_question, model.name), uiText(R.string.delete_vosk_text)) { viewModel.deleteVoskModel(model.id) })
                }
            }
            if (selectedId != null) OutlinedButton(onClick = { viewModel.selectVoskModel(null) }, modifier = Modifier.fillMaxWidth()) { Text(uiText(R.string.use_built_in)) }
            OutlinedButton(
                onClick = { zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                enabled = !isImporting,
                modifier = Modifier.testTag("import_vosk")
            ) {
                if (isImporting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(uiText(if (isImporting) R.string.importing else R.string.import_zip))
            }
            importError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
        }
    }
}

@Composable
private fun VoskModelRow(model: VoskLocalModel, isSelected: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(model.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (isSelected) Text(uiText(R.string.in_use), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        if (!isSelected) OutlinedButton(onClick = onSelect) { Text(uiText(R.string.use)) }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.DeleteOutline, contentDescription = uiText(R.string.delete_name, model.name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
