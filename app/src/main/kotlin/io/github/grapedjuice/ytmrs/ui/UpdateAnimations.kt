package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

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
        clipRect(0f,0f,720f,720f) { block() }
    }
}

private fun buildEarPath(inner: Boolean? = null): Path = Path().apply {
    if (inner != true) {
        moveTo(303f, 320f)
        cubicTo(298f, 238f, 436f, 236f, 433f, 328f)
        cubicTo(431f, 385f, 392f, 398f, 386f, 442f)
        cubicTo(376f, 505f, 318f, 505f, 301f, 466f)
    }
    if (inner == false) return@apply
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
            color = TAG_INK,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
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
            val fit = minOf(92f/layout.size.width.coerceAtLeast(1), 34f/layout.size.height.coerceAtLeast(1))
            scale(fit, fit, Offset.Zero)
        }) {
            drawText(
                textLayoutResult = layout,
                alpha = alpha,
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
        intro.animateTo(1f, tween(900, easing = LinearEasing))
    }
    LaunchedEffect(pluggingIn) {
        if (pluggingIn) {
            plugTime.animateTo(0.9f, tween(900, easing = LinearEasing))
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

    val tSec = if (pluggingIn) plugTime.value else phase / PI.toFloat()
    val pt = plugTime.value
    val y = if (!pluggingIn) {
        lerpF(780f, 535f, easeInOutCubic(intro.value)) + 6f * sin(tSec * 3f)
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

private fun smooth(x: Float): Float {
    val v = x.coerceIn(0f, 1f)
    return v * v * (3 - 2 * v)
}

private fun phase(t: Float, start: Float, end: Float) = smooth((t - start) / (end - start))
private fun pulse(t: Float, start: Float, end: Float) =
    sin(PI * ((t - start) / (end - start)).coerceIn(0f, 1f)).toFloat()

@Composable
private fun animationTime(duration: Int, onFinished: (() -> Unit)? = null): Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
    val time = remember { Animatable(0f) }
    val finish by androidx.compose.runtime.rememberUpdatedState(onFinished)
    LaunchedEffect(duration) {
        time.animateTo(duration / 1000f, tween(duration, easing = LinearEasing))
        finish?.invoke()
    }
    return time
}

@Composable
internal fun DownloadingJackHero(version: String, progress: Float) {
    val measurer = rememberTextMeasurer()
    val fill by animateFloatAsState(progress.coerceIn(0f, 1f), tween(150, easing = LinearEasing), label = "fill")
    val clock = rememberInfiniteTransition(label = "signal")
    val time by clock.animateFloat(
        .9f, 100.9f, infiniteRepeatable(tween(100000, easing = LinearEasing)), label = "seconds",
    )
    Canvas(Modifier.size(340.dp)) {
        inVideoSpace {
            drawFill(fill)
            for (side in -1..1 step 2) for (i in 0..11) {
                val x = 360f + side * (133f + 14 * i)
                val h = 5f + (1 - i / 12f) * 46 * (.5f + .5f * sin(9 * time - .73f * i + side)).pow(1.4f)
                drawLine(HEAR_LOGO_RED.copy(alpha = .94f - .045f * i), Offset(x, 610 - h), Offset(x, 610 + h), 6f, StrokeCap.Round)
            }
            drawLine(HEAR_LOGO_RED, Offset(360f, 580f), Offset(360f, 760f), 12f)
            for (i in 0..1) {
                val q = (time * 1.8f + i * .5f) % 1f
                drawCircle(Color.White.copy(alpha = sin(PI * q).toFloat()), 5f, Offset(360f, 720 - 138 * q))
            }
            drawVideoJack(360f, 507f)
            drawRibbonTag(measurer, 360f, 507f, 4 * sin(3 * time), version)
        }
    }
}

private fun DrawScope.drawFill(level: Float) {
    drawVideoLogo(HEAR_GRAY, HEAR_GRAY)
    clipRect(top = 516 - 356 * level, right = 720f, bottom = 720f) {
        drawVideoLogo(HEAR_LOGO_RED, Color.White)
    }
}

@Composable
internal fun VerifiedJackHero(version: String) {
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.size(340.dp)) {
        inVideoSpace {
            drawFill(1f)
            drawHangingJack(measurer, 360f, 507f, 0f, version)
        }
    }
}

@Composable
internal fun FailedBrokenJackHero(version: String, lastFill: Float) {
    val clock = animationTime(2417)
    val measurer = rememberTextMeasurer()
    Canvas(Modifier.size(340.dp)) {
        inVideoSpace {
            val t = clock.value
            val q = segEase(t, 0f, .56f)
            val r = segEase(t, 0f, .32f)
            val wobble = sin(t * 13) * exp(-t * 3)
            withTransform({ translate(10 * sin(t * 58) * exp(-6 * t), 0f) }) {
                drawFill(lastFill * (1 - segEase(t, .18f, 1.1f)))
            }
            val x = 360 + 38 * q + 38 * wobble
            val y = 600 + 46 * q
            drawCablePath(Path().apply {
                moveTo(x, y)
                quadraticTo(360 + 40 * wobble, 704f, 360f, 750f)
            })
            drawVideoJack(360f, 507f, 12 * r)
            drawLine(HEAR_LOGO_RED, Offset(360 - 15 * r, 580f), Offset(360 - 18 * r, 592f), 12f, StrokeCap.Round)
            for (k in -1..1 step 2) {
                val cut = Offset(360 - 18 * r, 592f)
                drawLine(JACK_TIP, cut, cut + Offset(7 * k * r, 12 * r), 3f)
                drawLine(JACK_TIP, Offset(x, y), Offset(x + 8 * k * r, y - 11 * r), 3f)
            }
            drawRibbonTag(measurer, x, y - 77, 36 * wobble, if (t < .09f) version else "FAILED", -10 * q)
            for (i in 0..20) {
                val v = (t / (.42f + i % 6 * .065f)).coerceAtMost(1f)
                val d = (56 + 17 * (i % 6)) * v
                val a = i * 2.4f
                drawCircle(if (i % 2 == 0) HEAR_LOGO_RED else Color.White, 4 * (1 - v),
                    Offset(360 + cos(a) * d, 596 + sin(a) * d + 85 * v * v))
            }
        }
    }
}

private val hub = Offset(360f, 350f)

private fun DrawScope.drawGear(t: Float) {
    val p = smooth((t - .21f) / 1.1f)
    val k = smooth((t - .1f) / .86f)
    val color = lerp(HEAR_GRAY, Color(0xFFFAFAFA), k)
    val r = 175 - 46 * p
    val angle = 45 * p + 90 * phase(t, 1.3f, 4.1f) + 4 * pulse(t, 3.72f, 4.27f)
    rotate(angle, hub) {
        drawArc(color, 180f, 180f * (1 + p), false, Offset(360 - r, 350 - r), Size(2*r, 2*r),
            style = Stroke(26 + 13*p, cap = StrokeCap.Round))
        for (j in 0..7) rotate(j * 45f, hub) {
            if (j % 4 == 0) {
                val w = 60 - 14 * p
                val h = 141 - 91 * p
                val y = 350 + (if (j == 0) 1 else -1) * 95.5f * (1 - p)
                drawRoundRect(color, Offset(525 - 8*p - w/2, y - h/2), Size(w, h), CornerRadius(30 - 20*p))
            } else {
                val u = smooth((t - .43f - .06f * (j % 4)) / .65f)
                drawRoundRect(color, Offset(489 + 3*u, 350 - 23*u), Size(50*u,46*u), CornerRadius(30 - 20*p))
            }
        }
        for (side in -1..1 step 2) {
            drawRoundRect(color.copy(alpha = 1-p), Offset(351 + side*(117 + 40*p), 387 - 50*p),
                Size(18f,120 - 116*p), CornerRadius(9f))
            if (p < 1) drawLine(color, Offset(360 + side*r,350f), Offset(360 + side*r,420 - 70*p),26*(1-p))
        }
    }
    withTransform({
        translate(-6*p, -25*p)
        scale(1-.35f*p, 1-.35f*p, Offset(366f,375f))
    }) { drawPath(EAR_PATH, lerp(HEAR_GRAY, HEAR_LOGO_RED, k), style = Stroke(27 + 5*p, cap = StrokeCap.Round)) }
}

private fun windingPoint(v: Float): Offset {
    val a = PI.toFloat()/2 + 10.03f*v
    val r = 264 - 44*v
    return hub + Offset(r*cos(a), r*sin(a))
}

@Composable
internal fun LaterWindToSettingsHero(version: String, onFinished: (() -> Unit)? = null) {
    val clock = animationTime(5250, onFinished)
    val measurer = rememberTextMeasurer()
    val wire = remember { Path() }
    Canvas(Modifier.size(340.dp)) {
        inVideoSpace {
            val t = clock.value
            drawGear(t)
            val q = smooth(t/.8f)
            val u = ((t-.8f)/3.45f).coerceIn(0f, 1f)
            // Constant-speed middle with matching tangents at both joins.
            val v = when {
                u < .17f -> u*u/.34f
                u > .83f -> .83f - (1-u)*(1-u)/.34f
                else -> u-.085f
            } / .83f
            val point = windingPoint(v)
            val y = lerpF(611f, point.y, q)
            val rot = -90*q + 10.03f*v*180f/PI.toFloat()
            wire.reset()
            wire.moveTo(360+50*q,760f)
            wire.cubicTo(360+50*q,670f,360+71*q,lerpF(611f,614f,q)+45*(1-q),360f,lerpF(611f,614f,q))
            if (v > 0f) for (i in 1..300) {
                val pt = windingPoint(i*v/300)
                wire.lineTo(pt.x,pt.y)
            }
            drawCablePath(wire)
            withTransform({
                translate(point.x, y)
                rotate(rot, Offset.Zero)
            }) {
                drawVideoJack(0f,-76f)
                val fold = 1 - phase(t,0f,.47f)
                if (fold > 0f) withTransform({ scale(fold,1f,Offset.Zero) }) {
                    drawRibbonTag(measurer,0f,-76f,0f,version,alpha = fold)
                }
            }
            if (t > 4.04f) {
                val unfold = phase(t,4.04f,4.52f)
                val anchor = windingPoint(v-.012f)
                withTransform({
                    translate(anchor.x, anchor.y)
                    rotate(-9 + 4*sin(PI*unfold).toFloat(), Offset.Zero)
                    scale(unfold,1f,Offset.Zero)
                }) { drawRibbonTag(measurer,0f,-102f,0f,version,alpha = unfold) }
            }
        }
    }
}
private val paper = Color(0xFFFFFAF7)
private val halo = listOf(Color(0x6BFF373E), Color(0x00FF1925))

private fun DrawScope.drawSignal(t: Float, energy: Float, wave: Path, strokes: List<Path>) {
    val beat = 1 + .053f*pulse(t,1.6f,2.16f) + .058f*pulse(t,3.25f,3.88f) - .024f*pulse(t,2.02f,2.47f)
    withTransform({ scale(beat,beat,hub) }) {
        drawVideoLogo(HEAR_LOGO_RED,Color.Transparent)
        for (side in -1..1 step 2) {
            val start = if (t < 3f) 1.66f else 3.34f
            val q = phase(t,start,start+.91f)
            if (q > 0 && q < 1) withTransform({ scale(side.toFloat(),1f,hub) }) {
                drawPath(strokes[2], Color(0xFFFFB4AD).copy(alpha = .91f*sin(PI*q).toFloat()),
                    style = Stroke(24f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(76f,800f),82-483*q)))
            }
            val a = phase(t,3.59f,3.98f)-phase(t,4.05f,4.86f)
            if (a > 0) for (i in 0..8) {
                val x = 360f + side*(220+i*12)
                val amp = a*(1-i*.065f)
                val h = (1-i/10f)*(17+49*sin(t*8-i*.56f).pow(2))*amp
                drawLine(HEAR_LOGO_RED.copy(alpha = amp),Offset(x,445-h),Offset(x,445+h),7f,StrokeCap.Round)
            }
        }
    }
    for (i in 0..1) {
        val q = phase(t,.17f+i*.08f,.95f)-phase(t,2.94f+i*.09f,3.68f+i*.07f)
        if (q < 1) withTransform({
            translate(-6*q,23*q)
            scale(1-.87f*q,1-.87f*q,Offset(366f,375f))
        }) {
            val length = if (i == 0) 458f else 206f
            val dash = if (q > 0) PathEffect.dashPathEffect(floatArrayOf(length*(1-q),900f)) else null
            drawPath(strokes[i],paper.copy(alpha = 1-smooth((q-.69f)/.31f)),
                style = Stroke(27-15*q,cap = StrokeCap.Round,pathEffect = dash))
        }
    }
    val opacity = phase(t,.62f,.93f)*(1-phase(t,2.39f,2.78f))
    if (opacity <= 0) return
    val signal = phase(t,.12f,.94f)-phase(t,2.34f,2.82f)
    wave.reset()
    for (i in 0..154) {
        val f = i/154f
        val x = f*2-1
        val amp = sin(PI*f).toFloat().coerceAtLeast(0f).pow(1.85f)
        val y = 399+amp*(19+22*energy)*sin(x*10.3f-9*t)*signal
        if (i == 0) wave.moveTo(360-99*signal,y) else wave.lineTo(360+99*signal*x,y)
    }
    drawPath(wave,paper.copy(alpha = opacity),style = Stroke(9+3*energy,cap = StrokeCap.Round,join = StrokeJoin.Round))
}

// Draw text in the same physical artwork units as the jack, independent of device font scale.
private fun DrawScope.versionRoll(t: Float, old: String, new: String, paint: android.graphics.Paint) {
    fun text(value: String, x: Float, y: Float, size: Float, alpha: Float, color: Color = paper, width: Float = 190f) {
        if (alpha <= 0f || value.isEmpty()) return
        paint.textSize = size
        paint.textSize *= minOf(1f, width/paint.measureText(value))
        paint.color = color.copy(alpha = alpha).toArgb()
        drawContext.canvas.nativeCanvas.drawText(value,x,y,paint)
    }
    val land = phase(t,2.46f,3.28f)
    val roll = 79*phase(t,1.64f,2.09f)
    val tint = phase(t,3.32f,3.49f)
    val opacity = phase(t,.67f,1.04f)*(1-tint)
    val k = 1-.25f*land+.05f*pulse(t,1.9f,2.27f)
    if (opacity > 0) withTransform({
        translate(57*phase(t,2.94f,3.42f),275*land)
        scale(k,k,Offset(360f,314f))
    }) {
        clipRect(260f,275f,460f,353f) {
            if (old.length == 5 && new.length == 5 && old.take(4) == new.take(4)) {
                text(old.take(4),344f,334f,56f,opacity)
                text(old.takeLast(1),407f,334-roll,56f,opacity)
                text(new.takeLast(1),407f,413-roll,56f,opacity)
            } else {
                text(old,360f,334-roll,56f,opacity)
                text(new,360f,413-roll,56f,opacity)
            }
        }
    }
    val name = phase(t,3.04f,3.48f)
    text("Hear",309-14*(1-name),604f,42f,name)
    text(new,417f,604f,42f,tint,Color(0xFFFF5058),108f)
}

@Composable
internal fun UpdateSuccessHero(previous: String, version: String, onFinished: (() -> Unit)? = null) {
    val clock = animationTime(5400,onFinished)
    val measurer = rememberTextMeasurer()
    val paint = remember {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val wave = remember { Path() }
    val strokes = remember {
        listOf(buildEarPath(false), buildEarPath(true), Path().apply {
            moveTo(185f,459f)
            lineTo(185f,350f)
            arcTo(Rect(185f,175f,535f,525f),180f,90f,false)
        })
    }
    Canvas(Modifier.size(340.dp)) {
        inVideoSpace {
            val t = clock.value
            val energy = pulse(t,1.42f,2.64f)+.5f*pulse(t,3.08f,4.24f)
            val drop = 258*phase(t,2.05f,2.81f)-9*pulse(t,1.95f,2.21f)
            val fold = phase(t,.62f,1.13f)
            val center = Offset(360f,346f)
            if (energy > 0) drawCircle(Brush.radialGradient(halo,center,310f),310f,center,energy*.44f)
            drawLine(HEAR_LOGO_RED,Offset(360f,581+drop),Offset(360f,760f+drop),12f)
            drawVideoJack(360f,507+drop)
            if (fold < 1) withTransform({
                translate(-64*fold,0f)
                scale(1-.84f*fold,1-.84f*fold,Offset(424f,608f))
            }) { drawRibbonTag(measurer,360f,507f,0f,version,alpha = 1-fold*fold) }
            val glow = phase(t,.87f,1.13f)*(1-phase(t,1.59f,1.76f))
            if (glow > 0) {
                val pos = Offset(360f,608-209*phase(t,1.08f,1.67f))
                drawCircle(Brush.radialGradient(halo,pos,68f),68f,pos,glow)
                drawLine(paper.copy(alpha = glow),pos,pos+Offset(0f,34*pulse(t,1.1f,1.67f)),14f,StrokeCap.Round)
            }
            drawSignal(t,energy,wave,strokes)
            versionRoll(t,previous,version,paint)
        }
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
