package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.i18n.uiText
import com.example.ui.components.ChoiceChip

@Composable
fun SettingsGroup(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
        )
        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), content = content)
        }
    }
}

@Composable
fun SettingTitle(title: String, valueText: String?, subtitle: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (valueText != null) {
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (subtitle != null) {
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SliderSetting(
    title: String,
    value: Float,
    valueText: (Float) -> String,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    subtitle: String? = null,
    steps: Int = 0,
    onChange: (Float) -> Unit
) {
    // Saved once, when the finger lifts. Saving every step of a drag queued dozens of writes,
    // whose older values came back and pulled the slider back.
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = dragged ?: value.coerceIn(range.start, range.endInclusive)
    LaunchedEffect(value) { dragged = null }
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        SettingTitle(title, valueText(shown), subtitle)
        Slider(
            value = shown,
            onValueChange = { dragged = it },
            onValueChangeFinished = { dragged?.let(onChange) },
            valueRange = range,
            steps = steps,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = title
                    stateDescription = valueText(shown)
                }
                .testTag(tag)
        )
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
fun <T> ChoiceSetting(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    tagPrefix: String,
    subtitle: String? = null,
    onSelect: (T) -> Unit
) {
    Column(modifier = Modifier.padding(vertical = 6.dp)) {
        SettingTitle(title, null, subtitle)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            options.forEach { (value, label) ->
                ChoiceChip(label, isSelected = value == selected, modifier = Modifier.testTag("$tagPrefix$value")) { onSelect(value) }
            }
        }
    }
}

@Composable
fun SwitchSetting(
    title: String,
    subtitle: String?,
    checked: Boolean,
    tag: String,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The whole row is the switch, so a screen reader reads its name and state together
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 6.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            SettingTitle(title, null, subtitle)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun ResetButton(text: String, question: String, detail: String, tag: String, onConfirm: () -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { isAsking = true }, contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.testTag(tag)) { Text(text) }
    if (isAsking) {
        AlertDialog(
            onDismissRequest = { isAsking = false },
            title = { Text(question) },
            text = { Text(detail) },
            confirmButton = {
                TextButton(onClick = {
                    isAsking = false
                    onConfirm()
                }, modifier = Modifier.testTag("confirm_$tag")) { Text(uiText(R.string.reset)) }
            },
            dismissButton = { TextButton(onClick = { isAsking = false }) { Text(uiText(R.string.cancel)) } }
        )
    }
}
