package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.i18n.UiLocale
import com.example.i18n.uiLanguageName
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.translate.SupportedLanguage

/** "Japanese → English", with a swap button. Tapping a side opens a searchable list. */
@Composable
fun LanguagePair(
    source: SupportedLanguage,
    target: SupportedLanguage,
    spokenLanguages: List<SupportedLanguage>,
    subtitleLanguages: List<SupportedLanguage>,
    detectedCode: String?,
    // Shown next to a spoken language the current model can't hear, e.g. "Needs Omnilingual"
    spokenNote: (SupportedLanguage) -> String?,
    onSourceSelected: (SupportedLanguage) -> Unit,
    onTargetSelected: (SupportedLanguage) -> Unit,
    onSwap: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isPickingSource by rememberSaveable { mutableStateOf(false) }
    var isPickingTarget by rememberSaveable { mutableStateOf(false) }
    // The subtitle language can only become the spoken one if a speech model hears it
    val canSwap = !source.isAutoDetect && spokenLanguages.any { it.code == target.code }

    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LanguageButton(
            label = uiText(R.string.picker_spoken),
            value = if (source.isAutoDetect && detectedCode != null) uiText(R.string.picker_auto, uiLanguageName(detectedCode)) else source.uiName,
            tag = "source_language_button",
            modifier = Modifier.weight(1f)
        ) { isPickingSource = true }
        IconButton(onClick = onSwap, enabled = canSwap, modifier = Modifier.size(48.dp).testTag("swap_languages_button")) {
            Icon(Icons.Default.SwapHoriz, contentDescription = uiText(R.string.picker_swap))
        }
        LanguageButton(label = uiText(R.string.subtitles), value = target.uiName, tag = "target_language_button", modifier = Modifier.weight(1f)) {
            isPickingTarget = true
        }
    }

    if (isPickingSource) {
        LanguageSheet(uiText(R.string.picker_spoken_title), spokenLanguages, source, spokenNote, { isPickingSource = false }, onSourceSelected)
    }
    if (isPickingTarget) {
        LanguageSheet(uiText(R.string.picker_subtitle_title), subtitleLanguages, target, { null }, { isPickingTarget = false }, onTargetSelected)
    }
}

@Composable
private fun LanguageButton(label: String, value: String, tag: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.testTag(tag)
    ) {
        Row(modifier = Modifier.heightIn(min = 56.dp).padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageSheet(
    title: String,
    languages: List<SupportedLanguage>,
    selected: SupportedLanguage,
    note: (SupportedLanguage) -> String?,
    onDismiss: () -> Unit,
    onSelected: (SupportedLanguage) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    // In the order of the app's own language; Auto-Detect stays on top
    val sorted = remember(languages) { languages.sortedWith(compareBy<SupportedLanguage> { !it.isAutoDetect }.thenBy(UiLocale.collator()) { it.uiName }) }
    val shown = sorted.filter { it.uiName.contains(query.trim(), ignoreCase = true) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(uiText(R.string.picker_search)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("language_search")
            )
            if (shown.isEmpty()) {
                Text(
                    uiText(R.string.picker_none, query.trim()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp)
                )
            }
            LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(shown, key = { it.code }) { language ->
                    val isSelected = language.code == selected.code
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = isSelected, role = Role.RadioButton) {
                                onSelected(language)
                                onDismiss()
                            }
                            .heightIn(min = 52.dp)
                            .testTag("language_${language.code}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                language.uiName,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                            note(language)?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (isSelected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
