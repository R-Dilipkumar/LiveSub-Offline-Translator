package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import com.example.overlay.SubtitleFrame
import com.example.overlay.SubtitleLayout
import com.example.overlay.SubtitlePager
import com.example.text.WritingSystem
import kotlinx.coroutines.delay

/**
 * Subtitle text with an outline in the style's shadow colour, drawn under it: over a bright video
 * a soft shadow alone leaves small letters unreadable. No outline when the shadow is off.
 */
@Composable
fun SubtitleText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip
) {
    val shadow = style.shadow
    if (shadow == null || shadow == Shadow.None) {
        Text(text = text, style = style, maxLines = maxLines, overflow = overflow, modifier = modifier)
        return
    }
    val outlineWidth = with(LocalDensity.current) { (style.fontSize.toPx() * 0.16f) }
    // Parts of the text may have colours of their own; the outline has just one
    val outlineText = remember(text) {
        buildAnnotatedString {
            append(text.text)
            text.spanStyles.forEach { addStyle(it.item.copy(color = Color.Unspecified), it.start, it.end) }
        }
    }
    Box(modifier = modifier) {
        Text(
            text = outlineText,
            style = style.copy(color = shadow.color.copy(alpha = style.color.alpha), drawStyle = Stroke(width = outlineWidth, join = StrokeJoin.Round)),
            maxLines = maxLines,
            overflow = overflow,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { }
        )
        Text(text = text, style = style.copy(shadow = null), maxLines = maxLines, overflow = overflow, modifier = Modifier.fillMaxWidth())
    }
}

/** The direction of the whole text. Compose alone would take that of its first letter. */
fun textDirectionOf(text: String): TextDirection = if (WritingSystem.isRightToLeft(text)) TextDirection.Rtl else TextDirection.Ltr

/** Black around light text, white around dark text. */
fun outlineColorFor(textColor: Color): Color = if (textColor.luminance() > 0.5f) Color.Black else Color.White

@Composable
fun heightOf(lineCount: Int, style: TextStyle): Dp = with(LocalDensity.current) { style.lineHeight.toDp() } * lineCount

/**
 * Shows the end of [text]: it wraps normally, but only its last [visibleLines] lines are visible,
 * so live captions always show the newest words. With [fixedHeight] the box always keeps the
 * height of [visibleLines] lines, so the window doesn't grow and shrink with the text.
 */
@Composable
fun TailText(text: AnnotatedString, visibleLines: Int, style: TextStyle, modifier: Modifier = Modifier, fixedHeight: Boolean = false) {
    val boxHeight = heightOf(visibleLines, style)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (fixedHeight) Modifier.height(boxHeight) else Modifier.heightIn(max = boxHeight))
            .clipToBounds(),
        contentAlignment = Alignment.BottomStart
    ) {
        SubtitleText(text, style, modifier = Modifier.fillMaxWidth().wrapContentHeight(align = Alignment.Bottom, unbounded = true))
    }
}

/**
 * Movie-style subtitles: a fixed-height box that shows one card from [pager] at a time.
 * A card fills the box as words arrive and stays until it has been readable long enough,
 * then the box clears for the next card. The box never grows or shrinks, so nothing jumps.
 */
@Composable
fun MovieSubtitleText(
    pager: SubtitlePager,
    version: Int,
    visibleLines: Int,
    style: TextStyle,
    onCardShown: (readableUntilMs: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnCardShown by rememberUpdatedState(onCardShown)
    BoxWithConstraints(modifier = modifier.fillMaxWidth().height(heightOf(visibleLines, style)).clipToBounds()) {
        val paginate = rememberPagination(if (constraints.hasBoundedWidth) constraints.maxWidth else null, visibleLines, style)
        var frame by remember { mutableStateOf(SubtitleFrame.EMPTY) }
        // Re-check on new text, then again whenever the next card is due
        LaunchedEffect(version, paginate) {
            while (true) {
                val now = System.currentTimeMillis()
                frame = pager.display(now, paginate)
                val next = frame.nextCheckAtMs ?: break
                delay((next - now).coerceAtLeast(16L))
            }
        }
        LaunchedEffect(frame.text) {
            if (frame.text.isNotBlank()) currentOnCardShown(frame.readableUntilMs)
        }
        SubtitleText(AnnotatedString(frame.text), style, maxLines = visibleLines, overflow = TextOverflow.Clip, modifier = Modifier.fillMaxWidth())
    }
}

/** Cuts text into cards that fit in [visibleLines] at the current width and font. */
@Composable
private fun rememberPagination(widthPx: Int?, visibleLines: Int, style: TextStyle): (String) -> List<String> {
    val measurer = rememberTextMeasurer()
    return remember(measurer, style, widthPx, visibleLines) {
        val cache = HashMap<String, List<String>>()
        val constraints = if (widthPx != null) Constraints(maxWidth = widthPx) else Constraints()
        val fits: (String) -> Boolean = { measurer.measure(it, style, constraints = constraints).lineCount <= visibleLines };
        { text ->
            if (cache.size > 64) cache.clear()
            cache.getOrPut(text) { SubtitleLayout.paginate(text, fits) }
        }
    }
}
