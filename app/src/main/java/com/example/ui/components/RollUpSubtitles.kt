package com.example.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.i18n.uiText
import com.example.overlay.DEFAULT_ROLL_UP_HISTORY
import kotlinx.coroutines.delay

// Long enough to fill a wide window, short enough to lay out again with every word
private const val ROLL_BLOCK_CHARS = 400
private const val ROLL_UP_RESYNC_MS = 8_000L

/** One sentence in Roll-up style. [id] is the utterance id, so a draft and its final share a line. */
data class RollLine(
    val id: Long,
    val text: String,
    val isFinal: Boolean,
    // Begins on a new line; the others go on right after the sentence before them
    val startsBlock: Boolean = true
)

/** Sentences that are shown as one flowing text, oldest first. */
fun rollBlocks(lines: List<RollLine>): List<List<RollLine>> {
    val blocks = mutableListOf<MutableList<RollLine>>()
    for (line in lines) {
        if (line.startsBlock || blocks.isEmpty()) blocks += mutableListOf(line) else blocks.last() += line
    }
    return blocks
}

/**
 * Applies one translation result to the Roll-up lines (oldest first). A draft or final of the
 * newest utterance replaces it in place; a newer utterance adds a line; a late final for an
 * older line updates that line. A draft never replaces a final.
 */
fun updateRollLines(
    lines: List<RollLine>,
    utteranceId: Long,
    text: String,
    isFinal: Boolean,
    // Past lines kept for scrolling back (the setting); older ones are dropped
    limit: Int = DEFAULT_ROLL_UP_HISTORY,
    // Scrolled back: a new sentence begins its own block, so the text being read doesn't move
    isReadingBack: Boolean = false
): List<RollLine> {
    val index = lines.indexOfLast { it.id == utteranceId }
    if (index >= 0) {
        val existing = lines[index]
        if (existing.isFinal && !isFinal) return lines
        return lines.toMutableList().also { it[index] = existing.copy(text = text, isFinal = isFinal) }
    }
    val newest = lines.lastOrNull()
    // An older utterance that is no longer on the list: too late to show
    if (newest != null && utteranceId in 1 until newest.id) return lines
    val finished = lines.filter { it.isFinal }
    val openBlock = rollBlocks(finished).lastOrNull()
    val startsBlock = isReadingBack || openBlock == null || openBlock.sumOf { it.text.length + 1 } >= ROLL_BLOCK_CHARS
    return (finished + RollLine(utteranceId, text, isFinal, startsBlock)).takeLast(limit.coerceAtLeast(1))
}

/**
 * Roll-up subtitles: sentences flow on after each other and fill the window's width, however wide
 * it is made; the newest is at the bottom, older ones roll up and fade.
 * Scroll up to reread; a "Live" button (or 8 s without touching) returns to the newest line.
 *
 * Built so scrolling never glitches:
 * - reverseLayout keeps the list anchored to the bottom, so a growing draft pushes older lines
 *   up instead of jumping;
 * - each block has a stable key (its first utterance id), and while you are scrolled back new
 *   sentences begin a new block, so they never move the line you are reading;
 * - every sentence has the same weight: bold turning normal would move the words after it;
 * - it only follows new text while you are at the bottom and not touching it.
 */
@Composable
fun RollUpSubtitles(
    lines: List<RollLine>,
    visibleLines: Int,
    style: TextStyle,
    onReadingBack: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val newestFirst = remember(lines) { rollBlocks(lines).asReversed() }
    val listState = rememberLazyListState()
    val following = rememberFollowing(listState, lines.lastOrNull(), onReadingBack)
    Box(modifier = modifier.fillMaxWidth().height(heightOf(visibleLines, style)).clipToBounds()) {
        LazyColumn(state = listState, reverseLayout = true, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(newestFirst, key = { _, block -> block.first().id }) { index, block ->
                val text = remember(block, index, style.color) { blockText(block, hasNewest = index == 0, style.color) }
                SubtitleText(
                    text = text,
                    style = style,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp)
                        .animateItem(
                            fadeInSpec = tween(durationMillis = 220),
                            placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            fadeOutSpec = tween(durationMillis = 150)
                        )
                )
            }
        }
        // Scrolled back: one tap returns to the newest line
        if (!following.value) LiveButton(onClick = { following.value = true }, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** Everything but the newest sentence is a little fainter. */
private fun blockText(block: List<RollLine>, hasNewest: Boolean, color: Color): AnnotatedString = buildAnnotatedString {
    block.forEachIndexed { i, line ->
        if (i > 0) append(" ")
        val isNewest = hasNewest && i == block.lastIndex
        withStyle(SpanStyle(color = if (isNewest) color else color.copy(alpha = 0.78f))) { append(line.text) }
    }
}

/** True while the list follows the newest line; touching it stops that, reaching the bottom resumes it. */
@Composable
private fun rememberFollowing(listState: LazyListState, newest: RollLine?, onReadingBack: (Boolean) -> Unit): MutableState<Boolean> {
    val isDragging by listState.interactionSource.collectIsDraggedAsState()
    val state = remember { mutableStateOf(true) }
    var following by state
    val currentOnReadingBack by rememberUpdatedState(onReadingBack)
    LaunchedEffect(isDragging) {
        if (isDragging) following = false
    }
    LaunchedEffect(following) { currentOnReadingBack(!following) }
    DisposableEffect(Unit) { onDispose { currentOnReadingBack(false) } }
    LaunchedEffect(listState) {
        // Checked again when a fling stops, so flinging back to the bottom also resumes it
        snapshotFlow {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 &&
                !listState.isScrollInProgress
        }.collect { settledAtBottom -> if (settledAtBottom) following = true }
    }
    // Back to live after 8 s without touching
    LaunchedEffect(following, isDragging) {
        if (!following && !isDragging) {
            delay(ROLL_UP_RESYNC_MS)
            following = true
        }
    }
    // Follow new lines and a growing draft while live. Touching the list turns following off
    // (and a finger always takes over from this scroll), so it never fights the user.
    LaunchedEffect(newest?.id, newest?.text, following) {
        if (following && newest != null) listState.animateScrollToItem(0)
    }
    return state
}

@Composable
private fun LiveButton(onClick: () -> Unit, modifier: Modifier) {
    Row(
        modifier = modifier
            .padding(end = 18.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .testTag("roll_up_live_button"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(uiText(R.string.overlay_live), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimary)
        Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = uiText(R.string.overlay_back_to_live),
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(14.dp)
        )
    }
}
