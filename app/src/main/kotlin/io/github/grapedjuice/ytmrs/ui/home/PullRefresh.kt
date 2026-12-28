package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** How far the finger pulls to trigger a refresh. */
private val REACH = 110.dp

/** Vertical travel above resting position. */
private val ABOVE = 44.dp

/** Resting position just under the status bar. */
private val TOP = 18.dp

/** A pull on a list that is at its top already, [reach] pixels long. */
internal class Pull(private val reach: Float) {
    private var pulled by mutableFloatStateOf(0f)

    val at: Float get() = (pulled / reach).coerceAtMost(1f)
    val ready: Boolean get() = pulled >= reach

    fun drag(dy: Float): Float {
        val was = pulled
        pulled = (was + dy).coerceIn(0f, reach * 1.25f)
        return if (dy > 0f) dy else pulled - was
    }

    fun put(at: Float) {
        pulled = at * reach
    }
}

/**
 * Custom Hear pull-to-refresh animation: hidden at rest, staggered vector trace with
 * leading spark dot while pulling, and concentric soundwave ripples + equalizer
 * earcup bounce + arch sheen + chasing ear spiral highlight while refreshing.
 */
@Composable
internal fun PullToRefresh(
    enabled: Boolean,
    refreshing: StateFlow<Boolean>,
    refresh: () -> Boolean,
    content: @Composable () -> Unit
) {
    val motion = LocalMotion.current
    val still = motion.still
    val scope = rememberCoroutineScope()
    val reach = with(LocalDensity.current) { REACH.toPx() }
    val pull = remember(reach) { Pull(reach) }
    val busy by refreshing.collectAsState()
    var asked by remember { mutableIntStateOf(0) }
    val leave = remember { Animatable(0f) }
    val phase = remember { Animatable(0f) }
    val on by rememberUpdatedState(enabled)
    val ask by rememberUpdatedState(refresh)
    val moves by rememberUpdatedState(motion)

    val touch = remember(pull, refreshing) {
        object : NestedScrollConnection {
            private var back: Job? = null
            private val free: Boolean get() = !refreshing.value && !leave.isRunning

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f && pull.at > 0f && source == NestedScrollSource.UserInput && free) take(available.y) else Offset.Zero

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f && on && source == NestedScrollSource.UserInput && free) take(available.y) else Offset.Zero

            private fun take(dy: Float): Offset {
                back?.cancel()
                return Offset(0f, pull.drag(dy))
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pull.at == 0f || !free) return Velocity.Zero
                if (pull.ready && ask()) {
                    asked++
                } else {
                    back?.cancel()
                    back = scope.launch {
                        animate(
                            pull.at,
                            0f,
                            animationSpec = if (moves.still) moves.fadeTween(150) else moves.moveTween(220)
                        ) { v, _ -> pull.put(v) }
                    }
                }
                return Velocity(0f, available.y.coerceAtLeast(0f))
            }
        }
    }

    LaunchedEffect(busy, asked, pull) {
        if (refreshing.value) {
            pull.put(1f)
            leave.snapTo(0f)
            while (!still) {
                phase.snapTo(0f)
                phase.animateTo(1f, tween(1250, easing = LinearEasing))
            }
        } else if (pull.at > 0f) {
            leave.animateTo(1f, motion.fadeTween(200, EaseOut))
            pull.put(0f)
            leave.snapTo(0f)
            phase.snapTo(0f)
        }
    }

    val out by remember(pull) { derivedStateOf { pull.at > 0.01f } }
    val loadingLabel = stringResource(R.string.loading)

    Box(Modifier.fillMaxSize().nestedScroll(touch)) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                if (!still && out) {
                    translationY = pull.at * (1f - leave.value) * 58.dp.toPx()
                }
            }
        ) {
            content()
        }
        if (out) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = TOP)
                    .graphicsLayer {
                        val p = pull.at
                        alpha = p * (1f - leave.value)
                        if (!still) {
                            val s = if (busy) {
                                1.0f + 0.06f * sin(phase.value * 2.0 * PI).toFloat()
                            } else {
                                0.60f + 0.52f * p
                            }
                            scaleX = s * (1f - 0.35f * leave.value)
                            scaleY = s * (1f - 0.35f * leave.value)
                            rotationZ = if (busy) {
                                3.5f * sin(phase.value * 2.0 * PI).toFloat()
                            } else {
                                -14f * (1f - p)
                            }
                            translationY = (p - 1f) * ABOVE.toPx()
                        }
                    }
                    .semantics {
                        if (busy) {
                            contentDescription = loadingLabel
                            liveRegion = LiveRegionMode.Polite
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                HearPullMark(
                    size = 52.dp,
                    progress = if (busy) 1f else pull.at,
                    refreshing = busy,
                    refreshPhase = phase.value,
                )
            }
        }
    }
}

@Composable
private fun HearPullMark(
    size: Dp,
    progress: Float,
    refreshing: Boolean,
    refreshPhase: Float,
) {
    val red = Color(0xFFFF2D37)
    val spark = Color(0xFFFF7A80)
    val white = Color.White
    val measure = remember { PathMeasure() }
    val segment = remember { Path() }
    val posOut = remember { FloatArray(2) }

    Canvas(modifier = Modifier.size(size)) {
        val scale = this.size.minDimension / 1024f
        val ox = (this.size.width - 1024f * scale) / 2f
        val oy = (this.size.height - 1024f * scale) / 2f
        val center = Offset(ox + 512f * scale, oy + 530f * scale)

        fun px(v: Float) = ox + v * scale
        fun py(v: Float) = oy + v * scale

        fun drawSegment(path: Path, width: Float, color: Color, start: Float = 0f, end: Float = 1f): Offset? {
            if (end <= start) return null
            val stroke = Stroke(width = width * scale, cap = StrokeCap.Round)
            if (start <= 0.001f && end >= 0.999f) {
                drawPath(path, color = color, style = stroke)
                return null
            }
            measure.setPath(path, false)
            val len = measure.length
            segment.reset()
            measure.getSegment(len * start, len * end, segment, true)
            drawPath(segment, color = color, style = stroke)
            val tip = measure.getPosition(len * end)
            posOut[0] = tip.x
            posOut[1] = tip.y
            return Offset(posOut[0], posOut[1])
        }

        val p = progress.coerceIn(0f, 1f)
        val phase = refreshPhase.coerceIn(0f, 1f)

        // Concentric soundwave ripples while refreshing
        if (refreshing) {
            for (i in 0..1) {
                val rp = (phase + i * 0.5f) % 1f
                val radius = (310f + rp * 200f) * scale
                drawCircle(
                    color = red.copy(alpha = (1f - rp) * 0.45f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 18f * scale),
                )
            }
        }

        val beat = if (refreshing) sin(phase * 2.0 * PI).toFloat() else 0f
        val beatOpp = if (refreshing) sin((phase + 0.5f) * 2.0 * PI).toFloat() else 0f
        val pullSpread = if (refreshing) 0f else (1f - p) * 26f
        val archNodY = if (refreshing) beat * 16f else (1f - p) * 28f
        val cupBounceL = if (refreshing) beat * 38f else 0f
        val cupBounceR = if (refreshing) beatOpp * 38f else 0f

        val arch = Path().apply {
            moveTo(px(209f - pullSpread), py(630f + archNodY))
            lineTo(px(209f - pullSpread), py(519f + archNodY))
            arcTo(
                Rect(px(209f - pullSpread), py(216f + archNodY), px(815f + pullSpread), py(822f + archNodY)),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 180f,
                forceMoveTo = false,
            )
            lineTo(px(815f + pullSpread), py(630f + archNodY))
        }
        val outerL = Path().apply {
            moveTo(px(235f - pullSpread), py(600f - cupBounceL * 0.55f))
            lineTo(px(235f - pullSpread), py(748f + cupBounceL * 0.55f))
        }
        val outerR = Path().apply {
            moveTo(px(789f + pullSpread), py(600f - cupBounceR * 0.55f))
            lineTo(px(789f + pullSpread), py(748f + cupBounceR * 0.55f))
        }
        val innerL = Path().apply {
            moveTo(px(338f - pullSpread * 0.7f), py(599f - cupBounceR * 0.35f))
            lineTo(px(338f - pullSpread * 0.7f), py(749f + cupBounceR * 0.35f))
        }
        val innerR = Path().apply {
            moveTo(px(686f + pullSpread * 0.7f), py(599f - cupBounceL * 0.35f))
            lineTo(px(686f + pullSpread * 0.7f), py(749f + cupBounceL * 0.35f))
        }
        val earOuter = Path().apply {
            moveTo(px(397f), py(521f))
            cubicTo(px(397f), py(449f), px(444f), py(399f), px(512f), py(399f))
            cubicTo(px(580f), py(399f), px(627f), py(449f), px(627f), py(514f))
            cubicTo(px(627f), py(584f), px(573f), py(604f), px(560f), py(665f))
            cubicTo(px(549f), py(719f), px(520f), py(752f), px(476f), py(752f))
            cubicTo(px(440f), py(752f), px(416f), py(730f), px(408f), py(699f))
        }
        val earInner = Path().apply {
            moveTo(px(470f), py(535f))
            cubicTo(px(470f), py(496f), px(488f), py(475f), px(515f), py(475f))
            cubicTo(px(538f), py(475f), px(554f), py(492f), px(554f), py(514f))
            cubicTo(px(554f), py(549f), px(520f), py(555f), px(511f), py(589f))
            quadraticTo(px(503f), py(623f), px(472f), py(616f))
        }

        if (!refreshing && p < 0.999f) {
            drawSegment(arch, 60f, red.copy(alpha = 0.20f))
            drawSegment(outerL, 112f, red.copy(alpha = 0.20f))
            drawSegment(outerR, 112f, red.copy(alpha = 0.20f))
            drawSegment(innerL, 40f, red.copy(alpha = 0.20f))
            drawSegment(innerR, 40f, red.copy(alpha = 0.20f))
            drawSegment(earOuter, 49f, white.copy(alpha = 0.20f))
            drawSegment(earInner, 43f, white.copy(alpha = 0.20f))

            val archP = (p / 0.58f).coerceIn(0f, 1f)
            val cupsP = ((p - 0.14f) / 0.54f).coerceIn(0f, 1f)
            val earP = ((p - 0.30f) / 0.70f).coerceIn(0f, 1f)
            val earInnerP = ((p - 0.50f) / 0.50f).coerceIn(0f, 1f)

            val archTip = drawSegment(arch, 60f, red, 0f, archP)
            drawSegment(outerL, 112f, red, 0f, cupsP)
            drawSegment(outerR, 112f, red, 0f, cupsP)
            drawSegment(innerL, 40f, red, 0f, cupsP)
            drawSegment(innerR, 40f, red, 0f, cupsP)
            drawSegment(earOuter, 49f, white, 0f, earP)
            drawSegment(earInner, 43f, white, 0f, earInnerP)

            if (archTip != null && archP in 0.05f..0.96f) {
                drawCircle(spark.copy(alpha = 0.55f), radius = 48f * scale, center = archTip)
                drawCircle(white, radius = 20f * scale, center = archTip)
            }
        } else {
            drawSegment(arch, 60f, red)
            drawSegment(outerL, 112f, red)
            drawSegment(outerR, 112f, red)
            drawSegment(innerL, 40f, red)
            drawSegment(innerR, 40f, red)
            drawSegment(earOuter, 49f, white.copy(alpha = if (refreshing) 0.55f else 1f))
            drawSegment(earInner, 43f, white.copy(alpha = if (refreshing) 0.55f else 1f))

            if (refreshing) {
                val sheenStart = (phase - 0.14f).coerceIn(0f, 1f)
                val sheenEnd = (phase + 0.14f).coerceIn(0f, 1f)
                drawSegment(arch, 62f, spark.copy(alpha = 0.85f), sheenStart, sheenEnd)

                val chaseStart = (phase * 1.15f % 1f - 0.22f).coerceIn(0f, 1f)
                val chaseEnd = (phase * 1.15f % 1f + 0.18f).coerceIn(0f, 1f)
                drawSegment(earOuter, 54f, white, chaseStart, chaseEnd)
                val innerStart = ((phase + 0.35f) % 1f - 0.24f).coerceIn(0f, 1f)
                val innerEnd = ((phase + 0.35f) % 1f + 0.22f).coerceIn(0f, 1f)
                drawSegment(earInner, 48f, white, innerStart, innerEnd)
            }
        }
    }
}
