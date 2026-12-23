package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.TranscriptEntity
import com.example.i18n.UiLocale
import com.example.i18n.uiText
import com.example.ui.languagePairLabel
import java.text.SimpleDateFormat
import java.util.Date
import kotlinx.coroutines.launch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.ui.text.style.TextDirection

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
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    val dayFormat = remember { SimpleDateFormat("d MMM", UiLocale.locale(context)) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var confirmClearAll by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    var restoredItemId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(transcripts, restoredItemId) {
        val id = restoredItemId ?: return@LaunchedEffect
        val index = transcripts.indexOfFirst { it.id == id }
        if (index >= 0) {
            if (index < listState.firstVisibleItemIndex) listState.scrollToItem(index)
            restoredItemId = null
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text(uiText(R.string.history_delete_question)) },
            text = { Text(uiText(R.string.history_delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearAll = false
                    onClearAll()
                }) { Text(uiText(R.string.delete_all), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClearAll = false }) { Text(uiText(R.string.cancel)) } }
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = uiText(R.string.history),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
                if (transcripts.isNotEmpty()) {
                    TextButton(onClick = { confirmClearAll = true }, modifier = Modifier.testTag("clear_all_history_button")) {
                        Text(uiText(R.string.delete_all))
                    }
                }
            }

            if (transcripts.size >= HISTORY_SHOWN) {
                Text(
                    uiText(R.string.history_limit, HISTORY_SHOWN),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (transcripts.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(text = uiText(R.string.history_empty), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = uiText(R.string.history_empty_text),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .padding(top = 4.dp)
                ) {
                    items(transcripts, key = { it.id }) { item ->
                        Column(modifier = Modifier.testTag("history_item_${item.id}")) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "${dayFormat.format(Date(item.timestamp))}, ${timeFormat.format(Date(item.timestamp))}, " +
                                        languagePairLabel(item.sourceLanguage, item.targetLanguage),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = {
                                    val text = "${item.originalText}\n${item.translatedText}"
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("Transcript", text))
                                    Toast.makeText(context, uiText(R.string.copied), Toast.LENGTH_SHORT).show()
                                }) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = uiText(R.string.copy),
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = {
                                    onDeleteItem(item)
                                    coroutineScope.launch {
                                        val result = snackbarHostState.showSnackbar(
                                            message = uiText(R.string.line_deleted),
                                            actionLabel = uiText(R.string.undo),
                                            duration = SnackbarDuration.Long
                                        )
                                        if (result == SnackbarResult.ActionPerformed) {
                                            onRestoreItem(item)
                                            restoredItemId = item.id
                                        }
                                    }
                                }) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = uiText(R.string.delete),
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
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
                }
            }
            SnackbarHost(hostState = snackbarHostState)
        }
    }
}
