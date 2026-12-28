/*
 * Vendored from Kyant0/AndroidLiquidGlass (kmp branch)
 * https://github.com/Kyant0/AndroidLiquidGlass — Copyright 2025 Kyant0, Apache License 2.0
 * app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidSlider.kt
 *
 * Not published as a library — ported straight from the catalog demo app that
 * showcases Kyant0/backdrop, source-only. Package renamed, imports repointed at
 * this app's vendored com.convx.music.ui.component.backdrop, and
 * com.kyant.shapes.Capsule swapped for RoundedCornerShape(percent = 50) (the
 * lens effect only supports CornerBasedShape here — see GlassEffect.kt).
 *
 * Vendored from Kyant0/AndroidLiquidGlass (kmp branch)
 * https://github.com/Kyant0/AndroidLiquidGlass — Copyright 2025 Kyant0, Apache License 2.0
 * app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidToggle.kt
 *
 * Not published as a library — ported straight from the catalog demo app that
 * showcases Kyant0/backdrop, source-only. Package renamed, imports repointed at
 * this app's vendored com.convx.music.ui.component.backdrop, and
 * com.kyant.shapes.Capsule swapped for RoundedCornerShape(percent = 50) (the
 * lens effect only supports CornerBasedShape here — see GlassEffect.kt).
 *
 * Not wired into any screen yet — vendored for later use.
 *
 * Copyright 2026, compose-miuix-ui contributors
 * SPDX-License-Identifier: Apache-2.0
 *
 * Ported one-to-one from the reference app's DampedDragAnimation. The only Convx extension is
 * snapValue(), used when an external pager already owns the position animation;
 * it is not used by pointer drag/press/release behavior.
 *
 * From Convx (https://github.com/cosmictaserdev-creator/Convx), changed for Aeri in December 2026.
 * This covers the knob, its springs and its stretch. See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui.glass

import android.os.Build
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** How a knob of glass changes under a finger, as plain numbers. */
internal object KnobRules {
    /** Between the size at rest and the full one, [lift] of the way; never less than nothing. */
    fun grown(rest: Float, full: Float, lift: Float): Float = (rest + (full - rest) * lift).coerceAtLeast(0f)

    /** How much longer it gets as it goes [speed] dp a second along its line, either way. */
    fun along(speed: Float): Float = 1f / (1f - (abs(speed) / 4500f).coerceAtMost(0.2f))

    /** And how much thinner. */
    fun across(speed: Float): Float = 1f - (abs(speed) / 13500f).coerceAtMost(0.2f)
}

/**
 * What a finger does to a knob: held, it swells on a loose spring and turns from solid to clear
 * glass; moved fast, it stretches along its way; let go, it goes back. At rest nothing runs. With
 * Reduce motion it stays as it is. An [upright] one goes up and down.
 */
@Stable
internal class KnobMotion(private val scope: CoroutineScope, val upright: Boolean) {
    var still = false
    private val swell = Animatable(0f, 0.001f)
    private val speed = Animatable(0f, 5f)
    private val tracker = VelocityTracker()
    private var way = 0f
    private var swelling: Job? = null

    /** How far it has swollen: past 1 for a moment, as the spring has it. */
    val lift: Float get() = swell.value

    /** How clear it is, 0 to 1. */
    val clear: Float get() = swell.value.coerceIn(0f, 1f)
    val wide: Float get() = if (upright) KnobRules.across(speed.value) else KnobRules.along(speed.value)
    val tall: Float get() = if (upright) KnobRules.along(speed.value) else KnobRules.across(speed.value)

    /** Held, or on its way back. */
    val up: Boolean by derivedStateOf { swell.value != 0f }

    fun hold() {
        if (still) return
        tracker.resetTracking()
        way = 0f
        swelling?.cancel()
        swelling = scope.launch { swell.animateTo(1f, spring(0.6f, 300f, 0.001f)) }
    }

    fun letGo() {
        swelling?.cancel()
        // It ends at rest exactly: only then is the plain knob back.
        swelling = scope.launch { if (still) swell.snapTo(0f) else swell.animateTo(0f, spring(0.8f, 400f, 0.001f)) }
    }

    /** It has gone [dp] further along its line. */
    fun moved(dp: Float) {
        if (still || dp == 0f) return
        way += dp
        tracker.addPosition(SystemClock.uptimeMillis(), Offset(way, 0f))
        val v = tracker.calculateVelocity().x
        scope.launch {
            speed.snapTo(if (v.isFinite()) v else 0f)
            // Until the next move, which takes over from here.
            speed.animateTo(0f, spring(0.7f, 300f, 5f))
        }
    }
}

@Composable
internal fun rememberKnobMotion(upright: Boolean = false): KnobMotion {
    val scope = rememberCoroutineScope()
    val still = LocalMotion.current.still
    val knob = remember(scope, upright) { KnobMotion(scope, upright) }
    SideEffect { knob.still = still }
    return knob
}

/** Swells [knob] while a finger is on this. It takes nothing from the gestures already here. */
internal fun Modifier.holdsKnob(knob: KnobMotion, enabled: Boolean = true): Modifier =
    if (!enabled) this else pointerInput(knob) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            knob.hold()
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val by = change.positionChange()
                    knob.moved((if (knob.upright) by.y else by.x) / density)
                }
            } finally {
                knob.letGo()
            }
        }
    }

/** A knob's size at [rest] and as large as it swells, and how large its track is seen [through] it. */
internal class KnobSize(val rest: DpSize, val full: DpSize, val through: Float = 1f)

/** Where [knob] is, with its middle at [middle], stretched as its speed has it; [share] of its swelling is used. */
private fun Density.knobRect(knob: KnobMotion, sizes: KnobSize, middle: Offset, share: Float): Rect {
    val lift = knob.lift * share
    val w = KnobRules.grown(sizes.rest.width.toPx(), sizes.full.width.toPx(), lift) * knob.wide
    val h = KnobRules.grown(sizes.rest.height.toPx(), sizes.full.height.toPx(), lift) * knob.tall
    return Rect(middle.x - w / 2f, middle.y - h / 2f, middle.x + w / 2f, middle.y + h / 2f)
}

/** Whether a knob can turn to glass here: Android 13 bends what is behind it, and the lighter effects are not picked. */
@Composable
internal fun knobsAreGlass(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !LocalMotion.current.lite

/**
 * A knob on its [track], a modifier that draws the line it goes along over all of the room here.
 * [middle] says where the knob is in that room. At rest it is one solid shape in [color], asked as it is
 * drawn, with no layer at all; under a finger it is glass, and its track shows through it, bent at the rim.
 * Where that can't be drawn ([knobsAreGlass]) it only swells.
 */
@Composable
internal fun BoxScope.KnobOnTrack(knob: KnobMotion, sizes: KnobSize, color: () -> Color, track: Modifier, middle: Density.(Size) -> Offset) {
    if (knobsAreGlass() && knob.up) {
        val line = rememberLayerBackdrop()
        val seen = rememberBackdrop(line) { draw ->
            if (sizes.through == 1f) draw() else scale(1f - (1f - sizes.through) * knob.clear) { draw() }
        }
        Box(
            Modifier.matchParentSize()
                // The line itself isn't under the glass: only what the glass makes of it is.
                .drawWithContent {
                    val r = knobRect(knob, sizes, middle(size), 1f)
                    val hole = Path().apply { addRoundRect(RoundRect(r, CornerRadius(r.minDimension / 2f))) }
                    clipPath(hole, ClipOp.Difference) { this@drawWithContent.drawContent() }
                }
                .layerBackdrop(line).then(track),
        )
        Box(
            Modifier.matchParentSize()
                .layout { measurable, c ->
                    val w = KnobRules.grown(sizes.rest.width.toPx(), sizes.full.width.toPx(), knob.lift).roundToInt().coerceAtLeast(1)
                    val h = KnobRules.grown(sizes.rest.height.toPx(), sizes.full.height.toPx(), knob.lift).roundToInt().coerceAtLeast(1)
                    val p = measurable.measure(Constraints.fixed(w, h))
                    layout(c.maxWidth, c.maxHeight) {
                        val m = middle(Size(c.maxWidth.toFloat(), c.maxHeight.toFloat()))
                        p.place((m.x - w / 2f).roundToInt(), (m.y - h / 2f).roundToInt())
                    }
                }
                .drawBackdrop(
                    backdrop = seen,
                    shape = { CircleShape },
                    effects = {
                        val p = knob.clear
                        blur(8.dp.toPx() * (1f - p))
                        lens(10.dp.toPx() * p, 14.dp.toPx() * p, chromaticAberration = true)
                    },
                    highlight = { Highlight.Ambient.copy(alpha = knob.clear) },
                    shadow = { Shadow(radius = 6.dp, color = Color.Black.copy(alpha = 0.22f)) },
                    innerShadow = { InnerShadow(radius = 4.dp * knob.clear, alpha = knob.clear) },
                    layerBlock = {
                        scaleX = knob.wide
                        scaleY = knob.tall
                    },
                    onDrawSurface = { drawRect(color().let { it.copy(alpha = it.alpha * (1f - knob.clear)) }) },
                ),
        )
    } else {
        Box(Modifier.matchParentSize().then(track))
        // Solid, it needn't get as large to be seen around a finger.
        Box(Modifier.matchParentSize().drawBehind { solidKnob(knobRect(knob, sizes, middle(size), 0.5f), color()) })
    }
}

/** A round-ended knob with its shadow (0 2 8 at .35), which keeps its edge on a pale track. */
private fun DrawScope.solidKnob(at: Rect, fill: Color) {
    if (at.width <= 0f || at.height <= 0f) return
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = fill.toArgb()
        setShadowLayer(4.dp.toPx(), 0f, 2.dp.toPx(), android.graphics.Color.argb(89, 0, 0, 0))
    }
    val r = at.minDimension / 2f
    // Before Android 9 the graphics chip leaves out a shape's shadow: a fine dark edge is there instead.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        val edge = 1.dp.toPx()
        drawRoundRect(
            Color.Black.copy(alpha = 0.24f), Offset(at.left - edge, at.top - edge), Size(at.width + 2f * edge, at.height + 2f * edge), CornerRadius(r + edge),
        )
    }
    drawIntoCanvas { it.nativeCanvas.drawRoundRect(at.left, at.top, at.right, at.bottom, r, r, paint) }
}
