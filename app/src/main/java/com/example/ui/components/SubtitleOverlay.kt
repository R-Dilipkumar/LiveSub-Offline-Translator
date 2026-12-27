package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.i18n.uiText
import com.example.overlay.MAX_OVERLAY_LINES
import com.example.overlay.OVERLAY_BACKGROUND_OPACITY_RANGE
import com.example.overlay.OverlaySettings
import com.example.overlay.OverlaySubtitle
import com.example.overlay.OverlayTheme
import com.example.overlay.SubtitleStyle
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

private const val DOUBLE_TAP_HINT_AFTER_HIDE_MS = 3_000L
/** Height of a subtitle line, in letter sizes. */
internal const val LINE_SPACING = 1.42f

/**
 * The floating subtitle window drawn over other apps by FloatingSubtitleService.
 *
 * - Controls shown: a slim top bar (drag handle, lock, pause, settings, close) and a resize
 *   grip in the bottom-right corner.
 * - Subtitles only: double-tap the window to hide the controls and keep just the text on its
 *   background. Double-tap again to bring them back.
 * - Drag anywhere to move the window (unless locked). Drag the grip sideways to change the
 *   width, up or down to change the number of lines.
 *
 * Window position and size are owned by the service; this composable reports gestures.
 */
@Composable
fun SubtitleOverlay(
    subtitles: Flow<OverlaySubtitle>,
    partialText: String,
    isListening: Boolean,
    settings: OverlaySettings,
    onSettingsChanged: (OverlaySettings) -> Unit,
    onClose: () -> Unit,
    onMove: (dx: Float, dy: Float) -> Unit,
    onMoveEnd: () -> Unit,
    onResizeWidth: (dx: Float) -> Unit,
    onResizeEnd: () -> Unit,
    onControlsVisibilityChanged: (visible: Boolean, controlsHeightPx: Int) -> Unit,
    modifier: Modifier = Modifier,
    // How far the window can get longer before it reaches the bottom of the screen
    roomBelowPx: () -> Int = { Int.MAX_VALUE }
) {
    var controlsVisible by remember { mutableStateOf(true) }
    var showSettings by remember { mutableStateOf(false) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var isTextGone by remember { mutableStateOf(false) }
    val currentOnControlsChanged by rememberUpdatedState(onControlsVisibilityChanged)
    fun toggleControls() {
        // Report before hiding, while the bar's height is still known
        currentOnControlsChanged(!controlsVisible, headerHeightPx)
        controlsVisible = !controlsVisible
        if (!controlsVisible) showSettings = false
    }

    Box(
        modifier = modifier
            .windowBackground(settings, controlsVisible, isFaint = isTextGone && !controlsVisible)
            // Double-tap anywhere (outside the buttons) switches between controls and subtitles only
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { toggleControls() }) }
            // Drag anywhere to move, except in Roll-up, where dragging the text scrolls it
            // (the top bar still moves the window)
            .movesWindow(isEnabled = !settings.isLocked && settings.style != SubtitleStyle.ROLL_UP, onMove, onMoveEnd)
            .testTag("floating_subtitle_window")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Shown/hidden instantly: the service shifts the window by the bar's height at the
            // same time, so the subtitles stay where they are on screen
            if (controlsVisible) {
                OverlayHeader(
                    settings, isListening, showSettings, onSettingsChanged,
                    onToggleSettings = { showSettings = !showSettings }, onClose = onClose,
                    modifier = Modifier.onSizeChanged { headerHeightPx = it.height }.movesWindow(isEnabled = !settings.isLocked, onMove, onMoveEnd)
                )
            }
            SubtitleContent(
                subtitles, partialText, isListening, settings,
                onTextGone = { isTextGone = it }, roomBelowPx = roomBelowPx,
                // At the bottom there is room for the double-tap hint, which used to lie on the last line
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = if (controlsVisible) 6.dp else 12.dp, bottom = 16.dp)
            )
            AnimatedVisibility(visible = controlsVisible && showSettings) {
                OverlaySettingsPanel(settings = settings, onSettingsChanged = onSettingsChanged)
            }
        }
        if (!showSettings) DoubleTapHint(controlsVisible, settings.theme.textColor)
        if (controlsVisible && !settings.isLocked && !showSettings) ResizeGrip(settings, onSettingsChanged, onResizeWidth, onResizeEnd)
    }
}

/** The box turns faint once its text has faded, and stays as a mark of where the window is. */
@Composable
private fun Modifier.windowBackground(settings: OverlaySettings, controlsVisible: Boolean, isFaint: Boolean): Modifier {
    val strength = animateFloatAsState(if (isFaint) 0.35f else 1f, animationSpec = tween(durationMillis = 400), label = "box_strength")
    val theme = settings.theme
    val shape = RoundedCornerShape(if (controlsVisible) 18.dp else 14.dp)
    return fillMaxWidth()
        .padding(4.dp)
        .clip(shape)
        // Read while drawing, so the fade doesn't recompose the window
        .drawBehind { drawRect(theme.backgroundColor.copy(alpha = settings.opacity.coerceIn(OVERLAY_BACKGROUND_OPACITY_RANGE) * strength.value)) }
        .then(if (controlsVisible) Modifier.border(1.dp, theme.borderColor.copy(alpha = 0.5f), shape) else Modifier)
}

@Composable
private fun Modifier.movesWindow(isEnabled: Boolean, onMove: (dx: Float, dy: Float) -> Unit, onMoveEnd: () -> Unit): Modifier {
    val currentOnMove by rememberUpdatedState(onMove)
    val currentOnMoveEnd by rememberUpdatedState(onMoveEnd)
    return pointerInput(isEnabled) {
        if (!isEnabled) return@pointerInput
        detectDragGestures(onDragEnd = { currentOnMoveEnd() }) { change, drag ->
            change.consume()
            currentOnMove(drag.x, drag.y)
        }
    }
}

/**
 * Faint double-tap reminder: always while the controls show, and for a few seconds after
 * hiding them (so it is clear how to get them back).
 */
@Composable
private fun BoxScope.DoubleTapHint(controlsVisible: Boolean, textColor: Color) {
    var isShown by remember { mutableStateOf(true) }
    LaunchedEffect(controlsVisible) {
        isShown = true
        if (!controlsVisible) {
            delay(DOUBLE_TAP_HINT_AFTER_HIDE_MS)
            isShown = false
        }
    }
    val alpha by animateFloatAsState(if (isShown) 1f else 0f, animationSpec = tween(durationMillis = 600), label = "double_tap_hint")
    if (alpha == 0f) return
    SubtitleText(
        text = AnnotatedString(uiText(if (controlsVisible) R.string.overlay_hide_controls else R.string.overlay_show_controls)),
        style = TextStyle(
            fontSize = 10.sp,
            lineHeight = 11.sp,
            textAlign = TextAlign.Center,
            color = textColor.copy(alpha = 0.65f * alpha),
            // Its outline replaces the background when that is faint or off
            shadow = Shadow(outlineColorFor(textColor))
        ),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 1.dp).testTag("double_tap_hint")
    )
}

/** Sideways changes the width, up/down changes the number of lines. */
@Composable
private fun BoxScope.ResizeGrip(settings: OverlaySettings, onSettingsChanged: (OverlaySettings) -> Unit, onResizeWidth: (dx: Float) -> Unit, onResizeEnd: () -> Unit) {
    val currentSettings by rememberUpdatedState(settings)
    val currentOnSettingsChanged by rememberUpdatedState(onSettingsChanged)
    val currentOnResizeWidth by rememberUpdatedState(onResizeWidth)
    val currentOnResizeEnd by rememberUpdatedState(onResizeEnd)
    // Dragging this far up or down is one line less or more
    val lineStepPx = with(LocalDensity.current) { (settings.fontSizeSp * LINE_SPACING).sp.toPx() } * 0.8f
    Box(
        modifier = Modifier
            // Always the right corner: the window grows to the right, also on phones set
            // to a right-to-left language, where "end" is the left
            .align(AbsoluteAlignment.BottomRight)
            .size(36.dp)
            .pointerInput(lineStepPx) {
                var verticalTravel = 0f
                detectDragGestures(onDragStart = { verticalTravel = 0f }, onDragEnd = { currentOnResizeEnd() }) { change, drag ->
                    change.consume()
                    currentOnResizeWidth(drag.x)
                    verticalTravel += drag.y
                    if (abs(verticalTravel) > lineStepPx) {
                        val lines = (currentSettings.maxSubtitleLines + if (verticalTravel > 0) 1 else -1).coerceIn(1, MAX_OVERLAY_LINES)
                        if (lines != currentSettings.maxSubtitleLines) {
                            verticalTravel = 0f
                            currentOnSettingsChanged(currentSettings.copy(maxSubtitleLines = lines))
                        }
                    }
                }
            }
            // In the very corner, beside the last letters instead of on them
            .padding(4.dp)
            .testTag("overlay_resize_grip"),
        contentAlignment = AbsoluteAlignment.BottomRight
    ) {
        Icon(
            imageVector = Icons.Default.OpenInFull,
            contentDescription = uiText(R.string.overlay_resize),
            tint = settings.theme.textColor.copy(alpha = 0.7f),
            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = 90f }
        )
    }
}

@Composable
private fun OverlayHeader(
    settings: OverlaySettings,
    isListening: Boolean,
    isSettingsOpen: Boolean,
    onSettingsChanged: (OverlaySettings) -> Unit,
    onToggleSettings: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val theme = settings.theme
    val quietTint = theme.textColor.copy(alpha = 0.8f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            // Always solid enough for the buttons, also when the subtitles' own background is faint
            .background(theme.headerColor.copy(alpha = 0.85f))
            .padding(start = 6.dp, end = 2.dp, top = 1.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.DragIndicator,
            contentDescription = null,
            tint = theme.textColor.copy(alpha = if (settings.isLocked) 0.2f else 0.5f),
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        HeaderStatus(theme, isListening, settings.isPaused, modifier = Modifier.weight(1f))
        HeaderButton(
            icon = if (settings.isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
            description = uiText(if (settings.isLocked) R.string.overlay_unlock else R.string.overlay_lock),
            tint = if (settings.isLocked) theme.activeColor else quietTint,
            tag = "lock_subtitle_button"
        ) { onSettingsChanged(settings.copy(isLocked = !settings.isLocked)) }
        HeaderButton(
            icon = if (settings.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
            description = uiText(if (settings.isPaused) R.string.overlay_resume else R.string.overlay_pause),
            tint = quietTint,
            tag = "pause_subtitle_button"
        ) { onSettingsChanged(settings.copy(isPaused = !settings.isPaused)) }
        HeaderButton(Icons.Default.Tune, uiText(R.string.overlay_settings), if (isSettingsOpen) theme.activeColor else quietTint, "adjust_subtitle_style_button", onToggleSettings)
        HeaderButton(Icons.Default.Close, uiText(R.string.overlay_close), quietTint, "close_subtitle_button", onClose)
    }
}

@Composable
private fun HeaderStatus(theme: OverlayTheme, isListening: Boolean, isPaused: Boolean, modifier: Modifier) {
    val (text, color) = when {
        !isListening -> uiText(R.string.overlay_not_listening) to theme.textColor.copy(alpha = 0.35f)
        isPaused -> uiText(R.string.overlay_paused) to Color(0xFFF59E0B)
        else -> uiText(R.string.overlay_live) to Color(0xFF22C55E)
    }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = theme.textColor.copy(alpha = 0.85f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeaderButton(
    icon: ImageVector,
    description: String,
    tint: Color,
    tag: String,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(width = 42.dp, height = 40.dp).testTag(tag)) {
        Icon(imageVector = icon, contentDescription = description, tint = tint, modifier = Modifier.size(19.dp))
    }
}
