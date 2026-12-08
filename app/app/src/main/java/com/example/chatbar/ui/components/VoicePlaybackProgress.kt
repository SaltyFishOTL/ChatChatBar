package com.example.chatbar.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.example.chatbar.ui.kit.ChatBarTheme
import kotlin.math.abs

internal fun voicePlaybackTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0L) / 1_000L
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** A 48dp touch target for both tap and drag, independent of the row's play/long-press action. */
@Composable
internal fun VoicePlaybackProgress(
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    contentDescription: String,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val seekable = enabled && durationMs > 0L
    val currentOnSeek by rememberUpdatedState(onSeek)
    var dragged by remember(seekable, durationMs) { mutableStateOf<Float?>(null) }
    val progress = dragged ?: if (durationMs > 0L) (positionMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f) else 0f
    fun seek(fraction: Float) = currentOnSeek((fraction.coerceIn(0f, 1f).toDouble() * durationMs).toLong())
    Box(
        modifier.height(48.dp)
            .semantics {
                this.contentDescription = contentDescription
                progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
                if (seekable) setProgress { target ->
                    if (!target.isFinite()) false else { seek(target); true }
                }
            }
            .focusable(seekable)
            .pointerInput(seekable, durationMs) {
                if (!seekable) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var dragging = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val delta = change.position - down.position
                            // Leave vertical movement to the timeline, and do not turn its up
                            // event into a tap seek, even if it later returns near the down point.
                            if (!dragging && abs(delta.y) > viewConfiguration.touchSlop &&
                                abs(delta.y) >= abs(delta.x)) break
                            val fraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            if (!change.pressed) {
                                change.consume()
                                seek(fraction)
                                break
                            }
                            if (!dragging && abs(delta.x) > viewConfiguration.touchSlop) dragging = true
                            if (dragging) {
                                change.consume()
                                dragged = fraction
                            }
                        }
                    } finally { dragged = null }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).background(ChatBarTheme.colors.muted, RoundedCornerShape(2.dp)))
        Box(Modifier.fillMaxWidth(progress).height(4.dp).background(ChatBarTheme.colors.primary, RoundedCornerShape(2.dp)))
    }
}
