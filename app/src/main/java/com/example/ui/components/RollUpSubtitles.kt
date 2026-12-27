package com.example.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.i18n.uiText
import com.example.overlay.DEFAULT_ROLL_UP_HISTORY
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// Long enough to fill a wide window, short enough to lay out again with every word
private const val ROLL_BLOCK_CHARS = 400

// As far as the text can move at once
private const val LINES_ABOVE = 8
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
 *   up, and Glide turns each such jump into a short move;
 * - each block has a stable key (its first utterance id), and while you are scrolled back new
 *   sentences begin a new block, so they never move the line you are reading;
 * - every sentence has the same weight: bold turning normal would move the words after it;
 * - it only follows new text while you are at the bottom and not touching it;
 * - with [growth] the window takes in new lines at the bottom, and nothing moves up.
 */
@Composable
fun RollUpSubtitles(
    lines: List<RollLine>,
    // The same with the words that are still to come
    allLines: List<RollLine>,
    visibleLines: Int,
    style: TextStyle,
    growth: WindowGrowth?,
    onReadingBack: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val newestFirst = remember(lines) { rollBlocks(lines).asReversed() }
    val listState = rememberLazyListState()
    val following = rememberFollowing(listState, newestFirst.firstOrNull()?.first()?.id, onReadingBack)
    val glide = remember { Glide() }
    LaunchedEffect(glide.moves) { glide.finish() }
    val measurer = rememberTextMeasurer()
    val linePx = with(LocalDensity.current) { style.lineHeight.toPx() }
    if (growth != null) GetReadyForSentence(allLines, glide, growth, style, linePx, measurer)
    val extraLines = growth?.extraLines ?: 0
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heightOf(visibleLines + extraLines, style))
            .onSizeChanged { glide.width = it.width }
            .layout { box, constraints ->
                val shorterBy = growth?.onLaidOut(extraLines) ?: 0
                if (shorterBy > 0) glide.moveUp(shorterBy * linePx)
                val placed = box.measure(constraints)
                layout(placed.width, placed.height) { placed.place(0, 0) }
            }
            .clipToBounds()
    ) {
        LazyColumn(
            state = listState, reverseLayout = true,
            // Growing: the first lines fill the empty box from the top, and don't move when more come
            verticalArrangement = if (growth != null) Arrangement.Top else Arrangement.Bottom,
            contentPadding = PaddingValues(top = heightOf(LINES_ABOVE, style)),
            modifier = Modifier.reachingUp(LINES_ABOVE * linePx).graphicsLayer { translationY = glide.remainingPx + (growth?.pendingLines ?: 0) * linePx }
        ) {
            itemsIndexed(newestFirst, key = { _, block -> block.first().id }) { index, block ->
                val text = remember(block, index, style.color) { blockText(block, hasNewest = index == 0, style.color) }
                SubtitleText(
                    text = text,
                    style = style,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (index == 0) Modifier.onSizeChanged { glide.onNewestBlock(block.first().id, it.height, following.value && !listState.isScrollInProgress, growth, linePx, freeLines = if (newestFirst.size == 1) visibleLines + extraLines else 0) } else Modifier)
                )
            }
        }
        // Scrolled back: one tap returns to the newest line
        if (!following.value) LiveButton(onClick = { following.value = true }, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** A new line at the bottom moves the lines above it up smoothly instead of all at once. */
@Stable
private class Glide {
    private var newestBlock = 0L
    private var height = 0
    var remainingPx by mutableFloatStateOf(0f)
        private set
    var moves by mutableIntStateOf(0)
        private set
    var width = 0

    /**
     * Called while the frame is laid out, before it is drawn, so the jump is never seen. [freeLines]:
     * how many the box has, as long as all text fits in it.
     */
    fun onNewestBlock(id: Long, newHeight: Int, isFollowing: Boolean, growth: WindowGrowth?, linePx: Float, freeLines: Int) {
        val grownBy = (if (id == newestBlock) newHeight - height else newHeight).toFloat()
        val isFirst = newestBlock == 0L
        val stillFree = if (growth == null) 0 else (freeLines - (newHeight - grownBy) / linePx).roundToInt().coerceAtLeast(0)
        newestBlock = id
        height = newHeight
        if (!isFollowing || isFirst || grownBy == 0f) return
        val newLines = (grownBy / linePx).roundToInt()
        val needed = (newLines - stillFree).coerceAtLeast(0)
        val taken = if (growth == null || newLines <= 0) 0 else newLines - if (needed > 0) growth.grow(needed, linePx) else 0
        if (taken < newLines || newLines <= 0) moveUp(grownBy - taken * linePx)
    }

    fun moveUp(px: Float) {
        remainingPx += px
        moves++
    }

    /** Lines that the newest block still gets when it is [fullHeight] high. */
    fun linesToCome(id: Long, fullHeight: Int, linePx: Float): Int = ((fullHeight - if (id == newestBlock) height else 0) / linePx).roundToInt()

    suspend fun finish() = animate(remainingPx, 0f, animationSpec = tween(durationMillis = 250)) { value, _ -> remainingPx = value }
}

/**
 * Lets the list reach [px] above its box, where nothing is seen. Lines that slide up are still drawn
 * there: without it they vanish at once, and the top line blinks each time the window grows.
 */
private fun Modifier.reachingUp(px: Float) = layout { list, constraints ->
    val above = px.roundToInt()
    val placed = list.measure(constraints.copy(minWidth = constraints.maxWidth, minHeight = constraints.maxHeight + above, maxHeight = constraints.maxHeight + above))
    layout(placed.width, constraints.maxHeight) { placed.place(0, -above) }
}

/** Looks at a whole new sentence before its first word is shown. */
@Composable
private fun GetReadyForSentence(allLines: List<RollLine>, glide: Glide, growth: WindowGrowth, style: TextStyle, linePx: Float, measurer: TextMeasurer) {
    LaunchedEffect(allLines) {
        val block = rollBlocks(allLines).lastOrNull() ?: return@LaunchedEffect
        if (glide.width == 0) return@LaunchedEffect
        val height = measurer.measure(blockText(block, hasNewest = true, style.color), style, constraints = Constraints(maxWidth = glide.width)).size.height
        growth.prepareFor(glide.linesToCome(block.first().id, height, linePx), linePx)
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
private fun rememberFollowing(listState: LazyListState, newestBlock: Long?, onReadingBack: (Boolean) -> Unit): MutableState<Boolean> {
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
    // Touching the list turns following off (and a finger always takes over from this scroll),
    // so it never fights the user
    LaunchedEffect(following) { if (following) listState.animateScrollToItem(0) }
    // Otherwise the list would stay at the block before; Glide does the moving
    DisposableEffect(newestBlock) {
        if (following) listState.requestScrollToItem(0)
        onDispose { }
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
