/*
 * Copyright (C) 2022 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 *
 * Adapted from Metrolist's SquigglySlider, ported from mpvEx:
 * https://github.com/marlboro-advance/mpvEx
 *
 * From Metrolist (https://github.com/MetrolistGroup/Metrolist), changed for Aeri in December 2026.
 * This covers the wave and its motion, and alongTo (from WaveGeometry.kt). See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.np.SeekWay
import kotlinx.coroutines.delay

/** How long one wave is, how far it goes up and down, and how far it moves in a second, each in line widths. */
private const val LENGTH = 10f
private const val HEIGHT = 0.75f
private const val SPEED = 4f

/**
 * The wave moves this long after it last did, at the soonest. Between one and two frames of a 60 Hz
 * screen, so it is 30 times a second there, 45 at 90 Hz and 40 at 120 Hz.
 */
private const val FRAME_NANOS = 20_000_000L

/** No frame is asked for this soon after the wave moved. */
private const val REST_MS = 15L

private val Rise = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
private val Fall = CubicBezierEasing(0f, 0f, 0f, 1f)

/** The wave of a played part ([drawSquiggle]): how high it is, 0 to 1, and how far along. Both are read only as it is drawn. */
@Stable
internal class Squiggle(private val rise: State<Float>) {
    val height: Float get() = rise.value

    /** How much of a wave it has moved, 0 to 1. */
    var phase by mutableFloatStateOf(0f)

    val path = Path()
    val shown = Path()
    val measure = PathMeasure()
}

/** Whether the wave moves on a frame that comes [since] ns after the one it last moved on. */
internal fun squiggleMoves(since: Long): Boolean = since >= FRAME_NANOS

/**
 * A wave while [waving], that eases flat when not. It travels only while it [runs], too; standing
 * still it costs nothing. With Reduce motion it is always flat.
 */
@Composable
internal fun rememberSquiggle(waving: Boolean, runs: Boolean): Squiggle {
    val motion = LocalMotion.current
    val up = waving && !motion.still
    val going = up && runs
    val rise = animateFloatAsState(
        if (up) 1f else 0f,
        if (up) motion.moveTween(800, Rise, delay = 60) else motion.moveTween(550, Fall),
        label = "squiggle",
    )
    val wave = remember(rise) { Squiggle(rise) }
    LaunchedEffect(wave, going) {
        if (!going) return@LaunchedEffect
        // No frames come while the app is hidden, so it stands still then.
        var last = withFrameNanos { it }
        while (true) {
            delay(REST_MS)
            var now = withFrameNanos { it }
            while (!squiggleMoves(now - last)) now = withFrameNanos { it }
            // After a pause it goes on from where it was.
            wave.phase = (wave.phase + minOf(now - last, 100_000_000L) / 1e9f * SPEED / LENGTH) % 1f
            last = now
        }
    }
    return wave
}

/**
 * A song's progress: a wave as far as it has played ([share], 0 to 1), then a flat [track] with the
 * part that has [loaded] in [more]. The line is [stroke] thick around [y], from [inset] to as far
 * from the other end; with a [thumb] so tall there is an upright one at the place. All in px.
 */
internal fun DrawScope.drawSquiggle(
    wave: Squiggle,
    y: Float,
    inset: Float,
    stroke: Float,
    share: Float,
    loaded: Float,
    played: Color,
    track: Color,
    more: Color = Color.Transparent,
    thumb: Float = 0f,
    alpha: Float = 1f,
) {
    val from = inset + stroke / 2f
    val to = size.width - from
    if (to <= from) return
    val x = if (thumb > 0f) SeekWay.knob(share, size.width, stroke / 2f, rtl = false).coerceIn(from, to) else from + (to - from) * share
    val tall = wave.height * HEIGHT * stroke
    val length = stroke * LENGTH
    // Drawn from the left, and turned around where the language runs from the right.
    scale(if (layoutDirection == LayoutDirection.Rtl) -1f else 1f, 1f) {
        if (x < to) drawLine(track, Offset(x, y), Offset(to, y), stroke, StrokeCap.Round, alpha = alpha)
        val ready = from + (to - from) * loaded
        if (ready > x) drawLine(more, Offset(x, y), Offset(ready, y), stroke, StrokeCap.Round, alpha = alpha)
        if (x > from) {
            if (tall < 0.05f) {
                drawLine(played, Offset(from, y), Offset(x, y), stroke, StrokeCap.Round, alpha = alpha)
            } else {
                val path = wave.path
                path.rewind()
                var at = -wave.phase * length - length / 2f
                var side = 1f
                path.moveTo(at, y + tall)
                while (at < x) {
                    val next = at + length / 2f
                    val middle = at + length / 4f
                    path.cubicTo(middle, y + side * tall, middle, y - side * tall, next, y - side * tall)
                    side = -side
                    at = next
                }
                // Cut where the line starts, so that its round end is there wherever the wave is.
                wave.measure.setPath(path, false)
                val whole = wave.measure.length
                wave.shown.rewind()
                wave.measure.getSegment(alongTo(from, whole) { wave.measure.getPosition(it).x }, whole, wave.shown, true)
                clipRect(0f, y - tall - stroke, x, y + tall + stroke) {
                    drawPath(wave.shown, played, alpha = alpha, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
        }
        if (thumb > 0f) {
            drawRoundRect(played, Offset(x - stroke / 2f, y - thumb / 2f), Size(stroke, thumb), CornerRadius(stroke / 2f), alpha = alpha)
        }
    }
}

/** How far along a line [whole] long it gets to [x]; [xAt] says where it is after so much of it, and only ever goes up. */
internal inline fun alongTo(x: Float, whole: Float, xAt: (Float) -> Float): Float {
    var before = 0f
    var after = whole
    repeat(20) {
        val middle = (before + after) / 2f
        if (xAt(middle) < x) before = middle else after = middle
    }
    return after
}

/** The seek bar in the Material You look: the [wave], 4 thick, with an upright thumb that grows under a finger ([touch], 1 to 1.4). */
internal fun Modifier.seekSquiggle(
    wave: Squiggle,
    fraction: () -> Float,
    loaded: () -> Float,
    /** Read so the bar is drawn again when it changes: the position it was last drawn for. */
    frame: () -> Long,
    touch: () -> Float,
    played: Color,
    track: Color,
    more: Color,
): Modifier = graphicsLayer {}.drawBehind {
    // In a layer of its own: the wave moves all the time, and only the bar is drawn again for it.
    frame()
    drawSquiggle(
        wave, y = size.height / 2f, inset = 0f, stroke = 4.dp.toPx(), share = fraction(), loaded = loaded(),
        played = played, track = track, more = more, thumb = 20.dp.toPx() * touch(),
    )
}
