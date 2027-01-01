package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.i18n.uiText
import com.example.overlay.MAX_OVERLAY_LINES
import com.example.overlay.OverlaySettings
import com.example.overlay.OverlaySubtitle
import com.example.overlay.SubtitleAlignment
import com.example.overlay.SubtitlePager
import com.example.overlay.SubtitleStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.math.ceil

/** What has been said, in the form each style needs. */
@Stable
private class ShownSubtitles {
    // Live style: finished sentences plus the sentence still being spoken
    var finished by mutableStateOf(listOf<String>())
        private set
    var draft by mutableStateOf<String?>(null)
        private set
    var original by mutableStateOf("")
        private set
    // Spoken and subtitle language are the same: the original would only repeat the subtitle
    var isUntranslated by mutableStateOf(false)
        private set
    /** Of the newest two sentences together: one that begins with "iPhone" would jump to the other side. */
    var textDirection by mutableStateOf(TextDirection.Ltr)
        private set
    // Roll-up style: recent sentences, oldest first; the newest may still be a draft
    var rollLines by mutableStateOf(listOf<RollLine>())
        private set
    // Movie style: counts changes of the pager, so the next card is looked for
    var pagerVersion by mutableIntStateOf(0)
        private set
    private var newestId = 0L

    val hasSubtitles: Boolean get() = finished.isNotEmpty() || draft != null

    fun add(subtitle: OverlaySubtitle, pager: SubtitlePager, rollUpHistory: Int, isReadingBack: Boolean) {
        val spoken = displayableText(subtitle.originalText)
        spoken?.let { original = it }
        val text = displayableText(subtitle.translatedText) ?: return
        // Of a long sentence only the settled beginning may be here yet
        isUntranslated = spoken?.startsWith(text) == true
        pager.submit(subtitle.utteranceId, text, subtitle.isFinal, System.currentTimeMillis())
        pagerVersion++
        rollLines = updateRollLines(rollLines, subtitle.utteranceId, text, subtitle.isFinal, rollUpHistory, isReadingBack)
        textDirection = textDirectionOf(rollLines.takeLast(2).joinToString(" ") { it.text })
        newestId = maxOf(newestId, subtitle.utteranceId)
        if (subtitle.isFinal) finished = (finished + text).takeLast(MAX_OVERLAY_LINES)
        draft = text.takeUnless { subtitle.isFinal }
    }

    /** A late draft from an older sentence must not overwrite newer text. */
    fun isTooLate(subtitle: OverlaySubtitle) = !subtitle.isFinal && subtitle.utteranceId in 1 until newestId

    fun limitRollLines(limit: Int) {
        rollLines = rollLines.takeLast(limit.coerceAtLeast(1))
    }
}

/** Keeps the text fully visible for the linger time after speech, then fades it out. */
@Stable
private class LingerFade(private val scope: CoroutineScope) {
    val alpha = Animatable(1f)
    private var lastSpeechAt by mutableLongStateOf(System.currentTimeMillis())
    // Text stays up beyond the linger time while a Movie card is still being read, and for as
    // long as the user is scrolled back in Roll-up
    var readableUntil by mutableLongStateOf(0L)
    var isReadingBack by mutableStateOf(false)

    fun onSpeech() {
        lastSpeechAt = System.currentTimeMillis()
        // On its own: a second change of alpha cancels this one, which must not end the caller
        scope.launch { alpha.snapTo(1f) }
    }

    @Composable
    fun Run(lingerSeconds: Float) {
        LaunchedEffect(lingerSeconds, lastSpeechAt, readableUntil, isReadingBack) {
            if (lingerSeconds > 0.05f && !isReadingBack) {
                delay(maxOf((lingerSeconds * 1000L).toLong(), readableUntil - System.currentTimeMillis()))
                alpha.animateTo(0f, animationSpec = tween(durationMillis = 400))
            } else {
                alpha.snapTo(1f)
            }
        }
    }
}

/**
 * Movie style: utterances queue up and are shown as cards that hold for reading. Accuracy mode:
 * phrases arrive a little later, so each card stays up longer (at least 2.5 s, reading at ~13
 * characters a second, up to 7 s).
 */
private fun pagerFor(isAccuracyMode: Boolean) =
    if (isAccuracyMode) SubtitlePager(minHoldMs = 2_500L, maxHoldMs = 7_000L, msPerChar = 75L, fastHoldMs = 1_500L, maxBacklogCards = 5)
    else SubtitlePager()

/**
 * The text part of the window: the original speech (optional, one line) and the translation,
 * either as movie-style cards or as live rolling text. Fades out after the linger time.
 */
@Composable
fun SubtitleContent(
    subtitles: Flow<OverlaySubtitle>,
    partialText: String,
    isListening: Boolean,
    settings: OverlaySettings,
    onTextGone: (Boolean) -> Unit,
    roomBelowPx: () -> Int,
    modifier: Modifier = Modifier
) {
    val shown = remember { ShownSubtitles() }
    val scope = rememberCoroutineScope()
    val fade = remember { LingerFade(scope) }
    val pager = remember(settings.isAccuracyMode) { pagerFor(settings.isAccuracyMode) }
    val currentPager by rememberUpdatedState(pager)
    val currentRollUpHistory by rememberUpdatedState(settings.rollUpHistory)
    LaunchedEffect(subtitles) {
        subtitles.collect { subtitle ->
            if (shown.isTooLate(subtitle)) return@collect
            shown.add(subtitle, currentPager, currentRollUpHistory, fade.isReadingBack)
            fade.onSpeech()
        }
    }
    // A smaller scroll-back limit applies at once, not only when the next line arrives
    LaunchedEffect(settings.rollUpHistory) { shown.limitRollLines(settings.rollUpHistory) }
    LaunchedEffect(partialText) { if (partialText.isNotBlank()) fade.onSpeech() }
    fade.Run(settings.lingerTimeSeconds)

    // "Listening", "Paused" and "Press Start" say what is going on, so they don't fade
    val canFade = shown.hasSubtitles && !settings.isPaused
    val isFadedOut by remember { derivedStateOf { fade.alpha.value == 0f } }
    val isGone = canFade && isFadedOut
    val growth = remember { WindowGrowth(roomBelowPx) }
    LaunchedEffect(isGone) {
        onTextGone(isGone)
        if (isGone) growth.reset()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (canFade) fade.alpha.value else 1f }
    ) {
        val style = translationStyle(settings).copy(textDirection = shown.textDirection)
        val original = if (partialText.isNotBlank()) "$partialText …" else shown.original
        if (settings.showOriginal && !shown.isUntranslated && original.isNotBlank()) OriginalText(original, settings, style)
        val lineCount = settings.maxSubtitleLines.coerceIn(1, MAX_OVERLAY_LINES)
        when {
            settings.isPaused -> PlaceholderText(uiText(R.string.overlay_paused), style, lineCount)
            !shown.hasSubtitles -> PlaceholderText(
                uiText(if (isListening) R.string.overlay_listening else R.string.overlay_press_start),
                style.copy(color = style.color.copy(alpha = 0.8f), fontWeight = FontWeight.Medium), lineCount
            )
            else -> TranslatedText(shown, fade, pager, settings.style, style, lineCount, growth.takeIf { settings.growsWithText })
        }
    }
}

@Composable
private fun TranslatedText(shown: ShownSubtitles, fade: LingerFade, pager: SubtitlePager, subtitleStyle: SubtitleStyle, style: TextStyle, lineCount: Int, growth: WindowGrowth?) {
    val modifier = Modifier.testTag("floating_translated_subtitle_text")
    when (subtitleStyle) {
        SubtitleStyle.ROLL_UP -> RollUpSubtitles(
            revealWordByWord(shown.rollLines, onNewWords = { fade.readableUntil = it }), shown.rollLines, lineCount, style, growth,
            onReadingBack = { fade.isReadingBack = it }, modifier = modifier
        )
        SubtitleStyle.MOVIE -> MovieSubtitleText(
            pager, shown.pagerVersion, lineCount, style,
            onCardShown = { until ->
                fade.readableUntil = until
                fade.onSpeech()
            },
            modifier = modifier
        )
        SubtitleStyle.LIVE -> {
            // Older sentences muted, the newest bold; only the last lines that fit are shown
            val lines = shown.finished.takeLast(lineCount) + listOfNotNull(shown.draft)
            val text = buildAnnotatedString {
                lines.dropLast(1).forEach { line ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = style.color.copy(alpha = 0.7f))) { append(line) }
                    append("\n")
                }
                append(lines.last())
            }
            TailText(text, lineCount, style, fixedHeight = true, modifier = modifier)
        }
    }
}

@Composable
private fun OriginalText(text: String, settings: OverlaySettings, translationStyle: TextStyle) {
    TailText(
        text = AnnotatedString(text),
        visibleLines = 1,
        style = translationStyle.copy(
            fontSize = (settings.fontSizeSp - 3.5f).coerceAtLeast(11f).sp,
            fontWeight = FontWeight.Normal,
            color = settings.theme.originalTextColor,
            textDirection = textDirectionOf(text)
        ),
        modifier = Modifier.padding(bottom = 2.dp)
    )
}

@Composable
private fun translationStyle(settings: OverlaySettings): TextStyle {
    val textColor = settings.theme.textColor
    // Even all round, in the opposite of the text's brightness, so letters stand out from any
    // video that shows through. In dp: in pixels it all but vanished on sharp screens.
    val shadow = if (!settings.isTextOutlineShadowEnabled) Shadow.None else Shadow(
        color = outlineColorFor(textColor),
        offset = Offset.Zero,
        blurRadius = with(LocalDensity.current) { settings.textShadowRadius.coerceAtLeast(1f).dp.toPx() }
    )
    return TextStyle(
        fontSize = settings.fontSizeSp.sp,
        fontWeight = FontWeight.Bold,
        color = textColor,
        shadow = shadow,
        textAlign = settings.alignment.textAlign(),
        // Every line gets the same height in whole pixels, so the box fits a whole number of lines and
        // the text doesn't move by a pixel with every new one
        lineHeight = with(LocalDensity.current) { ceil((settings.fontSizeSp * LINE_SPACING).sp.toPx()).toSp() },
        lineHeightStyle = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None)
    )
}

@Composable
private fun PlaceholderText(text: String, style: TextStyle, lineCount: Int) {
    Box(modifier = Modifier.fillMaxWidth().height(heightOf(lineCount, style)), contentAlignment = Alignment.CenterStart) {
        SubtitleText(AnnotatedString(text), style, maxLines = lineCount, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
    }
}

private fun SubtitleAlignment.textAlign(): TextAlign = when (this) {
    SubtitleAlignment.AUTO -> TextAlign.Start
    SubtitleAlignment.LEFT -> TextAlign.Left
    SubtitleAlignment.CENTER -> TextAlign.Center
    SubtitleAlignment.RIGHT -> TextAlign.Right
}

/** Returns the text if it is real subtitle content, or null for placeholders and blanks. */
private fun displayableText(raw: String): String? {
    val lines = raw.trim().split("\n").map { it.trim() }.filter { it.isNotBlank() }
    return lines.joinToString(" ").ifBlank { null }
}
