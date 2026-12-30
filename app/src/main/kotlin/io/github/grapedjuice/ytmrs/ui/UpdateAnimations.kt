package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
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
import kotlin.math.cos
import kotlin.math.sin

internal val HEAR_LOGO_RED = Color(0xFFFF2D37)
private val HEAR_MUTED_PHONE = Color(0xFF3A3A42)
private val HEAR_MUTED_EAR = Color(0xFF4E4E56)
private val JACK_SILVER = Color(0xFFE8E8EE)
private val JACK_BAND = Color(0xFF1F1F24)
private val TAG_BG = Color(0xFFF3F3F6)
private val TAG_TEXT = Color(0xFF141418)

/**
 * Draws the exact Hear silhouette from `res/drawable/ic_launcher_foreground.xml`
 * inside a square [boxSize] canvas area at [topLeft].
 */
private fun DrawScope.drawHearLogo(
    phoneColor: Color,
    earColor: Color,
    boxSize: Float,
    topLeft: Offset,
) {
    val s = boxSize / 1024f
    withTransform({
        translate(left = topLeft.x, top = topLeft.y)
        scale(scaleX = s, scaleY = s, pivot = Offset.Zero)
    }) {
        val arch = Path().apply {
            moveTo(209f, 630f)
            lineTo(209f, 519f)
            arcTo(
                rect = Rect(209f, 216f, 815f, 822f),
                startAngleDegrees = 180f,
                sweepAngleDegrees = 180f,
                forceMoveTo = false,
            )
            lineTo(815f, 630f)
        }
        drawPath(arch, phoneColor, style = Stroke(width = 60f, cap = StrokeCap.Round))

        val cups = Stroke(width = 112f, cap = StrokeCap.Round)
        drawLine(phoneColor, Offset(235f, 600f), Offset(235f, 748f), cups.width, StrokeCap.Round)
        drawLine(phoneColor, Offset(789f, 600f), Offset(789f, 748f), cups.width, StrokeCap.Round)

        val inner = Stroke(width = 40f, cap = StrokeCap.Round)
        drawLine(phoneColor, Offset(338f, 599f), Offset(338f, 749f), inner.width, StrokeCap.Round)
        drawLine(phoneColor, Offset(686f, 599f), Offset(686f, 749f), inner.width, StrokeCap.Round)

        drawEarGlyph(earColor)
    }
}

/** Draws just the Hear ear swirl in the 1024×1024 logo coordinate space. */
private fun DrawScope.drawEarGlyph(earColor: Color) {
    val earOuter = Path().apply {
        moveTo(397f, 521f)
        cubicTo(397f, 449f, 444f, 399f, 512f, 399f)
        cubicTo(580f, 399f, 627f, 449f, 627f, 514f)
        cubicTo(627f, 584f, 573f, 604f, 560f, 665f)
        cubicTo(549f, 719f, 520f, 752f, 476f, 752f)
        cubicTo(440f, 752f, 416f, 730f, 408f, 699f)
    }
    drawPath(earOuter, earColor, style = Stroke(width = 49f, cap = StrokeCap.Round))

    val earInner = Path().apply {
        moveTo(470f, 535f)
        cubicTo(470f, 496f, 488f, 475f, 515f, 475f)
        cubicTo(538f, 475f, 554f, 492f, 554f, 514f)
        cubicTo(554f, 549f, 520f, 555f, 511f, 589f)
        quadraticTo(503f, 623f, 472f, 616f)
    }
    drawPath(earInner, earColor, style = Stroke(width = 43f, cap = StrokeCap.Round))
}

/**
 * Draws the metallic 3.5mm TRS audio jack plug pointing upward from [tipTopCenter].
 */
private fun DrawScope.drawJackPlug(
    tipTopCenter: Offset,
    bodyColor: Color,
    cableHeight: Float,
    fadeCable: Boolean = false,
) {
    val tipW = 9.dp.toPx()
    val tipH = 17.dp.toPx()
    val bodyW = 20.dp.toPx()
    val bodyH = 24.dp.toPx()
    val reliefW = 9.5.dp.toPx()
    val reliefH = 9.dp.toPx()
    val cableW = 4.6.dp.toPx()

    drawRoundRect(
        color = JACK_SILVER,
        topLeft = Offset(tipTopCenter.x - tipW / 2f, tipTopCenter.y),
        size = Size(tipW, tipH),
        cornerRadius = CornerRadius(tipW / 2f, tipW / 2f),
    )
    val bandH = 2.4.dp.toPx()
    drawRect(JACK_BAND, Offset(tipTopCenter.x - tipW / 2f, tipTopCenter.y + tipH * 0.28f), Size(tipW, bandH))
    drawRect(JACK_BAND, Offset(tipTopCenter.x - tipW / 2f, tipTopCenter.y + tipH * 0.60f), Size(tipW, bandH))

    val bodyTop = tipTopCenter.y + tipH - 1.dp.toPx()
    drawRoundRect(
        color = bodyColor,
        topLeft = Offset(tipTopCenter.x - bodyW / 2f, bodyTop),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx()),
    )
    val reliefTop = bodyTop + bodyH - 2.dp.toPx()
    drawRoundRect(
        color = bodyColor,
        topLeft = Offset(tipTopCenter.x - reliefW / 2f, reliefTop),
        size = Size(reliefW, reliefH),
        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
    )

    if (cableHeight > 0f) {
        val startY = reliefTop + reliefH - 2.dp.toPx()
        val endY = startY + cableHeight
        if (fadeCable) {
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(bodyColor, bodyColor.copy(alpha = 0f)),
                    startY = startY,
                    endY = endY,
                ),
                start = Offset(tipTopCenter.x, startY),
                end = Offset(tipTopCenter.x, endY),
                strokeWidth = cableW,
                cap = StrokeCap.Round,
            )
        } else {
            drawLine(
                color = bodyColor,
                start = Offset(tipTopCenter.x, startY),
                end = Offset(tipTopCenter.x, endY),
                strokeWidth = cableW,
                cap = StrokeCap.Round,
            )
        }
    }
}

/**
 * Draws the crisp white rectangular cable-tie tag wrapped across the cable, matching
 * the `hear_update_full.mp4` visual style (e.g., `0.0.4` or `FAILED`).
 */
private fun DrawScope.drawCableTag(
    measurer: TextMeasurer,
    text: String,
    center: Offset,
    rotationDeg: Float = 0f,
    alpha: Float = 1f,
) {
    if (alpha <= 0.01f) return
    val layout = measurer.measure(
        text = text,
        style = TextStyle(
            color = TAG_TEXT.copy(alpha = alpha),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.2.sp,
        ),
    )
    val padH = 10.dp.toPx()
    val padV = 4.dp.toPx()
    val w = layout.size.width + padH * 2f
    val h = layout.size.height + padV * 2f
    val topLeft = Offset(center.x - w / 2f, center.y - h / 2f)

    rotate(degrees = rotationDeg, pivot = center) {
        drawRoundRect(
            color = TAG_BG.copy(alpha = alpha),
            topLeft = topLeft,
            size = Size(w, h),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
        )
        drawText(
            textLayoutResult = layout,
            topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f),
        )
    }
}

/** Draws the thick solid white 8-tooth Settings gear used in the Maybe Later morph. */
private fun DrawScope.drawSolidGear(
    center: Offset,
    outerR: Float,
    color: Color,
) {
    val teeth = 8
    val innerR = outerR * 0.74f
    val halfTooth = 11.0 * PI / 180.0
    val gearPath = Path()
    for (i in 0 until teeth) {
        val base = (i * 360.0 / teeth) * PI / 180.0
        val a1 = base - halfTooth * 1.48
        val a2 = base - halfTooth * 0.85
        val a3 = base + halfTooth * 0.85
        val a4 = base + halfTooth * 1.48
        val p1 = Offset(center.x + (cos(a1) * innerR).toFloat(), center.y + (sin(a1) * innerR).toFloat())
        val p2 = Offset(center.x + (cos(a2) * outerR).toFloat(), center.y + (sin(a2) * outerR).toFloat())
        val p3 = Offset(center.x + (cos(a3) * outerR).toFloat(), center.y + (sin(a3) * outerR).toFloat())
        val p4 = Offset(center.x + (cos(a4) * innerR).toFloat(), center.y + (sin(a4) * innerR).toFloat())
        if (i == 0) gearPath.moveTo(p1.x, p1.y) else gearPath.lineTo(p1.x, p1.y)
        gearPath.lineTo(p2.x, p2.y)
        gearPath.lineTo(p3.x, p3.y)
        gearPath.lineTo(p4.x, p4.y)
    }
    gearPath.close()
    // Outer white ring body with rounded teeth + dark circular cutout for the red ear.
    drawPath(gearPath, color, style = Stroke(width = 4.dp.toPx(), join = StrokeJoin.Round))
    drawPath(gearPath, color)
    drawCircle(Color(0xFF0C0C0C), radius = outerR * 0.56f, center = center)
}

/**
 * Available state: muted Hear logo with the red 3.5mm jack hovering below carrying
 * the crisp white cable-tie tag showing only the version (e.g. `0.0.4`).
 * When [pluggingIn] becomes true, the jack shoots up and snaps into the logo before
 * firing [onPlugFinished] into Downloading.
 */
@Composable
internal fun AvailableJackHero(
    version: String,
    pluggingIn: Boolean,
    onPlugFinished: () -> Unit,
) {
    val measurer = rememberTextMeasurer()
    val inf = rememberInfiniteTransition(label = "availHover")
    val hoverY by inf.animateFloat(
        initialValue = 0f,
        targetValue = -8f,
        animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "hoverY",
    )

    val plugProgress = remember { Animatable(0f) }
    val ripple = remember { Animatable(0f) }

    LaunchedEffect(pluggingIn) {
        if (pluggingIn) {
            plugProgress.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow))
            ripple.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
            onPlugFinished()
        }
    }

    val p = plugProgress.value
    val jackOffsetDp = if (pluggingIn) (1f - p) * 44f else 44f + hoverY

    Canvas(modifier = Modifier.size(320.dp)) {
        val logoSize = size.minDimension * 0.72f
        val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.02f)
        val centerX = size.width / 2f
        val portY = logoTopLeft.y + logoSize * 0.73f

        // Snap-in contact ripple.
        if (ripple.value > 0f && ripple.value < 1f) {
            drawCircle(
                color = HEAR_LOGO_RED.copy(alpha = (1f - ripple.value) * 0.65f),
                radius = (16f + ripple.value * 72f).dp.toPx(),
                center = Offset(centerX, portY),
                style = Stroke(width = 3.dp.toPx()),
            )
        }

        drawHearLogo(HEAR_MUTED_PHONE, HEAR_MUTED_EAR, logoSize, logoTopLeft)

        val tipY = portY + jackOffsetDp.dp.toPx()
        drawJackPlug(
            tipTopCenter = Offset(centerX, tipY),
            bodyColor = HEAR_LOGO_RED,
            cableHeight = 96.dp.toPx(),
            fadeCable = true,
        )
        drawCableTag(
            measurer = measurer,
            text = version,
            center = Offset(centerX + 24.dp.toPx(), tipY + 62.dp.toPx()),
        )
    }
}

/**
 * Downloading state: exact `hear_update_full.mp4` look rendered natively in crisp 60fps
 * Canvas driven directly by the REAL download [progress] (`0f..1f`).
 * - Headphones + ear fill smoothly bottom-to-top in vibrant red + crisp white.
 * - Glowing equalizer waveform bars pulse on both sides of the plugged-in cable.
 * - White data dots travel upward along the red cable into the logo.
 * - White cable-tie tag displays ONLY the [version] (no `%` clutter!).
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
    val inf = rememberInfiniteTransition(label = "dlMotion")
    val wavePhase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
        label = "wave",
    )
    val dotFlow by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
        label = "dots",
    )

    Canvas(modifier = Modifier.size(320.dp)) {
        val logoSize = size.minDimension * 0.72f
        val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.02f)
        val centerX = size.width / 2f
        val portY = logoTopLeft.y + logoSize * 0.73f

        // Base muted logo underneath.
        drawHearLogo(HEAR_MUTED_PHONE, HEAR_MUTED_EAR, logoSize, logoTopLeft)

        // Live bottom-to-top fill clip spanning the logo's actual drawn vertical range (y: 216..804 of 1024).
        val logoVisualTop = logoTopLeft.y + logoSize * (200f / 1024f)
        val logoVisualBottom = logoTopLeft.y + logoSize * (805f / 1024f)
        val fillTop = logoVisualBottom - (logoVisualBottom - logoVisualTop) * smoothProgress

        if (smoothProgress > 0.005f) {
            clipRect(left = 0f, top = fillTop, right = size.width, bottom = logoVisualBottom + 8.dp.toPx()) {
                drawHearLogo(HEAR_LOGO_RED, Color.White, logoSize, logoTopLeft)
            }
        }

        // Pulsing horizontal equalizer waveform bars flanking the cable.
        val waveY = portY + 62.dp.toPx()
        val barCount = 12
        val barSpacing = 7.5.dp.toPx()
        val barW = 3.dp.toPx()
        for (side in listOf(-1, 1)) {
            for (i in 0 until barCount) {
                val dist = 28.dp.toPx() + i * barSpacing
                val x = centerX + side * dist
                val env = (1f - i.toFloat() / barCount)
                val wave = 0.25f + 0.75f * abs(sin(wavePhase + i * 0.55f + (if (side == 1) 1.2f else 0f)))
                val h = (4f + 22f * env * wave).dp.toPx()
                val lit = (i.toFloat() / barCount) <= smoothProgress + 0.15f
                drawLine(
                    color = if (lit) HEAR_LOGO_RED.copy(alpha = 0.45f + 0.55f * env) else Color(0xFF45454E),
                    start = Offset(x, waveY - h / 2f),
                    end = Offset(x, waveY + h / 2f),
                    strokeWidth = barW,
                    cap = StrokeCap.Round,
                )
            }
        }

        // Plugged-in red audio jack + solid cable running down.
        val tipY = portY + 4.dp.toPx()
        val cableLen = 96.dp.toPx()
        drawJackPlug(
            tipTopCenter = Offset(centerX, tipY),
            bodyColor = HEAR_LOGO_RED,
            cableHeight = cableLen,
            fadeCable = true,
        )

        // Two crisp white data dots flowing upward along the cable into the logo.
        val cableTop = tipY + 48.dp.toPx()
        val cableBottom = cableTop + 72.dp.toPx()
        listOf(0f, 0.5f).forEach { offset ->
            val t = (dotFlow + offset) % 1f
            val y = cableBottom - (cableBottom - cableTop) * t
            val alpha = sin(t * PI).toFloat()
            drawCircle(Color.White.copy(alpha = alpha), radius = 2.6.dp.toPx(), center = Offset(centerX, y))
        }

        // Clean white cable-tie tag keeping ONLY the version (no % on the tag!).
        drawCableTag(
            measurer = measurer,
            text = version,
            center = Offset(centerX + 26.dp.toPx(), waveY),
        )
    }
}

/**
 * Failed state: the wire snaps cleanly ONCE in the middle, leaving one tilted broken
 * plug stub and one dropped lower cable wearing the white `FAILED` tag, with the logo
 * resting muted gray (zero repeated shaking or re-breaking!).
 */
@Composable
internal fun FailedBrokenJackHero() {
    val measurer = rememberTextMeasurer()
    val snap = remember { Animatable(0f) }
    val sparks = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        delay(100L)
        launch { snap.animateTo(1f, tween(420, easing = FastOutSlowInEasing)) }
        sparks.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }

    val s = snap.value

    Canvas(modifier = Modifier.size(320.dp)) {
        val logoSize = size.minDimension * 0.72f
        val centerX = size.width / 2f
        val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.02f)
        val portY = logoTopLeft.y + logoSize * 0.73f
        val breakY = portY + 58.dp.toPx()

        // Logo settles calmly to muted gray.
        val phoneCol = lerpColor(HEAR_LOGO_RED, HEAR_MUTED_PHONE, s)
        val earCol = lerpColor(Color.White, HEAR_MUTED_EAR, s)
        drawHearLogo(phoneCol, earCol, logoSize, logoTopLeft)

        // Upper half (plug + short stub) cleanly snaps once and tilts left.
        val upperTx = -9.dp.toPx() * s
        val upperTy = -2.dp.toPx() * s
        val upperPivotY = breakY - 6.dp.toPx()
        withTransform({
            translate(left = upperTx, top = upperTy)
            rotate(degrees = -22f * s, pivot = Offset(centerX, upperPivotY))
        }) {
            drawJackPlug(
                tipTopCenter = Offset(centerX, portY + 4.dp.toPx()),
                bodyColor = HEAR_LOGO_RED,
                cableHeight = 14.dp.toPx(),
                fadeCable = false,
            )
        }

        // Lower half drops cleanly once and tilts right with the white FAILED tag.
        val lowerTx = 8.dp.toPx() * s
        val lowerTy = 18.dp.toPx() * s
        val lowerPivotY = breakY + 18.dp.toPx()
        withTransform({
            translate(left = lowerTx, top = lowerTy)
            rotate(degrees = 14f * s, pivot = Offset(centerX, lowerPivotY))
        }) {
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(HEAR_LOGO_RED, HEAR_LOGO_RED.copy(alpha = 0f)),
                    startY = breakY + 8.dp.toPx(),
                    endY = breakY + 72.dp.toPx(),
                ),
                start = Offset(centerX, breakY + 8.dp.toPx()),
                end = Offset(centerX, breakY + 72.dp.toPx()),
                strokeWidth = 4.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCableTag(
                measurer = measurer,
                text = "FAILED",
                center = Offset(centerX + 8.dp.toPx(), breakY + 26.dp.toPx()),
                rotationDeg = -18f * s,
            )
        }

        // Single clean spark flash right at the snap moment.
        val sp = sparks.value
        if (sp > 0f && sp < 1f) {
            val angles = listOf(-145f, -105f, -55f, -15f, 40f, 155f, 200f)
            angles.forEachIndexed { idx, deg ->
                val rad = deg * (PI / 180.0)
                val dist = (8f + sp * (36f + (idx % 3) * 10f)).dp.toPx()
                val pos = Offset(
                    centerX + (cos(rad) * dist).toFloat(),
                    breakY + (sin(rad) * dist).toFloat(),
                )
                drawCircle(
                    color = (if (idx % 2 == 0) Color.White else HEAR_LOGO_RED).copy(alpha = 1f - sp),
                    radius = (3f - sp * 1.8f).dp.toPx(),
                    center = pos,
                )
            }
        }
    }
}

/**
 * Ready state: cinematic finish transformation inspired by `hear_update_full.mp4`!
 * 1. Red jack unplugs smoothly downward (carrying the version tag cleanly away).
 * 2. Headphones + ear pop vibrantly red + white with a crisp spring settle.
 * 3. Glowing halo sparkle burst expands cleanly once.
 * 4. Twin symmetrical red soundwave arcs pulse smoothly outward from both ear cups.
 * 5. Diagonal glossy light sweep glides cleanly across the freshly loaded logo.
 */
@Composable
internal fun ReadyUnplugFreshHero(version: String) {
    val measurer = rememberTextMeasurer()
    val unplug = remember { Animatable(0f) }
    val popScale = remember { Animatable(0.92f) }
    val burst = remember { Animatable(0f) }
    val shine = remember { Animatable(-0.6f) }
    val soundWaves = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch { unplug.animateTo(1f, tween(600, easing = FastOutSlowInEasing)) }
        launch {
            delay(140L)
            popScale.animateTo(1.07f, tween(210, easing = FastOutSlowInEasing))
            popScale.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMediumLow))
        }
        launch {
            delay(100L)
            burst.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
        }
        launch {
            delay(520L)
            soundWaves.animateTo(1f, tween(950, easing = FastOutSlowInEasing))
        }
        launch {
            delay(460L)
            shine.animateTo(1.6f, tween(850, easing = FastOutSlowInEasing))
        }
    }

    val inf = rememberInfiniteTransition(label = "readyLoop")
    val ambientWave by inf.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "ambientWave",
    )

    Canvas(modifier = Modifier.size(320.dp)) {
        val logoSize = size.minDimension * 0.70f
        val centerX = size.width / 2f
        val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.04f)
        val logoCenter = Offset(centerX, logoTopLeft.y + logoSize * 0.50f)
        val portY = logoTopLeft.y + logoSize * 0.73f

        // Soft glowing red aura behind the freshly updated logo.
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(HEAR_LOGO_RED.copy(alpha = 0.24f), Color.Transparent),
                center = logoCenter,
                radius = size.minDimension * 0.46f,
            ),
            radius = size.minDimension * 0.46f,
            center = logoCenter,
        )

        // Celebratory expanding ring + sparkle dust on completion.
        val b = burst.value
        if (b > 0f && b < 1f) {
            drawCircle(
                color = HEAR_LOGO_RED.copy(alpha = (1f - b) * 0.75f),
                radius = logoSize * (0.38f + 0.26f * b),
                center = logoCenter,
                style = Stroke(width = (3.5f - b * 2.2f).dp.toPx()),
            )
            val count = 18
            for (i in 0 until count) {
                val angle = (i * 360f / count) * (PI / 180.0)
                val jitter = (i % 3) * 0.08f
                val dist = logoSize * (0.40f + (0.28f + jitter) * b)
                val pos = Offset(
                    logoCenter.x + (cos(angle) * dist).toFloat(),
                    logoCenter.y + (sin(angle) * dist).toFloat(),
                )
                val c = if (i % 2 == 0) Color.White else HEAR_LOGO_RED
                drawCircle(c.copy(alpha = 1f - b), radius = (3.4f - b * 2f).dp.toPx(), center = pos)
            }
        }

        // Twin soundwave arcs radiating outward from left and right ear cups (fresh sound!).
        val waveP = if (soundWaves.value < 1f) soundWaves.value else ambientWave
        val waveAlpha = (1f - waveP) * 0.75f
        if (waveAlpha > 0.02f) {
            val leftCup = Offset(logoTopLeft.x + logoSize * 0.22f, logoTopLeft.y + logoSize * 0.66f)
            val rightCup = Offset(logoTopLeft.x + logoSize * 0.78f, logoTopLeft.y + logoSize * 0.66f)
            listOf(1f, 0.55f).forEach { factor ->
                val r = (18f + waveP * 56f * factor).dp.toPx()
                val arcSize = Size(r * 2f, r * 2f)
                val a = waveAlpha * factor
                drawArc(
                    color = HEAR_LOGO_RED.copy(alpha = a),
                    startAngle = 145f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(leftCup.x - r, leftCup.y - r),
                    size = arcSize,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = HEAR_LOGO_RED.copy(alpha = a),
                    startAngle = -35f,
                    sweepAngle = 70f,
                    useCenter = false,
                    topLeft = Offset(rightCup.x - r, rightCup.y - r),
                    size = arcSize,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }

        // Vibrant freshly loaded Hear logo.
        withTransform({
            scale(popScale.value, popScale.value, pivot = logoCenter)
        }) {
            drawHearLogo(HEAR_LOGO_RED, Color.White, logoSize, logoTopLeft)
        }

        // Diagonal glossy shine sweep across the freshly updated headphones.
        val sh = shine.value
        if (sh > -0.55f && sh < 1.55f) {
            val bandX = logoTopLeft.x + logoSize * sh
            val bandW = logoSize * 0.28f
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.20f), Color.Transparent),
                    start = Offset(bandX - bandW, logoTopLeft.y),
                    end = Offset(bandX + bandW, logoTopLeft.y + logoSize),
                ),
                topLeft = logoTopLeft,
                size = Size(logoSize, logoSize),
            )
        }

        // Red jack cleanly unplugs downward and fades out, showing the update is detached & done.
        val u = unplug.value
        val jackAlpha = (1f - u).coerceIn(0f, 1f)
        if (jackAlpha > 0.02f) {
            val jackY = portY + (4f + u * 66f).dp.toPx()
            drawJackPlug(
                tipTopCenter = Offset(centerX, jackY),
                bodyColor = HEAR_LOGO_RED.copy(alpha = jackAlpha),
                cableHeight = 64.dp.toPx(),
                fadeCable = true,
            )
            drawCableTag(
                measurer = measurer,
                text = version,
                center = Offset(centerX + 24.dp.toPx(), jackY + 58.dp.toPx()),
                alpha = jackAlpha,
            )
        }
    }
}

/**
 * Maybe later choreography inspired directly by `hear_update_full.mp4` (WITHOUT the "1" badge!):
 * 1. Gray headphones morph into a crisp solid WHITE 8-tooth Settings gear while the RED ear
 *    stays centered right inside the gear.
 * 2. The red audio jack cable rises from the bottom and winds cleanly TWICE around the gear,
 *    resting its silver tip + white version tag at the upper right.
 */
@Composable
internal fun LaterWindToSettingsHero(
    version: String,
    onFinished: (() -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val morph = remember { Animatable(0f) }
    val wind = remember { Animatable(0f) }
    val captionAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch { morph.animateTo(1f, tween(580, easing = FastOutSlowInEasing)) }
        launch {
            delay(360L)
            wind.animateTo(1f, tween(1150, easing = FastOutSlowInEasing))
        }
        launch {
            delay(1050L)
            captionAlpha.animateTo(1f, tween(360))
        }
        if (onFinished != null) {
            delay(2350L)
            onFinished()
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(310.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height * 0.45f)
                val logoSize = size.minDimension * 0.62f
                val logoTopLeft = Offset(center.x - logoSize / 2f, center.y - logoSize * 0.52f)
                val m = morph.value

                // Outgoing muted headphones shrink & turn as they morph into the white gear.
                if (m < 0.78f) {
                    val phoneA = (1f - m / 0.78f).coerceIn(0f, 1f)
                    val s = 1f - 0.30f * m
                    withTransform({
                        scale(s, s, pivot = center)
                        rotate(m * 45f, pivot = center)
                    }) {
                        drawHearLogo(
                            phoneColor = HEAR_MUTED_PHONE.copy(alpha = phoneA),
                            earColor = Color.Transparent,
                            boxSize = logoSize,
                            topLeft = logoTopLeft,
                        )
                    }
                }

                // Incoming solid crisp WHITE Settings gear pops in with a smooth quarter turn.
                if (m > 0.16f) {
                    val gm = ((m - 0.16f) / 0.84f).coerceIn(0f, 1f)
                    val gearR = size.minDimension * 0.27f
                    withTransform({
                        scale(0.68f + 0.32f * gm, 0.68f + 0.32f * gm, pivot = center)
                        rotate(-90f + 90f * gm, pivot = center)
                    }) {
                        drawSolidGear(center = center, outerR = gearR, color = Color(0xFFEDEDED).copy(alpha = gm))
                    }
                }

                // Red ear stays centered inside the gear as it turns vibrant Hear red.
                val earColor = lerpColor(HEAR_MUTED_EAR, HEAR_LOGO_RED, m)
                val earScale = 0.76f * (logoSize / 1024f)
                withTransform({
                    translate(left = center.x - 512f * earScale, top = center.y - 575f * earScale)
                    scale(earScale, earScale, pivot = Offset.Zero)
                }) {
                    drawEarGlyph(earColor)
                }

                // Red audio cable rising from the bottom and winding TWICE around the white gear (NO "1" badge!).
                val w = wind.value
                if (w > 0f) {
                    val outerCoilR = size.minDimension * 0.35f
                    val innerCoilR = size.minDimension * 0.32f
                    val cableW = 4.6.dp.toPx()

                    // Vertical feed line from bottom edge into coil start.
                    val coilBottomY = center.y + outerCoilR
                    val feedBottomY = size.height
                    drawLine(
                        color = HEAR_LOGO_RED,
                        start = Offset(center.x, feedBottomY),
                        end = Offset(center.x, coilBottomY),
                        strokeWidth = cableW,
                        cap = StrokeCap.Round,
                    )

                    // First full outer loop (0..360° clockwise starting from bottom).
                    val loop1 = (w * 2f).coerceIn(0f, 1f)
                    drawArc(
                        color = HEAR_LOGO_RED,
                        startAngle = 90f,
                        sweepAngle = 360f * loop1,
                        useCenter = false,
                        topLeft = Offset(center.x - outerCoilR, center.y - outerCoilR),
                        size = Size(outerCoilR * 2f, outerCoilR * 2f),
                        style = Stroke(width = cableW, cap = StrokeCap.Round),
                    )

                    // Second inner wrap resting at upper-right (~235°).
                    val loop2 = ((w - 0.5f) * 2f).coerceIn(0f, 1f)
                    if (loop2 > 0f) {
                        drawArc(
                            color = HEAR_LOGO_RED,
                            startAngle = 90f,
                            sweepAngle = 235f * loop2,
                            useCenter = false,
                            topLeft = Offset(center.x - innerCoilR, center.y - innerCoilR),
                            size = Size(innerCoilR * 2f, innerCoilR * 2f),
                            style = Stroke(width = cableW, cap = StrokeCap.Round),
                        )
                    }

                    // Leading 3.5mm plug tip + white version tag riding cleanly along the cable head.
                    val activeR = if (w < 0.5f) outerCoilR else innerCoilR
                    val activeAngleDeg = if (w < 0.5f) 90f + 360f * loop1 else 90f + 235f * loop2
                    val rad = activeAngleDeg * (PI / 180.0)
                    val tipPos = Offset(
                        center.x + (cos(rad) * activeR).toFloat(),
                        center.y + (sin(rad) * activeR).toFloat(),
                    )
                    withTransform({
                        rotate(degrees = activeAngleDeg + 180f, pivot = tipPos)
                    }) {
                        drawJackPlug(
                            tipTopCenter = tipPos,
                            bodyColor = HEAR_LOGO_RED,
                            cableHeight = 0f,
                            fadeCable = false,
                        )
                    }
                    // Tag sits neatly outside the coil near the plug head (NO "1" badge!).
                    val tagDist = activeR + 30.dp.toPx()
                    val tagPos = Offset(
                        center.x + (cos(rad) * tagDist).toFloat(),
                        center.y + (sin(rad) * tagDist).toFloat(),
                    )
                    drawCableTag(
                        measurer = measurer,
                        text = version,
                        center = tagPos,
                        rotationDeg = if (w > 0.7f) -26f else 0f,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Saved in Settings › Updates",
            color = Color(0xFFB4B4BC),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.alpha(captionAlpha.value),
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

    Canvas(modifier = Modifier.size(260.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension * 0.36f
        val logoSize = size.minDimension * 0.56f

        drawCircle(
            color = Color.White.copy(alpha = 0.08f),
            radius = r,
            center = center,
            style = Stroke(width = 4.dp.toPx()),
        )
        rotate(angle, pivot = center) {
            drawArc(
                color = HEAR_LOGO_RED,
                startAngle = 0f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(center.x - r, center.y - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
            )
            drawArc(
                color = Color(0xFFFF6961).copy(alpha = 0.5f),
                startAngle = 180f,
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(center.x - r, center.y - r),
                size = Size(r * 2f, r * 2f),
                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
            )
        }
        drawHearLogo(
            phoneColor = HEAR_LOGO_RED,
            earColor = Color.White,
            boxSize = logoSize,
            topLeft = Offset(center.x - logoSize / 2f, center.y - logoSize / 2f),
        )
    }
}

private fun lerpColor(start: Color, end: Color, fraction: Float): Color {
    val t = fraction.coerceIn(0f, 1f)
    return Color(
        red = start.red + (end.red - start.red) * t,
        green = start.green + (end.green - start.green) * t,
        blue = start.blue + (end.blue - start.blue) * t,
        alpha = start.alpha + (end.alpha - start.alpha) * t,
    )
}
