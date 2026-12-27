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
import com.example.translate.MissingPacks
import com.example.translate.SupportedLanguage
import com.example.translate.Translator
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
    val downloaded by viewModel.googlePacks.downloaded.collectAsStateWithLifecycle()
    val downloading by viewModel.googlePacks.downloading.collectAsStateWithLifecycle()
    val errors by viewModel.googlePacks.errors.collectAsStateWithLifecycle()
    val firefox by viewModel.firefoxPacks.installed.collectAsStateWithLifecycle()
    val firefoxDownloading by viewModel.firefoxPacks.downloading.collectAsStateWithLifecycle()
    val firefoxErrors by viewModel.firefoxPacks.errors.collectAsStateWithLifecycle()
    val spoken by viewModel.sourceLanguage.collectAsStateWithLifecycle()
    val target by viewModel.targetLanguage.collectAsStateWithLifecycle()
    val heardCode by viewModel.heardLanguage.collectAsStateWithLifecycle()
    var showsAll by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val chosen = setOfNotNull(spoken.code, target.code, heardCode)
    // Your languages first, then installed packs; the order is fixed while the screen is open,
    // so rows don't jump
    val all = remember {
        viewModel.subtitleLanguages.sortedWith(compareBy<SupportedLanguage>({ it.code !in chosen }, { it.code !in downloaded && it.code !in firefox }).thenBy(UiLocale.collator()) { it.uiName })
    }
    // Your languages and what is on the phone; the rest behind the button, with a search
    val own = chosen + downloaded + downloading + errors.keys + firefox + firefoxDownloading.keys + firefoxErrors.keys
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
    val translators = viewModel.translators
    // One that is here can be deleted even when its engine doesn't work
    val firefoxPacks by viewModel.firefoxPacks.installed.collectAsStateWithLifecycle()
    Column(modifier = Modifier.fillMaxWidth().testTag("lang_pack_${language.code}")) {
        if (language.code == TranslateLanguage.ENGLISH) {
            Row(modifier = Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(language.uiName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                PackState(uiText(R.string.built_in), Modifier.padding(end = 12.dp))
            }
        } else {
            Text(language.uiName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
            val withPacks = listOf(Translator.GOOGLE, Translator.FIREFOX)
                .filter { translators.covers(it, source = null, language.code) || (it == Translator.FIREFOX && language.code in firefoxPacks) }
            withPacks.forEach { PackLine(viewModel, language, it, onDelete) }
            if (withPacks.isEmpty()) {
                Text(
                    uiText(R.string.pack_voxnexus_only), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** The pack one translator has for [language]. */
@Composable
private fun PackLine(viewModel: AudioTranslatorViewModel, language: SupportedLanguage, translator: Translator, onDelete: (DeleteRequest) -> Unit) {
    val googlePacks by viewModel.googlePacks.downloaded.collectAsStateWithLifecycle()
    val firefoxPacks by viewModel.firefoxPacks.installed.collectAsStateWithLifecycle()
    val isFirefox = translator == Translator.FIREFOX
    val isInstalled = language.code in (if (isFirefox) firefoxPacks else googlePacks)
    val pack = MissingPacks(translator, setOf(language.code))
    val progress = translationDownload(viewModel, pack)
    val name = uiText(R.string.pack_of, translator.label, language.uiName)
    val tag = (if (isFirefox) "firefox_" else "lang_") + language.code
    Row(modifier = Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        val size = if (isInstalled) null else formatMb(sizeMb(viewModel, pack))
        Text(
            if (size == null) translator.label else uiText(R.string.translator_with_state, translator.label, size),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f)
        )
        when {
            progress != null -> {
                PackState(progress)
                CircularProgressIndicator(modifier = Modifier.padding(horizontal = 10.dp).size(22.dp), strokeWidth = 2.dp)
            }
            isInstalled -> {
                PackState(uiText(R.string.installed))
                DeletePackButton(name, "delete_$tag") {
                    onDelete(DeleteRequest(uiText(R.string.delete_pack_question, name), uiText(R.string.delete_pack_text)) {
                        if (isFirefox) viewModel.deleteFirefoxPack(language.code) else viewModel.deleteLanguagePack(language.code)
                    })
                }
            }
            else -> TextButton(
                onClick = { download(viewModel, pack) },
                modifier = Modifier.semantics { contentDescription = uiText(R.string.download_the_pack, name) }.testTag("download_$tag")
            ) { Text(uiText(R.string.download)) }
        }
    }
    translationError(viewModel, pack)?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 6.dp))
    }
}

@Composable
private fun DeletePackButton(name: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
        Icon(Icons.Default.DeleteOutline, contentDescription = uiText(R.string.delete_pack, name), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PackState(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
