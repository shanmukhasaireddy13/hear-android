package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.delay

/**
 * One drifting shape: [size] across, its box placed [x] from the left (or the right edge when
 * [fromRight]) and [y] from the top (or the bottom edge when [fromBottom]), as the design's CSS
 * places them. It drifts between three keyframes ([dx], [dy] in dp, [s] scale) over [periodS]
 * seconds, there and back, eased in and out.
 */
private class Shape(
    val size: Dp,
    val x: Dp,
    val y: Dp,
    val fromRight: Boolean,
    val fromBottom: Boolean,
    val periodS: Float,
    val dx: FloatArray,
    val dy: FloatArray,
    val s: FloatArray,
)

private val shapes = listOf(
    Shape(560.dp, (-230).dp, (-210).dp, fromRight = false, fromBottom = false, periodS = 26f, floatArrayOf(0f, 120f, 40f), floatArrayOf(0f, 90f, 220f), floatArrayOf(1f, 1.25f, 0.9f)),
    Shape(480.dp, (-250).dp, 240.dp, fromRight = true, fromBottom = false, periodS = 32f, floatArrayOf(0f, -140f, -60f), floatArrayOf(0f, 120f, -80f), floatArrayOf(1.1f, 0.85f, 1.2f)),
    Shape(440.dp, (-170).dp, (-230).dp, fromRight = false, fromBottom = true, periodS = 29f, floatArrayOf(0f, 160f, 220f), floatArrayOf(0f, -120f, -20f), floatArrayOf(0.9f, 1.2f, 1f)),
)

/** CSS ease-in-out. */
private val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/**
 * The drift steps this often. The shapes move about 10 dp a second and have no edges, so
 * 15 steps a second look as smooth as 60 at a quarter of the frames.
 */
private const val STEP_MS = 66L

/**
 * The lights behind every page, in the look that has them: three soft shapes in the cover's colors. Each shape is
 * drawn once into its own layer; the drift only moves and scales the layers, so a step
 * redraws nothing. A cover change crossfades the shapes over 1100 ms.
 *
 * The shapes drift only while [drifting] (the caller turns it off when the app is hidden, Now
 * Playing covers it or nothing plays) and the motion allows it (not in Lite, Reduce motion or
 * with motion off); otherwise they stay where they are, which costs no frames at all.
 */
@Composable
fun AmbientTint(theme: Theme, drifting: Boolean, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    // A look with no lights behind its pages has nothing to move or draw.
    val none = theme.to.tint1.alpha == 0f
    val clock = rememberDriftClock(drifting && !none)

    // The colors shown, and the ones fading out after a cover change.
    val target = theme.to
    var front by remember { mutableStateOf(target) }
    var back by remember { mutableStateOf<Tokens?>(null) }
    val mix = remember { Animatable(1f) }
    LaunchedEffect(target) {
        if (target == front) return@LaunchedEffect
        back = front
        front = target
        mix.snapTo(0f)
        mix.animateTo(1f, motion.fadeTween(1100, ColorEase))
        back = null
    }

    if (none && back == null) return
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val w = maxWidth
        val h = maxHeight
        back?.let { b -> Shapes(b, w, h, clock) { 1f - mix.value } }
        Shapes(front, w, h, clock) { mix.value }
    }
}

/**
 * Seconds of drift so far, for what moves behind the screens. It counts only while [moving] and the
 * motion allows it (not in Lite, with Reduce motion or with motion off), in steps of [stepMs]; in
 * between it stands still, and so does what reads it.
 */
@Composable
internal fun rememberDriftClock(moving: Boolean, stepMs: Long = STEP_MS): () -> Float {
    val motion = LocalMotion.current
    // Never while the app is out of sight, whoever asks.
    val shown by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val on = moving && shown.isAtLeast(Lifecycle.State.STARTED) && !motion.lite && !motion.still
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(on, motion.dm, stepMs) {
        if (!on) return@LaunchedEffect
        var last = System.nanoTime()
        while (true) {
            delay(stepMs)
            val now = System.nanoTime()
            // At 2x speed (dm 0.5) the drift runs twice as fast.
            clock.floatValue += (now - last) / 1e9f / motion.dm
            last = now
        }
    }
    return remember(clock) { { clock.floatValue } }
}

@Composable
private fun BoxScope.Shapes(t: Tokens, w: Dp, h: Dp, clock: () -> Float, alpha: () -> Float) {
    val colors = listOf(t.tint1, t.tint2, t.tint3)
    Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha() }) {
        shapes.forEachIndexed { i, s -> ShapeLayer(s, colors[i], w, h, clock) }
    }
}

@Composable
private fun BoxScope.ShapeLayer(s: Shape, color: Color, w: Dp, h: Dp, clock: () -> Float) {
    val left = if (s.fromRight) w - s.size - s.x else s.x
    val top = if (s.fromBottom) h - s.size - s.y else s.y
    val c = color
    Box(
        Modifier.align(Alignment.TopStart).offset(left, top).requiredSize(s.size)
            .graphicsLayer {
                val (dx, dy, sc) = drift(s, clock())
                translationX = dx * density
                translationY = dy * density
                scaleX = sc
                scaleY = sc
            }
            // Drawn once into the layer: a circle fading from the color at its center to nothing at its edge.
            .drawBehind {
                val r = size.minDimension / 2
                drawCircle(Brush.radialGradient(0f to c, 1f to c.copy(alpha = 0f), center = center, radius = r), radius = r)
            },
    )
}

/** Where [s] is after [t] seconds of drift: dx, dy (dp) and scale. */
private fun drift(s: Shape, t: Float): Triple<Float, Float, Float> {
    // There and back: 0 to 1 over one period, then 1 to 0 over the next.
    val cycle = (t / s.periodS) % 2f
    val u = if (cycle > 1f) 2f - cycle else cycle
    val (a, b, f) = if (u < 0.5f) Triple(0, 1, u / 0.5f) else Triple(1, 2, (u - 0.5f) / 0.5f)
    val e = EaseInOut.transform(f.coerceIn(0f, 1f))
    fun lerp(v: FloatArray) = v[a] + (v[b] - v[a]) * e
    return Triple(lerp(s.dx), lerp(s.dy), lerp(s.s))
}
