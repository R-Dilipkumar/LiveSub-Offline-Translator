package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.TranscriptEntity
import com.example.i18n.uiText
import com.example.ui.components.textDirectionOf
import com.example.ui.theme.CaptionLive
import com.example.ui.theme.CaptionMuted
import com.example.ui.theme.CaptionScreen
import com.example.ui.theme.CaptionText
import java.util.Date

private const val PAST_THE_END = 100_000

private enum class FeedStatus { OFF, PREPARING, LISTENING, PHONE_SILENT, MIC_SILENT }

@Composable
fun LiveFeed(viewModel: AudioTranslatorViewModel, history: List<TranscriptEntity>, modifier: Modifier) {
    val isCapturing by viewModel.isCapturing.collectAsStateWithLifecycle()
    val isPreparing by viewModel.isPreparing.collectAsStateWithLifecycle()
    val hearsNothing by viewModel.hearsNothing.collectAsStateWithLifecycle()
    val isMicMode by viewModel.isMicMode.collectAsStateWithLifecycle()
    val partialSpeech by viewModel.livePartialSpeech.collectAsStateWithLifecycle()
    val translatedSpeech by viewModel.liveDraftTranslation.collectAsStateWithLifecycle()
    LiveFeedCard(
        history = history,
        status = when {
            !isCapturing -> FeedStatus.OFF
            isPreparing -> FeedStatus.PREPARING
            hearsNothing -> if (isMicMode) FeedStatus.MIC_SILENT else FeedStatus.PHONE_SILENT
            else -> FeedStatus.LISTENING
        },
        partialSpeech = partialSpeech,
        translatedSpeech = translatedSpeech,
        modifier = modifier
    )
}

@Composable
private fun LiveFeedCard(
    history: List<TranscriptEntity>,
    status: FeedStatus,
    partialSpeech: String,
    translatedSpeech: String,
    modifier: Modifier = Modifier
) {
    // History is stored newest first; the feed reads top to bottom like a chat
    val feed = remember(history) { history.take(100).asReversed() }
    val showLiveCard = status != FeedStatus.OFF && partialSpeech.isNotBlank()
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_transcript_history_container"),
        shape = RoundedCornerShape(16.dp),
        color = CaptionScreen,
        contentColor = CaptionText
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 8.dp)) {
            if (status != FeedStatus.OFF) ListeningStatus(isPreparing = status == FeedStatus.PREPARING)
            if (status == FeedStatus.PHONE_SILENT) SilenceHint(uiText(R.string.phone_silent))
            if (status == FeedStatus.MIC_SILENT) SilenceHint(uiText(R.string.mic_silent))
            if (feed.isEmpty() && !showLiveCard) EmptyFeed(status)
            else FeedLines(feed, status, partialSpeech.takeIf { showLiveCard }, translatedSpeech)
        }
    }
}

@Composable
private fun SilenceHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = CaptionText,
        modifier = Modifier
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("silence_hint")
    )
}

/** Finished lines, then [liveSpeech]: the sentence being spoken, or null. */
@Composable
private fun FeedLines(feed: List<TranscriptEntity>, status: FeedStatus, liveSpeech: String?, liveTranslation: String) {
    val context = LocalContext.current
    val timeFormat = remember { DateFormat.getTimeFormat(context) }
    val headings = remember(feed, timeFormat) { feed.map { feedHeading(it, timeFormat) } }
    val listState = rememberLazyListState()
    // Keep the newest line in view. By its id: the size stops changing at 100 lines.
    LaunchedEffect(feed.lastOrNull()?.id, liveSpeech, liveTranslation, status) {
        val lastIndex = feed.size - 1 + (if (liveSpeech != null) 1 else 0)
        // To the end of the last line, not its start: a long one can be taller than the feed
        if (lastIndex >= 0) listState.animateScrollToItem(lastIndex, scrollOffset = PAST_THE_END)
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("live_history_feed")) {
        itemsIndexed(items = feed, key = { _, item -> item.id }) { index, item ->
            val heading = headings[index]
            FeedItem(
                original = item.originalText,
                translation = item.translatedText,
                // Lines of the same minute and languages share one heading
                heading = heading.takeIf { index == 0 || it != headings[index - 1] },
                isLive = false,
                onClick = { copyTranscript(context, item) },
                modifier = Modifier.testTag("transcript_history_item_${item.id}")
            )
        }
        if (liveSpeech != null) {
            item {
                FeedItem(liveSpeech, liveTranslation, heading = null, isLive = true, onClick = null, modifier = Modifier.testTag("live_streaming_transcript_card"))
            }
        }
    }
}

fun copyTranscript(context: Context, item: TranscriptEntity) {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("Transcript", "${item.originalText}\n${item.translatedText}"))
    Toast.makeText(context, uiText(R.string.copied), Toast.LENGTH_SHORT).show()
}

private fun feedHeading(item: TranscriptEntity, timeFormat: java.text.DateFormat): String =
    "${timeFormat.format(Date(item.timestamp))}, ${languagePairLabel(item.sourceLanguage, item.targetLanguage)}"

/** One subtitle, set like a subtitle: the translation large, what was said small below it. */
@Composable
private fun FeedItem(
    original: String,
    translation: String,
    heading: String?,
    isLive: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    // Without a translation, what was said is the subtitle. While one may still come it stays small:
    // it changes as it is heard, and would be swapped for the translation.
    val main = if (isLive) translation else translation.ifBlank { original }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .then(if (onClick != null) Modifier.clickable(onClickLabel = uiText(R.string.copy), onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 7.dp)
    ) {
        if (heading != null) {
            Text(
                text = heading,
                style = MaterialTheme.typography.labelSmall,
                color = CaptionMuted,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        if (main.isNotBlank()) {
            Text(
                text = main,
                style = MaterialTheme.typography.bodyLarge.copy(textDirection = textDirectionOf(main)),
                fontWeight = FontWeight.SemiBold,
                color = if (isLive) CaptionLive else CaptionText,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (original.isNotBlank() && original != main) {
            Text(
                text = original,
                style = MaterialTheme.typography.bodySmall.copy(textDirection = textDirectionOf(original)),
                color = CaptionMuted,
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp)
            )
        }
    }
}

@Composable
private fun EmptyFeed(status: FeedStatus) {
    Column(
        // Low on the screen, where subtitles are
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp)
            .testTag("empty_state_container")
    ) {
        Text(
            text = when (status) {
                FeedStatus.OFF -> uiText(R.string.feed_empty)
                FeedStatus.PREPARING -> uiText(R.string.feed_loading)
                else -> uiText(R.string.feed_waiting)
            },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (status == FeedStatus.OFF) CaptionText else CaptionLive,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = when (status) {
                FeedStatus.OFF -> uiText(R.string.feed_empty_text)
                FeedStatus.PREPARING -> uiText(R.string.feed_loading_text)
                else -> uiText(R.string.feed_waiting_text)
            },
            style = MaterialTheme.typography.bodySmall,
            color = CaptionMuted,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ListeningStatus(isPreparing: Boolean) {
    val transition = rememberInfiniteTransition(label = "listening")
    val dotAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "listening_dot"
    )
    Row(modifier = Modifier.padding(start = 8.dp, top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                // Read while drawing, so the pulse doesn't recompose anything
                .graphicsLayer { alpha = dotAlpha }
                .clip(CircleShape)
                .background(CaptionLive)
        )
        Spacer(modifier = Modifier.width(7.dp))
        Text(if (isPreparing) uiText(R.string.getting_ready) else uiText(R.string.listening), style = MaterialTheme.typography.labelMedium, color = CaptionText)
    }
}
