package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.i18n.UiLocale
import com.example.i18n.uiName
import com.example.i18n.uiText
import com.example.translate.FirefoxModel
import com.example.translate.SupportedLanguage
import com.example.ui.components.SearchField
import com.google.mlkit.nl.translate.TranslateLanguage

/** The language packs as the Models tab lists them. */
class LanguagePackList(
    val shown: List<SupportedLanguage>,
    val totalCount: Int,
    val showsAll: Boolean,
    val query: String,
    val onSearch: (String) -> Unit,
    val onToggleAll: () -> Unit
)

@Composable
fun languagePackList(viewModel: AudioTranslatorViewModel): LanguagePackList {
    val downloaded by viewModel.downloadedLanguages.collectAsStateWithLifecycle()
    val downloading by viewModel.downloadingPacks.collectAsStateWithLifecycle()
    val errors by viewModel.packErrors.collectAsStateWithLifecycle()
    val spoken by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    var showsAll by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val chosen = setOfNotNull(spoken.code, target.code, heardCode)
    // Your languages first, then installed packs; the order is fixed while the screen is open,
    // so rows don't jump
    val all = remember {
        viewModel.subtitleLanguages.sortedWith(compareBy<SupportedLanguage>({ it.code !in chosen }, { it.code !in downloaded }).thenBy(UiLocale.collator()) { it.uiName })
    }
    // Your languages and what is on the phone; the rest behind the button, with a search
    val firefox by viewModel.firefoxPacks.installed.collectAsStateWithLifecycle()
    val own = chosen + downloaded + downloading + errors.keys + firefox
    return LanguagePackList(
        shown = if (showsAll) all.filter { it.uiName.contains(query.trim(), ignoreCase = true) } else all.filter { it.code in own },
        totalCount = all.size,
        showsAll = showsAll,
        query = query,
        onSearch = { query = it },
        onToggleAll = {
            showsAll = !showsAll
            query = ""
        }
    )
}

fun LazyListScope.languagePacks(viewModel: AudioTranslatorViewModel, packs: LanguagePackList, onDelete: (DeleteRequest) -> Unit) {
    if (packs.showsAll) {
        item(key = "pack_search") { SearchField(packs.query, packs.onSearch, tag = "pack_search") }
    }
    if (packs.shown.isEmpty()) {
        item(key = "pack_none") {
            Text(uiText(R.string.picker_none, packs.query.trim()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    items(packs.shown, key = { it.code }) { LanguagePackRow(viewModel, it, onDelete) }
    item(key = "all_packs") {
        TextButton(onClick = packs.onToggleAll, modifier = Modifier.testTag("all_packs_button")) {
            Text(if (packs.showsAll) uiText(R.string.packs_show_fewer) else uiText(R.string.packs_show_all, packs.totalCount))
        }
    }
}

@Composable
private fun LanguagePackRow(viewModel: AudioTranslatorViewModel, language: SupportedLanguage, onDelete: (DeleteRequest) -> Unit) {
    val errors by viewModel.packErrors.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxWidth().testTag("lang_pack_${language.code}")) {
        Row(modifier = Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(language.uiName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            PackAction(viewModel, language, onDelete)
        }
        errors[language.code]?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))
        }
        viewModel.firefoxPacks.offered[language.code]?.let { FirefoxRow(viewModel, language, it, onDelete) }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun PackAction(viewModel: AudioTranslatorViewModel, language: SupportedLanguage, onDelete: (DeleteRequest) -> Unit) {
    val downloaded by viewModel.downloadedLanguages.collectAsStateWithLifecycle()
    val downloading by viewModel.downloadingPacks.collectAsStateWithLifecycle()
    when {
        language.code in downloading -> {
            PackState(uiText(R.string.downloading))
            CircularProgressIndicator(modifier = Modifier.padding(horizontal = 10.dp).size(22.dp), strokeWidth = 2.dp)
        }
        language.code !in downloaded -> TextButton(
            onClick = { viewModel.downloadPacks(listOf(language.code)) },
            modifier = Modifier
                .semantics { contentDescription = uiText(R.string.download_the_pack, language.uiName) }
                .testTag("download_lang_${language.code}")
        ) { Text(uiText(R.string.download)) }
        language.code == TranslateLanguage.ENGLISH -> PackState(uiText(R.string.built_in), Modifier.padding(end = 12.dp))
        else -> {
            PackState(uiText(R.string.installed))
            DeleteIcon(uiText(R.string.delete_pack, language.uiName), tag = "delete_lang_${language.code}") {
                onDelete(DeleteRequest(uiText(R.string.delete_pack_question, language.uiName), uiText(R.string.delete_pack_text)) { viewModel.deleteLanguagePack(language.code) })
            }
        }
    }
}

/** Firefox's model for this language, under Google's pack. */
@Composable
private fun FirefoxRow(viewModel: AudioTranslatorViewModel, language: SupportedLanguage, model: FirefoxModel, onDelete: (DeleteRequest) -> Unit) {
    val installed by viewModel.firefoxPacks.installed.collectAsStateWithLifecycle()
    val downloading by viewModel.firefoxPacks.downloading.collectAsStateWithLifecycle()
    val errors by viewModel.firefoxPacks.errors.collectAsStateWithLifecycle()
    val name = uiText(R.string.firefox_model, language.uiName)
    Row(modifier = Modifier.heightIn(min = 48.dp).testTag("firefox_${language.code}"), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(uiText(R.string.firefox_title), style = MaterialTheme.typography.bodyMedium)
            Text(uiText(R.string.firefox_text, model.downloadMb), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (language.code) {
            in downloading -> CircularProgressIndicator(modifier = Modifier.padding(horizontal = 10.dp).size(22.dp), strokeWidth = 2.dp)
            in installed -> {
                PackState(uiText(R.string.installed))
                DeleteIcon(uiText(R.string.delete_name, name), tag = "delete_firefox_${language.code}") {
                    onDelete(DeleteRequest(uiText(R.string.delete_question, name), uiText(R.string.delete_firefox_text)) { viewModel.deleteFirefoxModel(language.code) })
                }
            }
            else -> TextButton(
                onClick = { viewModel.firefoxPacks.download(language.code) },
                modifier = Modifier
                    .semantics { contentDescription = uiText(R.string.download_name, name, uiText(R.string.size_mb, model.downloadMb)) }
                    .testTag("download_firefox_${language.code}")
            ) { Text(uiText(R.string.download)) }
        }
    }
    errors[language.code]?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))
    }
}

@Composable
private fun DeleteIcon(description: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
        Icon(Icons.Default.DeleteOutline, contentDescription = description, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PackState(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
