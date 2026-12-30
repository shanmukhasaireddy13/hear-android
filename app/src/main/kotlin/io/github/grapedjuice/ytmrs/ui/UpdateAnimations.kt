package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val HEAR_LOGO_RED = Color(0xFFFF2D37)
private val HEAR_MUTED_PHONE = Color(0xFF474750)
private val HEAR_MUTED_EAR = Color(0xFF5D5D66)
private val JACK_SILVER = Color(0xFFE6E6EC)
private val JACK_BAND = Color(0xFF232329)

/**
 * Draws the exact Hear silhouette from `res/drawable/ic_launcher_foreground.xml`
 * centered inside a square [boxSize] canvas area, enabling crisp per-state color
 * and shine transitions without raster blur.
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
        // Headphone arch.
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

        // Outer ear cups.
        val cups = Stroke(width = 112f, cap = StrokeCap.Round)
        drawLine(phoneColor, Offset(235f, 600f), Offset(235f, 748f), cups.width, StrokeCap.Round)
        drawLine(phoneColor, Offset(789f, 600f), Offset(789f, 748f), cups.width, StrokeCap.Round)

        // Inner cushions.
        val inner = Stroke(width = 40f, cap = StrokeCap.Round)
        drawLine(phoneColor, Offset(338f, 599f), Offset(338f, 749f), inner.width, StrokeCap.Round)
        drawLine(phoneColor, Offset(686f, 599f), Offset(686f, 749f), inner.width, StrokeCap.Round)

        // Outer ear curve.
        val earOuter = Path().apply {
            moveTo(397f, 521f)
            cubicTo(397f, 449f, 444f, 399f, 512f, 399f)
            cubicTo(580f, 399f, 627f, 449f, 627f, 514f)
            cubicTo(627f, 584f, 573f, 604f, 560f, 665f)
            cubicTo(549f, 719f, 520f, 752f, 476f, 752f)
            cubicTo(440f, 752f, 416f, 730f, 408f, 699f)
        }
        drawPath(earOuter, earColor, style = Stroke(width = 49f, cap = StrokeCap.Round))

        // Inner ear swirl.
        val earInner = Path().apply {
            moveTo(470f, 535f)
            cubicTo(470f, 496f, 488f, 475f, 515f, 475f)
            cubicTo(538f, 475f, 554f, 492f, 554f, 514f)
            cubicTo(554f, 549f, 520f, 555f, 511f, 589f)
            quadraticTo(503f, 623f, 472f, 616f)
        }
        drawPath(earInner, earColor, style = Stroke(width = 43f, cap = StrokeCap.Round))
    }
}

/**
 * Draws the metallic 3.5mm TRS audio jack plug pointing upward from [bodyTopCenter].
 */
private fun DrawScope.drawJackPlug(
    tipTopCenter: Offset,
    bodyColor: Color,
    cableHeight: Float,
    fadeCable: Boolean = true,
) {
    val tipW = 10.dp.toPx()
    val tipH = 18.dp.toPx()
    val bodyW = 22.dp.toPx()
    val bodyH = 26.dp.toPx()
    val reliefW = 10.dp.toPx()
    val reliefH = 10.dp.toPx()
    val cableW = 4.5.dp.toPx()

    // Silver plug tip (rounded top).
    drawRoundRect(
        color = JACK_SILVER,
        topLeft = Offset(tipTopCenter.x - tipW / 2f, tipTopCenter.y),
        size = Size(tipW, tipH),
        cornerRadius = CornerRadius(tipW / 2f, tipW / 2f),
    )
    // Two dark TRS insulating rings.
    val bandH = 2.6.dp.toPx()
    drawRect(
        color = JACK_BAND,
        topLeft = Offset(tipTopCenter.x - tipW / 2f, tipTopCenter.y + tipH * 0.30f),
        size = Size(tipW, bandH),
    )
    drawRect(
        color = JACK_BAND,
        topLeft = Offset(tipTopCenter.x - tipW / 2f, tipTopCenter.y + tipH * 0.62f),
        size = Size(tipW, bandH),
    )

    // Red molded barrel.
    val bodyTop = tipTopCenter.y + tipH - 1.dp.toPx()
    drawRoundRect(
        color = bodyColor,
        topLeft = Offset(tipTopCenter.x - bodyW / 2f, bodyTop),
        size = Size(bodyW, bodyH),
        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
    )
    // Strain relief collar.
    val reliefTop = bodyTop + bodyH - 2.dp.toPx()
    drawRoundRect(
        color = bodyColor,
        topLeft = Offset(tipTopCenter.x - reliefW / 2f, reliefTop),
        size = Size(reliefW, reliefH),
        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
    )

    // Cable.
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
 * Draws a crisp rounded settings gear centered at [center].
 */
private fun DrawScope.drawSettingsGear(
    center: Offset,
    outerR: Float,
    color: Color,
) {
    val teeth = 8
    val innerR = outerR * 0.72f
    val toothHalfAngle = 11.5 * PI / 180.0
    val gearPath = Path()
    for (i in 0 until teeth) {
        val baseAngle = (i * 360.0 / teeth) * PI / 180.0
        val a1 = baseAngle - toothHalfAngle * 1.45
        val a2 = baseAngle - toothHalfAngle * 0.85
        val a3 = baseAngle + toothHalfAngle * 0.85
        val a4 = baseAngle + toothHalfAngle * 1.45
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
    drawPath(gearPath, color, style = Stroke(width = 6.dp.toPx(), join = StrokeJoin.Round))
    drawPath(gearPath, color.copy(alpha = 0.14f))
    drawCircle(color, radius = outerR * 0.30f, center = center, style = Stroke(width = 6.dp.toPx()))
}

/**
 * Available state: muted Hear logo waiting above while the red 3.5mm audio jack hovers
 * below carrying a crisp [version] pill tag. When [pluggingIn] flips true, the jack snaps
 * straight up into the logo with a red ripple before firing [onPlugFinished].
 */
@Composable
internal fun AvailableJackHero(
    version: String,
    pluggingIn: Boolean,
    onPlugFinished: () -> Unit,
) {
    val inf = rememberInfiniteTransition(label = "jackHover")
    val hoverY by inf.animateFloat(
        initialValue = 0f,
        targetValue = -10f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "hoverY",
    )
    val glowPulse by inf.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.18f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow",
    )

    val plugProgress = remember { Animatable(0f) }
    val ripple = remember { Animatable(0f) }
    val logoFlash = remember { Animatable(0f) }

    LaunchedEffect(pluggingIn) {
        if (pluggingIn) {
            plugProgress.animateTo(
                1f,
                spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
            )
            launch { logoFlash.animateTo(1f, tween(220)) }
            ripple.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
            onPlugFinished()
        }
    }

    val p = plugProgress.value
    val activePhoneColor = lerpColor(HEAR_MUTED_PHONE, HEAR_LOGO_RED, logoFlash.value)
    val activeEarColor = lerpColor(HEAR_MUTED_EAR, Color.White, logoFlash.value)
    val effectiveJackOffsetDp = if (pluggingIn) (1f - p) * 46f else 46f + hoverY

    Box(
        modifier = Modifier.size(310.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val logoSize = size.minDimension * 0.66f
            val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.02f)
            val centerX = size.width / 2f
            val portY = logoTopLeft.y + logoSize * 0.72f

            // Subtle ambient glow centered near the plug-in zone.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(HEAR_LOGO_RED.copy(alpha = glowPulse + logoFlash.value * 0.18f), Color.Transparent),
                    center = Offset(centerX, portY),
                    radius = size.minDimension * 0.44f,
                ),
                radius = size.minDimension * 0.44f,
                center = Offset(centerX, portY),
            )

            // Snap-in contact ripple.
            if (ripple.value > 0f && ripple.value < 1f) {
                val r = (18f + ripple.value * 95f).dp.toPx()
                drawCircle(
                    color = HEAR_LOGO_RED.copy(alpha = (1f - ripple.value) * 0.7f),
                    radius = r,
                    center = Offset(centerX, portY),
                    style = Stroke(width = 3.dp.toPx()),
                )
            }

            // Hear logo.
            drawHearLogo(
                phoneColor = activePhoneColor,
                earColor = activeEarColor,
                boxSize = logoSize,
                topLeft = logoTopLeft,
            )

            // Jack hovering below and snapping upward when Update now is tapped.
            val tipY = portY + effectiveJackOffsetDp.dp.toPx()
            drawJackPlug(
                tipTopCenter = Offset(centerX, tipY),
                bodyColor = HEAR_LOGO_RED,
                cableHeight = 80.dp.toPx(),
                fadeCable = true,
            )
        }

        // Crisp version tag riding alongside the jack cable (fades away as it plugs in).
        val tagAlpha = (1f - p * 2.2f).coerceIn(0f, 1f)
        if (tagAlpha > 0.01f) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset(x = 58.dp, y = (224f + if (pluggingIn) 0f else hoverY).dp)
                    .alpha(tagAlpha)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF1F1213))
                    .border(1.2.dp, HEAR_LOGO_RED.copy(alpha = 0.75f), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(HEAR_LOGO_RED),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "v$version",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * Ready state: the red jack unplugs smoothly downward while the Hear logo pops to vibrant
 * brand red + white, catches a glossy diagonal shine sweep, emits a subtle ring burst, and
 * shows a small emerald verified badge.
 */
@Composable
internal fun ReadyUnplugFreshHero() {
    val unplug = remember { Animatable(0f) }
    val popScale = remember { Animatable(0.92f) }
    val shine = remember { Animatable(-0.6f) }
    val burst = remember { Animatable(0f) }
    val badgeScale = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            unplug.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        }
        launch {
            delay(180L)
            popScale.animateTo(1.06f, tween(200, easing = FastOutSlowInEasing))
            popScale.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow))
        }
        launch {
            delay(280L)
            burst.animateTo(1f, tween(780, easing = FastOutSlowInEasing))
        }
        launch {
            delay(360L)
            shine.animateTo(1.6f, tween(760, easing = FastOutSlowInEasing))
        }
        launch {
            delay(500L)
            badgeScale.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMedium))
        }
    }

    val inf = rememberInfiniteTransition(label = "readyBreath")
    val glowAlpha by inf.animateFloat(
        initialValue = 0.16f,
        targetValue = 0.28f,
        animationSpec = infiniteRepeatable(tween(2000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow",
    )

    Box(
        modifier = Modifier.size(310.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val logoSize = size.minDimension * 0.68f
            val centerX = size.width / 2f
            val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.04f)
            val logoCenter = Offset(centerX, logoTopLeft.y + logoSize * 0.52f)
            val portY = logoTopLeft.y + logoSize * 0.72f

            // Vibrant breathing glow behind the freshly loaded logo.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(HEAR_LOGO_RED.copy(alpha = glowAlpha), Color.Transparent),
                    center = logoCenter,
                    radius = size.minDimension * 0.48f,
                ),
                radius = size.minDimension * 0.48f,
                center = logoCenter,
            )

            // Expanding celebration ring + sparkles.
            val b = burst.value
            if (b > 0f && b < 1f) {
                val ringR = logoSize * (0.44f + 0.34f * b)
                drawCircle(
                    color = HEAR_LOGO_RED.copy(alpha = (1f - b) * 0.55f),
                    radius = ringR,
                    center = logoCenter,
                    style = Stroke(width = (3.5f - b * 2f).dp.toPx()),
                )
                val count = 10
                for (i in 0 until count) {
                    val angle = (i * 360f / count) * (PI / 180.0)
                    val dist = logoSize * (0.48f + 0.36f * b)
                    val dotR = (4.2f - b * 2.4f).dp.toPx()
                    val pos = Offset(
                        logoCenter.x + (cos(angle) * dist).toFloat(),
                        logoCenter.y + (sin(angle) * dist).toFloat(),
                    )
                    val c = if (i % 3 == 0) Color(0xFF30D158) else if (i % 2 == 0) Color.White else HEAR_LOGO_RED
                    drawCircle(c.copy(alpha = 1f - b), radius = dotR, center = pos)
                }
            }

            // Freshly loaded vibrant Hear logo.
            withTransform({
                scale(popScale.value, popScale.value, pivot = logoCenter)
            }) {
                drawHearLogo(
                    phoneColor = HEAR_LOGO_RED,
                    earColor = Color.White,
                    boxSize = logoSize,
                    topLeft = logoTopLeft,
                )
            }

            // Subtle glossy light sweep across the fresh logo.
            val s = shine.value
            if (s > -0.55f && s < 1.55f) {
                val bandX = logoTopLeft.x + logoSize * s
                val bandW = logoSize * 0.32f
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.14f), Color.Transparent),
                        start = Offset(bandX - bandW, logoTopLeft.y),
                        end = Offset(bandX + bandW, logoTopLeft.y + logoSize),
                    ),
                    topLeft = logoTopLeft,
                    size = Size(logoSize, logoSize),
                )
            }

            // Audio jack unplugs downward cleanly and fades out slightly once free.
            val u = unplug.value
            val jackY = portY + (u * 58f).dp.toPx()
            val jackAlpha = (1f - u * 0.55f).coerceIn(0.45f, 1f)
            drawJackPlug(
                tipTopCenter = Offset(centerX, jackY),
                bodyColor = HEAR_LOGO_RED.copy(alpha = jackAlpha),
                cableHeight = 64.dp.toPx(),
                fadeCable = true,
            )
        }

        // Small emerald checkmark badge popped on the upper-right shoulder of the fresh logo.
        val bs = badgeScale.value
        if (bs > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = (-54).dp, y = 44.dp)
                    .graphicsLayer {
                        scaleX = bs
                        scaleY = bs
                    }
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF30D158))
                    .border(3.dp, Color(0xFF0C0C0C), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.size(16.dp)) {
                    val p = Path().apply {
                        moveTo(size.width * 0.18f, size.height * 0.52f)
                        lineTo(size.width * 0.42f, size.height * 0.76f)
                        lineTo(size.width * 0.84f, size.height * 0.26f)
                    }
                    drawPath(
                        p,
                        Color(0xFF061A0B),
                        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}

/**
 * Failed state: the jack snaps cleanly in half in the middle of the cable with sparks flying,
 * the upper plug tilts slightly off-axis, and the logo drains back to muted gray.
 */
@Composable
internal fun FailedBrokenJackHero() {
    val snap = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    val sparks = remember { Animatable(0f) }
    val drain = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        delay(120L)
        launch { drain.animateTo(1f, tween(340)) }
        launch { snap.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
        launch { sparks.animateTo(1f, tween(680, easing = FastOutSlowInEasing)) }
        listOf(10f, -8f, 6f, -4f, 2f, 0f).forEach { target ->
            shake.animateTo(target, tween(55, easing = FastOutSlowInEasing))
        }
    }

    val inf = rememberInfiniteTransition(label = "brokenPulse")
    val glowAlpha by inf.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.18f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow",
    )

    Box(
        modifier = Modifier
            .size(310.dp)
            .offset(x = shake.value.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val logoSize = size.minDimension * 0.64f
            val centerX = size.width / 2f
            val logoTopLeft = Offset((size.width - logoSize) / 2f, size.height * 0.02f)
            val portY = logoTopLeft.y + logoSize * 0.72f
            val breakY = portY + 62.dp.toPx()

            // Muted red warning glow at the snapped joint.
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFFFF453A).copy(alpha = glowAlpha), Color.Transparent),
                    center = Offset(centerX, breakY),
                    radius = size.minDimension * 0.36f,
                ),
                radius = size.minDimension * 0.36f,
                center = Offset(centerX, breakY),
            )

            // Hear logo drains from red back to muted gray.
            val phoneCol = lerpColor(HEAR_LOGO_RED, HEAR_MUTED_PHONE, drain.value)
            val earCol = lerpColor(Color.White, HEAR_MUTED_EAR, drain.value)
            drawHearLogo(phoneCol, earCol, logoSize, logoTopLeft)

            val s = snap.value

            // Upper broken half (plug + short torn stub) tilted up-left.
            val upperTx = -10.dp.toPx() * s
            val upperTy = -4.dp.toPx() * s
            val upperPivotY = breakY - 8.dp.toPx()
            withTransform({
                translate(left = upperTx, top = upperTy)
                rotate(degrees = -18f * s, pivot = Offset(centerX, upperPivotY))
            }) {
                drawJackPlug(
                    tipTopCenter = Offset(centerX, portY + 6.dp.toPx()),
                    bodyColor = Color(0xFFFF453A),
                    cableHeight = 14.dp.toPx(),
                    fadeCable = false,
                )
            }

            // Lower broken cable half tilted down-right with visible jagged gap.
            val lowerTx = 12.dp.toPx() * s
            val lowerTy = 18.dp.toPx() * s
            val lowerPivotY = breakY + 12.dp.toPx()
            withTransform({
                translate(left = lowerTx, top = lowerTy)
                rotate(degrees = 14f * s, pivot = Offset(centerX, lowerPivotY))
            }) {
                drawLine(
                    brush = Brush.verticalGradient(
                        colors = listOf(Color(0xFFFF453A), Color(0xFFFF453A).copy(alpha = 0f)),
                        startY = breakY + 10.dp.toPx(),
                        endY = breakY + 68.dp.toPx(),
                    ),
                    start = Offset(centerX, breakY + 10.dp.toPx()),
                    end = Offset(centerX, breakY + 68.dp.toPx()),
                    strokeWidth = 4.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // Sparks shooting out of the break point.
            val sp = sparks.value
            if (sp > 0f && sp < 1f) {
                val angles = listOf(-140f, -110f, -50f, -20f, 35f, 150f, 200f, 10f)
                angles.forEachIndexed { idx, deg ->
                    val rad = deg * (PI / 180.0)
                    val dist = (10f + sp * (44f + (idx % 3) * 14f)).dp.toPx()
                    val pos = Offset(
                        centerX + (cos(rad) * dist).toFloat(),
                        breakY + (sin(rad) * dist).toFloat(),
                    )
                    val dotColor = if (idx % 2 == 0) Color(0xFFFFD60A) else Color(0xFFFF453A)
                    drawCircle(dotColor.copy(alpha = (1f - sp).coerceIn(0f, 1f)), radius = (3.4f - sp * 2f).dp.toPx(), center = pos)
                }
            }
        }
    }
}

/**
 * Maybe later choreography: the Hear logo morphs into the Settings gear icon while the
 * red audio jack cable wraps 360°+ around it, showing the update waits inside Settings.
 */
@Composable
internal fun LaterWindToSettingsHero(onFinished: (() -> Unit)? = null) {
    val morph = remember { Animatable(0f) }
    val wind = remember { Animatable(0f) }
    val captionAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch {
            morph.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
        }
        launch {
            delay(260L)
            wind.animateTo(1f, tween(820, easing = FastOutSlowInEasing))
        }
        launch {
            delay(760L)
            captionAlpha.animateTo(1f, tween(340))
        }
        if (onFinished != null) {
            delay(1750L)
            onFinished()
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier.size(290.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val logoSize = size.minDimension * 0.60f
                val m = morph.value

                // Outgoing Hear logo scales down & turns slightly as it turns into Settings.
                if (m < 0.85f) {
                    val alpha = (1f - m / 0.85f).coerceIn(0f, 1f)
                    val s = 1f - 0.35f * m
                    withTransform({
                        scale(s, s, pivot = center)
                        rotate(m * 60f, pivot = center)
                    }) {
                        drawHearLogo(
                            phoneColor = HEAR_MUTED_PHONE.copy(alpha = alpha),
                            earColor = HEAR_MUTED_EAR.copy(alpha = alpha),
                            boxSize = logoSize,
                            topLeft = Offset(center.x - logoSize / 2f, center.y - logoSize / 2f),
                        )
                    }
                }

                // Incoming Settings gear icon pops in with a clean quarter turn.
                if (m > 0.15f) {
                    val gm = ((m - 0.15f) / 0.85f).coerceIn(0f, 1f)
                    val gearScale = 0.65f + 0.35f * gm
                    val gearR = size.minDimension * 0.21f
                    withTransform({
                        scale(gearScale, gearScale, pivot = center)
                        rotate(-90f + 90f * gm, pivot = center)
                    }) {
                        drawSettingsGear(center = center, outerR = gearR, color = Color.White.copy(alpha = gm))
                    }
                }

                // Red audio cable winds tightly around the Settings gear icon.
                val w = wind.value
                if (w > 0f) {
                    val orbitR = size.minDimension * 0.34f
                    val startAngle = 90f
                    val sweepAngle = 390f * w
                    drawArc(
                        color = HEAR_LOGO_RED,
                        startAngle = startAngle,
                        sweepAngle = sweepAngle,
                        useCenter = false,
                        topLeft = Offset(center.x - orbitR, center.y - orbitR),
                        size = Size(orbitR * 2f, orbitR * 2f),
                        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
                    )
                    // Leading 3.5mm plug tip orbiting the cable head.
                    val tipAngleDeg = startAngle + sweepAngle
                    val tipRad = tipAngleDeg * (PI / 180.0)
                    val tipPos = Offset(
                        center.x + (cos(tipRad) * orbitR).toFloat(),
                        center.y + (sin(tipRad) * orbitR).toFloat(),
                    )
                    withTransform({
                        rotate(degrees = tipAngleDeg + 180f, pivot = tipPos)
                    }) {
                        drawJackPlug(
                            tipTopCenter = tipPos,
                            bodyColor = HEAR_LOGO_RED,
                            cableHeight = 0f,
                            fadeCable = false,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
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
