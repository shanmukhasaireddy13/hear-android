/*
 * Vendored from Kyant0/AndroidLiquidGlass (kmp branch)
 * https://github.com/Kyant0/AndroidLiquidGlass — Copyright 2025 Kyant0, Apache License 2.0
 * app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt
 *
 * Not published as a library — ported straight from the catalog demo app that
 * showcases Kyant0/backdrop, source-only. Package renamed, imports repointed at
 * this app's vendored com.convx.music.ui.component.backdrop, and
 * com.kyant.shapes.Capsule swapped for RoundedCornerShape(percent = 50) (the
 * lens effect only supports CornerBasedShape here — see GlassEffect.kt).
 *
 * Used directly by SearchScreen's Explore/Suggestions/Album pill selector.
 * This app's own FloatingTabBar/FloatingSideBar (selection puck sync between
 * phone bar and tablet sidebar, InteractiveHighlight, GlassEffectConfig-driven,
 * shared-element transitions, search-tab morphing) still handles primary nav —
 * this component is for smaller in-screen segmented pills.
 *
 * From Convx (https://github.com/cosmictaserdev-creator/Convx), changed for Aeri in December 2026.
 * This covers the drop on the selected tab. See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import io.github.grapedjuice.ytmrs.ui.Axis
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.NavTab
import io.github.grapedjuice.ytmrs.ui.Sideways
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.TabSlide
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.axisDrags
import io.github.grapedjuice.ytmrs.ui.blockPointers
import io.github.grapedjuice.ytmrs.ui.navItems
import io.github.grapedjuice.ytmrs.ui.navFit
import io.github.grapedjuice.ytmrs.ui.rightToLeft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The nav in the Liquid Glass look: a glass bar with a clearer drop on the selected tab. On its way to
 * another tab, or under a finger, the drop swells, bends the icons it passes over and trails behind
 * itself, the more the faster it goes. Everything else, what it answers to included, is
 * [io.github.grapedjuice.ytmrs.ui.NavPill]'s. With Reduce motion or fewer effects the drop only slides.
 */
@Composable
internal fun GlassNavPill(selected: Tab, modifier: Modifier, onSelect: (Tab) -> Unit) {
    val theme = Ytm.theme
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val rtl = rightToLeft()
    val pos = remember { Animatable(selected.ordinal.toFloat()) }
    val spring = motion.spring<Float>(380f, 1f, 0.001f)
    LaunchedEffect(selected) {
        if (pos.targetValue != selected.ordinal.toFloat()) pos.animateTo(selected.ordinal.toFloat(), spring)
    }
    val labelWidths = remember { mutableStateListOf(0f, 0f, 0f) }
    val fit = navFit()
    val plain = motion.still || motion.lite
    var held by remember { mutableStateOf(false) }
    val lifted by remember { derivedStateOf { held || pos.isRunning } }
    val swell = remember { Animatable(0f) }
    LaunchedEffect(lifted, plain) {
        if (plain) swell.snapTo(0f) else swell.animateTo(if (lifted) 1f else 0f, motion.spring(if (lifted) 700f else 320f, 1f, 0.001f))
    }
    val drop = remember { NavDrop({ pos.value }, { swell.value }, labelWidths) }
    LaunchedEffect(drop, plain) { if (plain) drop.together() else drop.trail() }
    val longest = with(LocalDensity.current) { labelWidths.max().toDp() }
    // The bar with its icons as it is drawn, for the drop over it to bend.
    val bar = rememberGlassLayer()
    Box(
        modifier.width(fit.width(longest)).height(56.dp)
            .pointerInput(rtl) {
                var p0 = 0f
                val third = (size.width - 8.dp.toPx()) / 3f
                axisDrags(
                    accept = { it == Axis.X },
                    onStart = {
                        held = true
                        p0 = pos.value
                    },
                    onDrag = { _, d ->
                        val p = TabSlide.dragged(p0, d.x, third, rtl)
                        scope.launch { pos.snapTo(p) }
                    },
                    onEnd = { _, v ->
                        held = false
                        val speed = Sideways.along(v.x, rtl) / third
                        val target = TabSlide.landing(pos.value, speed)
                        scope.launch { pos.animateTo(target.toFloat(), spring, speed) }
                        onSelect(navItems[target].tab)
                    },
                )
            }
            .blockPointers(),
    ) {
        Box(
            Modifier.fillMaxSize().glassSource(bar).glass(Ytm.corners.bar(28)) { it.navBg }
                .drawBehind {
                    val r = drop.place(size, this, rtl)
                    val round = CornerRadius(r.height / 2f)
                    drawRoundRect(theme.color { it.navSel }, r.topLeft, r.size, round)
                    drawRoundRect(Color.White.copy(alpha = 0.16f), r.topLeft, r.size, round, style = Stroke(1.dp.toPx()))
                },
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                navItems.forEachIndexed { i, item -> NavTab(i, item, item.tab == selected, pos, labelWidths, fit.label, theme, onSelect) }
            }
        }
        if (bar != null && !plain) {
            // Only while it moves: at rest the bar's own drawing of it is all there is.
            fun s() = swell.value.coerceIn(0f, 1f)
            Box(
                Modifier
                    .layout { m, c ->
                        val r = drop.place(Size(c.maxWidth.toFloat(), c.maxHeight.toFloat()), this, rtl)
                        val p = m.measure(Constraints.fixed(r.width.roundToInt().coerceAtLeast(0), r.height.roundToInt().coerceAtLeast(0)))
                        layout(c.maxWidth, c.maxHeight) { if (swell.value > 0.001f) p.place(r.left.roundToInt(), r.top.roundToInt()) }
                    }
                    .drawBackdrop(
                        backdrop = bar,
                        shape = { CircleShape },
                        effects = { lens(10.dp.toPx() * s(), 14.dp.toPx() * s(), chromaticAberration = true) },
                        highlight = { Highlight.Default.copy(alpha = s()) },
                        shadow = { Shadow(radius = 8.dp, offset = DpOffset(0.dp, 2.dp), color = Color.Black.copy(alpha = 0.16f), alpha = s()) },
                        innerShadow = { InnerShadow(radius = 6.dp, alpha = s()) },
                    ),
            )
        }
    }
}

/** Where the drop on the selected tab is and how it is stretched. What moves asks here while it is placed or drawn. */
private class NavDrop(private val at: () -> Float, private val swell: () -> Float, private val labelWidths: List<Float>) {
    /** Whether the far end has a place of its own right now, [tail]. */
    private var trailing by mutableStateOf(false)
    private var tail by mutableFloatStateOf(0f)

    /** The far end is where the near one is. */
    fun together() {
        trailing = false
    }

    /** Lets the far end follow [at], behind by more the faster that goes. It asks for frames only while the two are apart. */
    suspend fun trail() {
        tail = at()
        trailing = true
        while (true) {
            snapshotFlow { at() }.first { it != tail }
            var last = withFrameNanos { it }
            while (abs(at() - tail) > 0.0005f) {
                val now = withFrameNanos { it }
                val s = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                last = now
                tail += (at() - tail) * (1f - exp(-s * FOLLOW))
            }
            tail = at()
        }
    }

    /** The drop in a bar of [size]: from its place to where its far end still is, taller as it swells and thinner as it is stretched. */
    fun place(size: Size, density: Density, rtl: Boolean): Rect = with(density) {
        val pad = 4.dp.toPx()
        val extra = 54.dp.toPx()
        val head = reach(at(), size.width, pad, extra, rtl)
        val far = if (trailing) reach(tail, size.width, pad, extra, rtl) else head
        val left = minOf(head.start, far.start)
        val right = maxOf(head.endInclusive, far.endInclusive)
        val stretched = (right - left - (head.endInclusive - head.start)).coerceAtLeast(0f)
        val s = swell().coerceIn(0f, 1f)
        val out = 2.dp.toPx() * s
        val high = (size.height - 12.dp.toPx() + 10.dp.toPx() * s - stretched * 0.08f).coerceAtLeast(size.height * 0.7f)
        val top = (size.height - high) / 2f
        Rect(left - out, top, right + out, top + high)
    }

    /** The left and right edge of a drop at [p]: as wide as the icon and the name there, and inside the bar. */
    private fun reach(p: Float, width: Float, pad: Float, extra: Float, rtl: Boolean): ClosedFloatingPointRange<Float> {
        val i0 = floor(p).toInt().coerceIn(0, 2)
        val i1 = (i0 + 1).coerceAtMost(2)
        val f = (p - i0).coerceIn(0f, 1f)
        val w = extra + labelWidths[i0] + (labelWidths[i1] - labelWidths[i0]) * f
        val c = TabSlide.middle(p, width, pad, rtl)
        return (c - w / 2).coerceAtLeast(pad)..(c + w / 2).coerceAtMost(width - pad)
    }
}

/** How fast the drop's far end closes in on it, as a rate a second. */
private const val FOLLOW = 28f
