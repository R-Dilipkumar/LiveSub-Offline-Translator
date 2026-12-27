package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.i18n.uiText
import com.example.overlay.MAX_FONT_SP
import com.example.overlay.MAX_OVERLAY_LINES
import com.example.overlay.MIN_FONT_SP
import com.example.overlay.OVERLAY_BACKGROUND_OPACITY_RANGE
import com.example.overlay.OverlaySettings
import com.example.overlay.OverlayTheme
import com.example.overlay.ROLL_UP_HISTORY_CHOICES
import com.example.overlay.SubtitleAlignment
import com.example.overlay.SubtitleStyle
import kotlin.math.abs

@Composable
fun OverlaySettingsPanel(
    settings: OverlaySettings,
    onSettingsChanged: (OverlaySettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.6f).dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.97f))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SizeRows(settings, onSettingsChanged)
        ChoiceRow(
            uiText(R.string.overlay_style), settings.style,
            listOf(SubtitleStyle.ROLL_UP to uiText(R.string.style_roll_up), SubtitleStyle.MOVIE to uiText(R.string.style_movie), SubtitleStyle.LIVE to uiText(R.string.style_live)),
            tagOf = { "style_${it.name.lowercase()}_button" }
        ) { onSettingsChanged(settings.copy(style = it)) }
        ChoiceRow(
            uiText(R.string.overlay_align), settings.alignment, SubtitleAlignment.entries.map { it to uiText(it.labelRes) },
            tagOf = { "align_${it.name.lowercase()}_button" }
        ) { onSettingsChanged(settings.copy(alignment = it)) }
        val always = uiText(R.string.overlay_always)
        val lingerChoices = listOf(2f to uiText(R.string.overlay_2s), 4f to uiText(R.string.overlay_4s), 7f to uiText(R.string.overlay_7s), 0f to always)
        ChoiceRow(
            uiText(R.string.overlay_keep), lingerChoices.firstOrNull { abs(settings.lingerTimeSeconds - it.first) < 0.5f }?.first, lingerChoices,
            tagOf = { "linger_${if (it == 0f) always else "${it?.toInt()}s"}_button" }
        ) { seconds -> seconds?.let { onSettingsChanged(settings.copy(lingerTimeSeconds = it)) } }
        PanelRow(label = uiText(R.string.overlay_original)) {
            Switch(
                checked = settings.showOriginal,
                onCheckedChange = { onSettingsChanged(settings.copy(showOriginal = it)) },
                modifier = Modifier.semantics { contentDescription = uiText(R.string.overlay_original) }.testTag("toggle_overlay_original")
            )
        }
        Column {
            Text(uiText(R.string.background), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Slider(
                value = settings.opacity.coerceIn(OVERLAY_BACKGROUND_OPACITY_RANGE),
                onValueChange = { onSettingsChanged(settings.copy(opacity = it)) },
                valueRange = OVERLAY_BACKGROUND_OPACITY_RANGE,
                modifier = Modifier.fillMaxWidth().height(32.dp).semantics { contentDescription = uiText(R.string.background) }
            )
        }
        ThemeRow(settings, onSettingsChanged)
        Text(uiText(R.string.overlay_tip), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Text size, number of lines, and how far back you can scroll. */
@Composable
private fun SizeRows(settings: OverlaySettings, onSettingsChanged: (OverlaySettings) -> Unit) {
    PanelRow(label = uiText(R.string.text_size)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(text = "A−", selected = false, tag = "size_smaller_button", isChoice = false, description = uiText(R.string.overlay_smaller)) {
                onSettingsChanged(settings.copy(fontSizeSp = (settings.fontSizeSp - 1f).coerceAtLeast(MIN_FONT_SP)))
            }
            Text(
                text = "${settings.fontSizeSp.toInt()}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(36.dp)
            )
            PillButton(text = "A+", selected = false, tag = "size_larger_button", isChoice = false, description = uiText(R.string.overlay_larger)) {
                onSettingsChanged(settings.copy(fontSizeSp = (settings.fontSizeSp + 1f).coerceAtMost(MAX_FONT_SP)))
            }
        }
    }
    val lines = settings.maxSubtitleLines.coerceIn(1, MAX_OVERLAY_LINES)
    Stepper(
        uiText(R.string.overlay_lines), "$lines", tag = "lines", canDecrease = lines > 1, canIncrease = lines < MAX_OVERLAY_LINES
    ) { step -> onSettingsChanged(settings.copy(maxSubtitleLines = lines + step)) }
    // Roll-up is the only style that scrolls and grows
    if (settings.style == SubtitleStyle.ROLL_UP) {
        PanelRow(label = uiText(R.string.window_grows)) {
            Switch(
                checked = settings.growsWithText,
                onCheckedChange = { onSettingsChanged(settings.copy(growsWithText = it)) },
                modifier = Modifier.semantics { contentDescription = uiText(R.string.window_grows) }.testTag("toggle_overlay_grows")
            )
        }
        val choices = ROLL_UP_HISTORY_CHOICES
        val index = choices.indexOfFirst { it >= settings.rollUpHistory }.takeIf { it >= 0 } ?: choices.lastIndex
        Stepper(
            uiText(R.string.overlay_scroll_back), uiText(R.string.overlay_line_count, choices[index]), tag = "history",
            canDecrease = index > 0, canIncrease = index < choices.lastIndex
        ) { step -> onSettingsChanged(settings.copy(rollUpHistory = choices[index + step])) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(label: String, selected: T, options: List<Pair<T, String>>, tagOf: (T) -> String, onSelect: (T) -> Unit) {
    PanelRow(label) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (option, text) -> PillButton(text, selected = option == selected, tag = tagOf(option)) { onSelect(option) } }
        }
    }
}

@Composable
private fun ThemeRow(settings: OverlaySettings, onSettingsChanged: (OverlaySettings) -> Unit) {
    PanelRow(label = uiText(R.string.overlay_theme)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(OverlayTheme.CINEMA_DARK, OverlayTheme.OLED_BLACK, OverlayTheme.FROST_CLEAN, OverlayTheme.NEON_CYBER).forEach { option ->
                val selected = settings.theme == option
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(option.backgroundColor)
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Gray.copy(alpha = 0.5f),
                            shape = CircleShape
                        )
                        .selectable(selected = selected, role = Role.RadioButton) { onSettingsChanged(settings.copy(theme = option)) }
                        .semantics { contentDescription = uiText(option.titleRes) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("A", color = option.textColor, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelRow(label: String, content: @Composable () -> Unit) {
    // The choices move below their label when the window is narrow or the text is large
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(end = 12.dp).align(Alignment.CenterVertically)
        )
        content()
    }
}

/** "−  value  +": fits however narrow the window is resized. */
@Composable
private fun Stepper(label: String, value: String, tag: String, canDecrease: Boolean, canIncrease: Boolean, onStep: (Int) -> Unit) {
    PanelRow(label) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(text = "−", selected = false, tag = "${tag}_decrease_button", isChoice = false, description = uiText(R.string.overlay_fewer, label)) { if (canDecrease) onStep(-1) }
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 36.dp).padding(horizontal = 6.dp).testTag("${tag}_value")
            )
            PillButton(text = "+", selected = false, tag = "${tag}_increase_button", isChoice = false, description = uiText(R.string.overlay_more, label)) { if (canIncrease) onStep(1) }
        }
    }
}

@Composable
private fun PillButton(text: String, selected: Boolean, tag: String, isChoice: Boolean = true, description: String? = null, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surfaceVariant
            )
            .then(
                if (isChoice) Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                else Modifier.clickable(role = Role.Button, onClick = onClick)
            )
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = 11.dp, vertical = 6.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
