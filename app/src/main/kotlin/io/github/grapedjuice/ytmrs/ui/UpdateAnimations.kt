package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

// Exact palette & 720×720 coordinate system from hear_update_video.py.
internal val HEAR_LOGO_RED = Color(0xFFFF2D38)
private val HEAR_GRAY = Color(0xFF3A3B42)
private val JACK_TIP = Color(0xFFEEEEEE)
private val JACK_BAND = Color(0xFF222222)
private val TAG_PAPER = Color(0xFFF6F6F4)
private val TAG_FOLD = Color(0xFFDCDCD8)
private val TAG_INK = Color(0xFF161616)

private fun easeInOutCubic(q: Float): Float {
    val c = q.coerceIn(0f, 1f)
    return if (c < 0.5f) 4f * c * c * c else 1f - (-2f * c + 2f) * (-2f * c + 2f) * (-2f * c + 2f) / 2f
}

private fun segEase(t: Float, a: Float, b: Float): Float = easeInOutCubic(((t - a) / (b - a)).coerceIn(0f, 1f))
private fun lerpF(a: Float, b: Float, q: Float): Float = a + (b - a) * q

/** Runs [block] inside the exact 720×720 coordinate space of `hear_update_video.py`. */
private fun DrawScope.inVideoSpace(block: DrawScope.() -> Unit) {
    val s = size.minDimension / 720f
    val dx = (size.width - 720f * s) / 2f
    val dy = (size.height - 720f * s) / 2f
    withTransform({
        translate(left = dx, top = dy)
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero)
    }) {
        block()
    }
}

private fun buildEarPath(): Path = Path().apply {
    moveTo(303f, 320f)
    cubicTo(298f, 238f, 436f, 236f, 433f, 328f)
    cubicTo(431f, 385f, 392f, 398f, 386f, 442f)
    cubicTo(376f, 505f, 318f, 505f, 301f, 466f)
    moveTo(343f, 328f)
    cubicTo(342f, 292f, 392f, 292f, 390f, 332f)
    cubicTo(389f, 368f, 352f, 362f, 353f, 398f)
    cubicTo(353f, 410f, 340f, 412f, 334f, 405f)
}

private val EAR_PATH = buildEarPath()

/** Draws the Hear logo in 720×720 video space. */
private fun DrawScope.drawVideoLogo(phoneColor: Color, earColor: Color, alpha: Float = 1f) {
    if (alpha <= 0.005f) return
    val pCol = phoneColor.copy(alpha = phoneColor.alpha * alpha)
    val eCol = earColor.copy(alpha = earColor.alpha * alpha)

    val arch = Path().apply {
        moveTo(185f, 420f)
        lineTo(185f, 350f)
        arcTo(Rect(185f, 175f, 535f, 525f), 180f, 180f, forceMoveTo = false)
        lineTo(535f, 420f)
    }
    drawPath(arch, pCol, style = Stroke(width = 26f, cap = StrokeCap.Butt))

    // Ear cups + inner cushions (exact rects from hear_update_video.py).
    drawRoundRect(pCol, Offset(165f, 375f), Size(60f, 141f), CornerRadius(30f, 30f))
    drawRoundRect(pCol, Offset(495f, 375f), Size(60f, 141f), CornerRadius(30f, 30f))
    drawRoundRect(pCol, Offset(234f, 387f), Size(18f, 120f), CornerRadius(9f, 9f))
    drawRoundRect(pCol, Offset(468f, 387f), Size(18f, 120f), CornerRadius(9f, 9f))

    drawPath(EAR_PATH, eCol, style = Stroke(width = 27f, cap = StrokeCap.Round))
}

/** Draws the red audio cable path with round caps/joins in 720×720 space. */
private fun DrawScope.drawCablePath(path: Path, color: Color = HEAR_LOGO_RED, width: Float = 12f) {
    drawPath(path, color, style = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Draws the 3.5mm TRS jack plug at `(x, y)` in 720×720 space. */
private fun DrawScope.drawVideoJack(x: Float, y: Float, rotDeg: Float = 0f, alpha: Float = 1f) {
    if (alpha <= 0.005f) return
    withTransform({
        translate(left = x, top = y)
        rotate(degrees = rotDeg, pivot = Offset.Zero)
    }) {
        drawRoundRect(JACK_TIP.copy(alpha = alpha), Offset(-9f, 0f), Size(18f, 36f), CornerRadius(7f, 7f))
        drawLine(JACK_BAND.copy(alpha = alpha), Offset(-9f, 11f), Offset(9f, 11f), strokeWidth = 4f)
        drawLine(JACK_BAND.copy(alpha = alpha), Offset(-9f, 22f), Offset(9f, 22f), strokeWidth = 4f)
        drawRoundRect(HEAR_LOGO_RED.copy(alpha = alpha), Offset(-15f, 32f), Size(30f, 44f), CornerRadius(7f, 7f))
    }
}

/**
 * Draws the exact physical white folded cable-tie ribbon tag from `hear_update_video.py`
 * with drop shadow, folded crease, pendulum swing, and upright auto-flipping text.
 */
private fun DrawScope.drawRibbonTag(
    measurer: TextMeasurer,
    x: Float,
    y: Float,
    swingDeg: Float,
    label: String,
    rotDeg: Float = 0f,
    alpha: Float = 1f,
    side: Float = 1f,
) {
    if (alpha <= 0.005f) return
    val flip = if (cos(rotDeg * PI / 180.0) < 0.0) 180f else 0f
    val fontSize = if (label.length > 5) 20.sp else 24.sp
    val layout = measurer.measure(
        text = label,
        style = TextStyle(
            color = TAG_INK.copy(alpha = alpha),
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
        ),
    )

    val flag = Path().apply {
        moveTo(-11f, 86f)
        lineTo(104f, 80f)
        quadraticTo(116f, 80f, 116f, 91f)
        lineTo(116f, 108f)
        quadraticTo(116f, 119f, 105f, 119f)
        lineTo(11f, 122f)
        lineTo(-11f, 122f)
        close()
    }
    val fold = Path().apply {
        moveTo(-11f, 86f)
        quadraticTo(0f, 90f, 11f, 86f)
        lineTo(11f, 122f)
        quadraticTo(0f, 126f, -11f, 122f)
        close()
    }

    withTransform({
        translate(left = x, top = y)
        rotate(degrees = rotDeg, pivot = Offset.Zero)
        rotate(degrees = swingDeg * 0.35f, pivot = Offset(0f, 104f))
    }) {
        withTransform({
            scale(scaleX = side, scaleY = 1f, pivot = Offset.Zero)
        }) {
            withTransform({ translate(left = 3f, top = 5f) }) {
                drawPath(flag, Color.Black.copy(alpha = 0.45f * alpha))
            }
            drawPath(flag, TAG_PAPER.copy(alpha = alpha))
            drawPath(fold, TAG_FOLD.copy(alpha = alpha))
        }
        withTransform({
            translate(left = 64f * side, top = 101f)
            rotate(degrees = flip - 3f * side, pivot = Offset.Zero)
        }) {
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(-layout.size.width / 2f, -layout.size.height / 2f),
            )
        }
    }
}

/** Draws the hanging jack + curved cable + swinging folded ribbon tag. */
private fun DrawScope.drawHangingJack(
    measurer: TextMeasurer,
    x: Float,
    y: Float,
    timeSec: Float,
    label: String,
    rotDeg: Float = 0f,
    showCable: Boolean = true,
    amp: Float = 6f,
    alpha: Float = 1f,
) {
    if (showCable) {
        val c = Path().apply {
            moveTo(x, y + 74f)
            quadraticTo(x, (y + 800f) / 2f, 360f, 760f)
        }
        drawCablePath(c, HEAR_LOGO_RED.copy(alpha = alpha))
    }
    drawVideoJack(x, y, rotDeg, alpha)
    drawRibbonTag(measurer, x, y, amp * sin(timeSec * 3.4f), label, rotDeg, alpha)
}

/**
 * Available state: exact `available` + `plug` choreography from `hear_update_video.py`.
 * The red 3.5mm jack slides up gently wearing its folded white ribbon tag (`0.0.4`).
 * When [pluggingIn] flips true, the jack performs the anticipation recoil dip
 * (`535 → 600`), slams upward (`600 → 507`), and bumps the Hear logo `-12px` on impact.
 */
@Composable
internal fun AvailableJackHero(
    version: String,
    pluggingIn: Boolean,
    onPlugFinished: () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val intro = remember { Animatable(0f) }
    val plugTime = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        intro.animateTo(1f, tween(850, easing = FastOutSlowInEasing))
    }
    LaunchedEffect(pluggingIn) {
        if (pluggingIn) {
            plugTime.animateTo(0.92f, tween(920, easing = LinearEasing))
            onPlugFinished()
        }
    }

    val inf = rememberInfiniteTransition(label = "availClock")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat() * 10f,
        animationSpec = infiniteRepeatable(tween(20_000, easing = LinearEasing), RepeatMode.Restart),
        label = "t",
    )

    val tSec = phase
    val pt = plugTime.value
    val y = if (!pluggingIn) {
        lerpF(720f, 535f, intro.value) + 6f * sin(tSec * 3f)
    } else if (pt < 0.35f) {
        lerpF(535f, 600f, easeInOutCubic(pt / 0.35f)) + 6f * sin(2.4f * 3f) * (1f - (pt / 0.35f).coerceIn(0f, 1f))
    } else {
        val q = ((pt - 0.35f) / 0.30f).coerceIn(0f, 1f)
        lerpF(600f, 507f, q * q)
    }
    val bump = if (pluggingIn) -12f * sin(PI * ((pt - 0.65f) / 0.25f).coerceIn(0f, 1f)).toFloat() else 0f

    Canvas(modifier = Modifier.size(340.dp)) {
        inVideoSpace {
            withTransform({ translate(left = 0f, top = bump) }) {
                drawVideoLogo(HEAR_GRAY, HEAR_GRAY)
            }
            drawHangingJack(measurer, 360f, y, tSec, version)
        }
    }
}

/**
 * Downloading state: live Compose canvas faithfully matching `hear_update_video.py`.
 * - Logo fills smoothly bottom-to-top (`516 - 356 * progress`) in red + white.
 * - Pulsing red/gray equalizer waveform flanks the cable.
 * - Plugged-in jack stays connected wearing the white ribbon tag with ONLY [version] (no `%`!).
 */
@Composable
internal fun DownloadingJackHero(
    version: String,
    progress: Float,
) {
    val measurer = rememberTextMeasurer()
    val smoothProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "dlFill",
    )
    val inf = rememberInfiniteTransition(label = "dlClock")
    val wavePhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    val sway by inf.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1850, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "sway",
    )
    val dotFlow by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing), RepeatMode.Restart),
        label = "dots",
    )

    Canvas(modifier = Modifier.size(340.dp)) {
        inVideoSpace {
            // Base gray logo + bottom-to-top live fill.
            drawVideoLogo(HEAR_GRAY, HEAR_GRAY)
            val fillY = 516f - 356f * smoothProgress
            if (smoothProgress > 0.005f) {
                clipRect(left = 0f, top = fillY, right = 720f, bottom = 720f) {
                    drawVideoLogo(HEAR_LOGO_RED, Color.White)
                }
            }

            // Flanking pulsing equalizer waveform bars.
            val waveY = 610f
            for (side in listOf(-1, 1)) {
                for (i in 0 until 12) {
                    val x = 360f + side * (56f + i * 16f)
                    val env = 1f - i / 12f
                    val amp = 0.25f + 0.75f * abs(sin(wavePhase + i * 0.55f + (if (side == 1) 1.1f else 0f)))
                    val h = 10f + 46f * env * amp
                    val lit = (i / 12f) <= smoothProgress + 0.14f
                    drawLine(
                        color = if (lit) HEAR_LOGO_RED.copy(alpha = 0.45f + 0.55f * env) else Color(0xFF45454E),
                        start = Offset(x, waveY - h / 2f),
                        end = Offset(x, waveY + h / 2f),
                        strokeWidth = 6f,
                        cap = StrokeCap.Round,
                    )
                }
            }

            // Solid plugged-in jack + cable.
            val cable = Path().apply {
                moveTo(360f, 581f)
                lineTo(360f, 760f)
            }
            drawCablePath(cable)
            drawVideoJack(360f, 507f)

            // Crisp white data dots rising along the cable.
            listOf(0f, 0.5f).forEach { off ->
                val t = (dotFlow + off) % 1f
                val y = lerpF(740f, 575f, t)
                drawCircle(Color.White.copy(alpha = sin(t * PI).toFloat()), radius = 5.5f, center = Offset(360f, y))
            }

            // Folded white ribbon tag with ONLY version (no % on the tag!).
            drawRibbonTag(measurer, 360f, 507f, 3f * sway, version)
        }
    }
}

private data class BreakBit(val angle: Float, val radius: Float, val color: Color)

/**
 * Failed state: exact single-snap break from `hear_update_video.py`.
 * Plays ONCE and comes to a calm, clean rest — zero repeated breaking or jitter!
 */
@Composable
internal fun FailedBrokenJackHero() {
    val measurer = rememberTextMeasurer()
    val bits = remember {
        val rng = Random(3)
        List(22) {
            BreakBit(
                angle = rng.nextFloat() * 6.283f,
                radius = 60f + rng.nextFloat() * 130f,
                color = if (rng.nextBoolean()) Color.White else HEAR_LOGO_RED,
            )
        }
    }
    val clock = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        clock.animateTo(2.5f, tween(1800, easing = LinearEasing))
    }

    val t = clock.value
    val q = (t / 0.9f).coerceIn(0f, 1f)
    val shakeX = 12f * sin(t * 45f) * (1f - q)
    val drainLevel = 0.62f * (1f - segEase(t, 0.2f, 1.2f))

    Canvas(modifier = Modifier.size(340.dp)) {
        inVideoSpace {
            withTransform({ translate(left = shakeX, top = 0f) }) {
                drawVideoLogo(HEAR_GRAY, HEAR_GRAY)
                if (drainLevel > 0.005f) {
                    clipRect(0f, 516f - 356f * drainLevel, 720f, 720f) {
                        drawVideoLogo(HEAR_LOGO_RED, Color.White)
                    }
                }
            }

            // Lower snapped cable half.
            val lower = Path().apply {
                moveTo(360f, 600f + 40f * q)
                quadraticTo(360f + 50f * q, 690f, 360f, 760f)
            }
            drawCablePath(lower)

            // Upper tilted jack + torn red plug collar.
            drawVideoJack(360f, 507f, rotDeg = 14f * q)
            if (q > 0f) {
                val stub = Path().apply {
                    moveTo(360f, 583f)
                    lineTo(360f - 4f * q, 598f)
                }
                drawCablePath(stub)
                val bx = 360f - 45f * q
                val by = 507f + 40f * q * q
                withTransform({
                    translate(left = bx, top = by)
                    rotate(degrees = -38f * q, pivot = Offset.Zero)
                }) {
                    drawRoundRect(HEAR_LOGO_RED, Offset(-15f, 0f), Size(30f, 20f), CornerRadius(6f, 6f))
                }
            }

            // Gravity-falling burst bits (fade out once).
            if (q < 1f) {
                bits.forEach { b ->
                    drawCircle(
                        color = b.color.copy(alpha = (1f - q).coerceIn(0f, 1f)),
                        radius = 4f,
                        center = Offset(
                            360f + cos(b.angle) * b.radius * q,
                            590f + sin(b.angle) * b.radius * q + 90f * q * q,
                        ),
                    )
                }
            }

            // Physical folded white FAILED tag swings gently once to rest.
            val swing = 12f * sin(t * 9f) * (1f - (t / 2.5f).coerceIn(0f, 1f))
            drawRibbonTag(measurer, 360f - 30f * q, 507f + 60f * q, swing, "FAILED", rotDeg = -15f * q)
        }
    }
}

/**
 * Ready state: upgraded, crisp, genuinely fresh finish transformation!
 * 1. Brief power-surge pop + white ring flash as the cable cleanly ejects downward.
 * 2. Shape-masked glossy diagonal light sweep (`BlendMode.SrcAtop` — ZERO ugly square wash!).
 * 3. Smooth expanding concentric stereo bass rings from the center AND twin curved arcs
 *    radiating cleanly off both left and right ear cups.
 * 4. Settles into a crisp vibrant red + white Hear emblem gently breathing.
 */
@Composable
internal fun ReadyUnplugFreshHero(version: String) {
    val measurer = rememberTextMeasurer()
    val clock = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        clock.animateTo(2.6f, tween(2600, easing = LinearEasing))
    }

    val inf = rememberInfiniteTransition(label = "readyAmbient")
    val breath by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    val ambientArc by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2100, easing = LinearEasing), RepeatMode.Restart),
        label = "ambientArc",
    )

    val t = clock.value
    val ejectY = lerpF(507f, 558f, segEase(t, 0f, 0.28f)) + lerpF(0f, 290f, segEase(t, 0.28f, 0.95f))
    val jackAlpha = 1f - segEase(t, 0.38f, 0.90f)
    val pop = 1f + 0.10f * sin(PI * ((t - 0.30f) / 0.50f).coerceIn(0f, 1f)).toFloat() + 0.015f * breath
    val shineX = -160f + 960f * ((t - 0.55f) / 0.95f).coerceIn(0f, 1f)
    val shineActive = t in 0.55f..1.52f

    Canvas(modifier = Modifier.size(340.dp)) {
        inVideoSpace {
            // Soft clean halo centered on the freshly loaded logo.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(HEAR_LOGO_RED.copy(alpha = 0.20f + 0.08f * breath), Color.Transparent),
                    center = Offset(360f, 360f),
                    radius = 290f,
                ),
                radius = 290f,
                center = Offset(360f, 360f),
            )

            // Crisp expanding shockwave rings right at eject/completion.
            listOf(0.18f, 0.42f).forEachIndexed { idx, startT ->
                val rq = ((t - startT) / 0.85f).coerceIn(0f, 1f)
                if (rq > 0f && rq < 1f) {
                    val col = if (idx == 0) Color.White else HEAR_LOGO_RED
                    drawCircle(
                        color = col.copy(alpha = (1f - rq) * 0.55f),
                        radius = 120f + 195f * easeInOutCubic(rq),
                        center = Offset(360f, 360f),
                        style = Stroke(width = (10f - 7f * rq)),
                    )
                }
            }

            // Three staggered curved stereo soundwave arcs radiating from left and right ear cups.
            for (i in 0 until 3) {
                val q = if (t < 2.2f) {
                    ((t - 0.55f - i * 0.22f) / 1.0f).coerceIn(0f, 1f)
                } else {
                    (ambientArc + i / 3f) % 1f
                }
                if (q > 0f && q < 1f) {
                    val d = 16f + 98f * q
                    val o = sin(PI * q).toFloat() * 0.85f
                    val lw = Path().apply {
                        moveTo(150f - d, 390f)
                        quadraticTo(116f - d, 445f, 150f - d, 500f)
                    }
                    val rw = Path().apply {
                        moveTo(570f + d, 390f)
                        quadraticTo(604f + d, 445f, 570f + d, 500f)
                    }
                    drawPath(lw, HEAR_LOGO_RED.copy(alpha = o), style = Stroke(width = 9f, cap = StrokeCap.Round))
                    drawPath(rw, HEAR_LOGO_RED.copy(alpha = o), style = Stroke(width = 9f, cap = StrokeCap.Round))
                }
            }

            // Vibrant freshly loaded Hear logo with SHAPE-MASKED glossy diagonal shine (zero rectangle seam!).
            withTransform({
                scale(pop, pop, pivot = Offset(360f, 350f))
            }) {
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(0f, 0f, 720f, 720f), Paint())
                    drawVideoLogo(HEAR_LOGO_RED, Color.White)
                    if (shineActive) {
                        val band = Path().apply {
                            moveTo(shineX, 0f)
                            lineTo(shineX + 96f, 0f)
                            lineTo(shineX - 24f, 720f)
                            lineTo(shineX - 120f, 720f)
                            close()
                        }
                        drawPath(band, Color.White.copy(alpha = 0.68f), blendMode = BlendMode.SrcAtop)
                    }
                    canvas.restore()
                }
            }

            // Ejected red jack carrying version tag gracefully downward.
            if (jackAlpha > 0.01f) {
                drawHangingJack(measurer, 360f, ejectY, t, version, alpha = jackAlpha)
            }
        }
    }
}

/**
 * Maybe later choreography: exact geometric morph + spiral double-coil cable from
 * `hear_update_video.py`, with **NO `"1"` badge**.
 * 1. Jack drops gently away (`0..0.5s`).
 * 2. Headphones' 2 ear cups morph directly into gear teeth while 6 more teeth grow out,
 *    the arch closes into a crisp white circle rotating 180°, and the RED ear counter-rotates
 *    upright right inside the gear (`0.5..1.7s`).
 * 3. Red cable spirals tightly around the gear (`a = PI/2 + q * PI * 3.3, r = 262 - 34*q`)
 *    carrying the swinging white ribbon tag (`version`).
 */
@Composable
internal fun LaterWindToSettingsHero(
    version: String,
    onFinished: (() -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val clock = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        clock.animateTo(4.6f, tween(4600, easing = LinearEasing))
        onFinished?.invoke()
    }

    val t = clock.value
    val captionAlpha = ((t - 3.3f) / 0.45f).coerceIn(0f, 1f)

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(modifier = Modifier.size(340.dp)) {
            inVideoSpace {
                if (t < 0.5f) {
                    drawVideoLogo(HEAR_GRAY, HEAR_GRAY)
                    drawHangingJack(measurer, 360f, lerpF(535f, 800f, segEase(t, 0f, 0.5f)), t, version)
                } else {
                    val u = ((t - 0.5f) / 1.2f).coerceIn(0f, 1f)
                    val q = easeInOutCubic((u * 1.4f).coerceIn(0f, 1f))
                    val outAlpha = 1f - (u * 3f).coerceIn(0f, 1f)
                    val inAlpha = (u * 3f).coerceIn(0f, 1f)

                    // Fading muted logo rotating out.
                    if (outAlpha > 0.01f) {
                        withTransform({
                            rotate(90f * q, pivot = Offset(360f, 350f))
                            scale(1f - 0.4f * q, 1f - 0.4f * q, pivot = Offset(360f, 350f))
                        }) {
                            drawVideoLogo(HEAR_GRAY, HEAR_GRAY, alpha = outAlpha)
                        }
                    }

                    // True geometric morph: circle closes 50%→100% + 2 cups become 8 gear teeth + red ear stays upright!
                    if (inAlpha > 0.01f) {
                        withTransform({
                            rotate(180f * q, pivot = Offset(360f, 350f))
                        }) {
                            val ringSweep = 360f * lerpF(0.5f, 1f, q)
                            drawArc(
                                color = Color.White.copy(alpha = inAlpha),
                                startAngle = 180f,
                                sweepAngle = ringSweep,
                                useCenter = false,
                                topLeft = Offset(360f - 150f, 350f - 150f),
                                size = Size(300f, 300f),
                                style = Stroke(width = 40f),
                            )

                            for (i in 0 until 8) {
                                val a = i * 45f
                                val cup = a % 180f == 0f
                                val w = lerpF(if (cup) 60f else 0f, 52f, q)
                                val h = lerpF(if (cup) 141f else 0f, 58f, q)
                                val r = lerpF(if (cup) 175f else 150f, 185f, q)
                                val rx = lerpF(30f, 10f, q)
                                if (w > 0.5f && h > 0.5f) {
                                    rotate(degrees = a + 90f, pivot = Offset(360f, 350f)) {
                                        drawRoundRect(
                                            color = Color.White.copy(alpha = inAlpha),
                                            topLeft = Offset(360f - w / 2f, 350f - r - h / 2f),
                                            size = Size(w, h),
                                            cornerRadius = CornerRadius(rx, rx),
                                        )
                                    }
                                }
                            }

                            // Red ear counter-rotates upright and scales right into the gear center!
                            val earScale = lerpF(1f, 0.62f, q)
                            withTransform({
                                translate(left = 360f, top = 350f)
                                rotate(degrees = -180f * q, pivot = Offset.Zero)
                                scale(earScale, earScale, pivot = Offset.Zero)
                                translate(left = -366f, top = -375f)
                            }) {
                                drawPath(
                                    EAR_PATH,
                                    HEAR_LOGO_RED.copy(alpha = inAlpha),
                                    style = Stroke(width = 30f, cap = StrokeCap.Round),
                                )
                            }
                        }
                    }

                    // Exact spiral red cable winding around the Settings gear (NO "1" badge!).
                    if (t > 1.7f) {
                        val wu = segEase(t, 1.7f, 3.4f)
                        val steps = (150 * wu).roundToInt().coerceAtLeast(1)
                        val path = Path().apply { moveTo(360f, 760f) }
                        var px = 360f
                        var py = 760f
                        var cx = 360f
                        var cy = 760f
                        for (i in 0..steps) {
                            val sq = i / 150f
                            val ang = (PI / 2.0) + sq * PI * 3.3
                            val rad = 262f - 34f * sq
                            val nx = 360f + (rad * cos(ang)).toFloat()
                            val ny = 350f + (rad * sin(ang)).toFloat()
                            if (i == steps - 1) { px = nx; py = ny }
                            if (i == steps) { cx = nx; cy = ny }
                            path.lineTo(nx, ny)
                        }
                        val headAng = (atan2(cy - py, cx - px) * 180.0 / PI).toFloat() + 90f
                        drawCablePath(path)
                        drawVideoJack(cx, cy, headAng)
                        drawRibbonTag(measurer, cx, cy, 5f * sin(t * 3f), version, rotDeg = headAng, side = -1f)
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Waiting in Settings › Updates",
            color = Color(0xFFB4B4BC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.alpha(captionAlpha),
        )
    }
}

/**
 * Installing state: Hear vector logo encircled by a sleek rotating dual-arc spinner.
 */
@Composable
internal fun InstallingSpinnerHero() {
    val inf = rememberInfiniteTransition(label = "installingSpin")
    val angle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart),
        label = "angle",
    )

    Canvas(modifier = Modifier.size(300.dp)) {
        inVideoSpace {
            drawCircle(
                color = Color.White.copy(alpha = 0.08f),
                radius = 240f,
                center = Offset(360f, 355f),
                style = Stroke(width = 10f),
            )
            rotate(angle, pivot = Offset(360f, 355f)) {
                drawArc(
                    color = HEAR_LOGO_RED,
                    startAngle = 0f,
                    sweepAngle = 100f,
                    useCenter = false,
                    topLeft = Offset(120f, 115f),
                    size = Size(480f, 480f),
                    style = Stroke(width = 12f, cap = StrokeCap.Round),
                )
                drawArc(
                    color = Color(0xFFFF6961).copy(alpha = 0.5f),
                    startAngle = 180f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(120f, 115f),
                    size = Size(480f, 480f),
                    style = Stroke(width = 12f, cap = StrokeCap.Round),
                )
            }
            drawVideoLogo(HEAR_LOGO_RED, Color.White)
        }
    }
}
