package com.example.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.i18n.uiText
import com.example.translate.Translator

/** Which translator to use first: the best one, or always the same. */
@Composable
fun TranslatorChooser(viewModel: AudioTranslatorViewModel) {
    val preferred by viewModel.translators.preferred.collectAsStateWithLifecycle()
    val offered = Translator.entries.filter { languageCount(viewModel, it) > 0 }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().testTag("translator_chooser")) {
        Column(modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp).selectableGroup()) {
            TranslatorOption(uiText(R.string.translator_best), uiText(R.string.translator_best_text), preferred == null, "BEST") { viewModel.preferTranslator(null) }
            for (translator in offered) {
                val text = when (translator) {
                    Translator.VOXNEXUS -> R.string.translator_voxnexus_text
                    Translator.FIREFOX -> R.string.translator_firefox_text
                    Translator.GOOGLE -> R.string.translator_google_text
                }
                TranslatorOption(translator.label, uiText(text, languageCount(viewModel, translator)), preferred == translator, translator.name) {
                    viewModel.preferTranslator(translator)
                }
            }
            Text(
                uiText(R.string.translator_others_help),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp)
            )
        }
    }
}

/** With English, the language every translator has. */
private fun languageCount(viewModel: AudioTranslatorViewModel, translator: Translator): Int =
    viewModel.subtitleLanguages.count { viewModel.translators.covers(translator, source = null, it.code) }

@Composable
private fun TranslatorOption(name: String, text: String, isSelected: Boolean, tag: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 52.dp)
            .testTag("choose_translator_$tag")
    ) {
        RadioButton(selected = isSelected, onClick = null, modifier = Modifier.padding(horizontal = 8.dp))
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
