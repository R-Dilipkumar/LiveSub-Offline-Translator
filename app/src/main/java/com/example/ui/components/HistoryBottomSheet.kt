package com.example.ui.components

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.TranscriptEntity
import com.example.i18n.UiLocale
import com.example.i18n.uiText
import com.example.ui.copyTranscript
import com.example.ui.languagePairLabel
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.launch

// Same as the limit in TranscriptDao.getAllTranscripts()
private const val HISTORY_SHOWN = 500

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryBottomSheet(
    transcripts: List<TranscriptEntity>,
    onDismiss: () -> Unit,
    onClearAll: () -> Unit,
    onDeleteItem: (TranscriptEntity) -> Unit,
    onRestoreItem: (TranscriptEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var restoredItemId by remember { mutableStateOf<Long?>(null) }

    // A restored line outside the shown part is scrolled to
    LaunchedEffect(transcripts, restoredItemId) {
        val index = transcripts.indexOfFirst { it.id == restoredItemId }
        if (index < 0) return@LaunchedEffect
        if (index < listState.firstVisibleItemIndex) listState.scrollToItem(index)
        restoredItemId = null
    }

    if (confirmClearAll) {
        ConfirmDialog(
            uiText(R.string.history_delete_question), uiText(R.string.history_delete_text), uiText(R.string.delete_all),
            onConfirm = onClearAll, onDismiss = { confirmClearAll = false }
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = modifier.testTag("history_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            HistoryHeader(hasLines = transcripts.isNotEmpty(), onDeleteAll = { confirmClearAll = true })
            if (transcripts.size >= HISTORY_SHOWN) {
                Text(
                    uiText(R.string.history_limit, HISTORY_SHOWN),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (transcripts.isEmpty()) {
                EmptyHistory()
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(top = 4.dp)
                ) {
                    items(transcripts, key = { it.id }) { item ->
                        HistoryItem(item, onDelete = {
                            onDeleteItem(item)
                            coroutineScope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = uiText(R.string.line_deleted), actionLabel = uiText(R.string.undo), duration = SnackbarDuration.Long
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    onRestoreItem(item)
                                    restoredItemId = item.id
                                }
                            }
                        })
                    }
                }
            }
            SnackbarHost(hostState = snackbarHostState)
        }
    }
}

@Composable
private fun HistoryHeader(hasLines: Boolean, onDeleteAll: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(uiText(R.string.history), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        if (hasLines) TextButton(onClick = onDeleteAll, modifier = Modifier.testTag("clear_all_history_button")) { Text(uiText(R.string.delete_all)) }
    }
}

@Composable
private fun EmptyHistory() {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(uiText(R.string.history_empty), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(uiText(R.string.history_empty_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun HistoryItem(item: TranscriptEntity, onDelete: () -> Unit) {
    val context = LocalContext.current
    val timeFormat = remember { SimpleDateFormat("d MMM", UiLocale.locale(context)) to DateFormat.getTimeFormat(context) }
    val time = Date(item.timestamp)
    Column(modifier = Modifier.testTag("history_item_${item.id}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${timeFormat.first.format(time)}, ${timeFormat.second.format(time)}, ${languagePairLabel(item.sourceLanguage, item.targetLanguage)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            ItemButton(Icons.Default.ContentCopy, uiText(R.string.copy), 18.dp) { copyTranscript(context, item) }
            ItemButton(Icons.Default.DeleteOutline, uiText(R.string.delete), 20.dp, onDelete)
        }
        // Same order as in the live feed: the translation first
        Text(
            text = item.translatedText.ifBlank { item.originalText },
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
            fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth()
        )
        if (item.translatedText.isNotBlank() && item.originalText != item.translatedText) {
            Text(
                text = item.originalText,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun ItemButton(icon: ImageVector, description: String, size: Dp, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(size), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
