package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.PI
import kotlin.math.sin

private const val BARS = 18

/**
 * Bars that move with the sound. The level changes ~25 times a second, so it is read only while
 * drawing: nothing recomposes or is laid out again.
 */
@Composable
fun AudioVisualizer(levelDb: StateFlow<Float>, modifier: Modifier = Modifier) {
    val level = remember { Animatable(0f) }
    LaunchedEffect(levelDb) {
        levelDb.collectLatest { db -> level.animateTo((db / 100f).coerceIn(0f, 1f), tween(durationMillis = 80)) }
    }
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier = modifier.fillMaxWidth().height(36.dp).testTag("audio_visualizer_bar")) {
        val barWidth = 4.dp.toPx()
        val step = barWidth * 2
        val left = (size.width - step * BARS + barWidth) / 2
        for (i in 0 until BARS) {
            // Higher in the middle
            val share = level.value * (0.4f + 0.6f * sin(i * PI / BARS).toFloat())
            val height = 4.dp.toPx() + (32.dp.toPx() * share).coerceIn(4.dp.toPx(), 32.dp.toPx())
            drawRoundRect(color, Offset(left + i * step, (size.height - height) / 2), Size(barWidth, height), CornerRadius(2.dp.toPx()))
        }
    }
}
