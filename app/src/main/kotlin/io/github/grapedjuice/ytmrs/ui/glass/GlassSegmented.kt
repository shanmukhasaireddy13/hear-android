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
 * This covers the second row of words which the thumb shows. See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Sideways
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.rightToLeft
import io.github.grapedjuice.ytmrs.ui.tight
import kotlin.math.roundToInt

/** Where the thumb of a segmented control is, as plain numbers. */
internal object SegmentRules {
    /** How wide one of [count] equal segments is, in a control [width] wide with a rim of [pad] and [gap] between them. */
    fun wide(count: Int, width: Float, pad: Float, gap: Float): Float = ((width - 2f * pad - gap * (count - 1)) / count).coerceAtLeast(0f)

    /** The middle of the thumb at [place], 0 under the first segment and [count] - 1 under the last. */
    fun middle(place: Float, count: Int, width: Float, pad: Float, gap: Float, rtl: Boolean): Float {
        val one = wide(count, width, pad, gap)
        return Sideways.x((one / 2f + place * (one + gap)) / (width - 2f * pad).coerceAtLeast(1f), width, pad, rtl)
    }
}

private val Pad = 4.dp
private val Gap = 4.dp
private val Tall = 38.dp

/**
 * A choice of a few in the Liquid Glass look, as big as the design's: one thumb slides to the chosen
 * segment. It is solid under its word, so that this always reads; on its way and under a finger it
 * swells, and what it slides over bends at its rim.
 */
@Composable
internal fun GlassSegmented(labels: List<String>, selected: Int, disabled: Set<Int> = emptySet(), onPick: (Int) -> Unit) {
    val motion = LocalMotion.current
    val rtl = rightToLeft()
    val knob = rememberKnobMotion()
    val place = remember { Animatable(selected.toFloat()) }
    val slide = motion.spring(420f, 0.86f, 0.001f)
    LaunchedEffect(selected) {
        if (place.value == selected.toFloat()) return@LaunchedEffect
        knob.hold()
        try {
            place.animateTo(selected.toFloat(), slide)
        } finally {
            knob.letGo()
        }
    }
    val shape = Ytm.corners.button(19)
    val thumb = Ytm.chipSelBg
    val onThumb = Ytm.chipSelFg
    val count = labels.size.coerceAtLeast(1)
    Box(Modifier.fillMaxWidth().background(Ytm.surface2, Ytm.corners.button(23)).holdsKnob(knob)) {
        Row(Modifier.fillMaxWidth().padding(Pad), horizontalArrangement = Arrangement.spacedBy(Gap)) {
            labels.forEachIndexed { i, l ->
                val press = Modifier.selectable(selected = i == selected, enabled = i !in disabled, interactionSource = null, indication = null, role = Role.RadioButton) { onPick(i) }
                Label(l, Ytm.dim, press.alpha(if (i in disabled) 0.38f else 1f))
            }
        }
        // The same words in the color they have on the thumb: seen only where that is.
        val words: @Composable RowScope.() -> Unit = { for (l in labels) Label(l, onThumb, Modifier) }
        if (knobsAreGlass() && knob.up) {
            val layer = rememberLayerBackdrop()
            Row(
                Modifier.matchParentSize().clearAndSetSemantics {}.alpha(0f).layerBackdrop(layer).padding(Pad),
                horizontalArrangement = Arrangement.spacedBy(Gap), content = words,
            )
            Box(
                Modifier.matchParentSize()
                    .layout { measurable, c ->
                        val one = SegmentRules.wide(count, c.maxWidth.toFloat(), Pad.toPx(), Gap.toPx())
                        // The size it swells by is the same for a wide thumb as for a narrow one.
                        val more = 8.dp.toPx() * knob.lift
                        val w = (one + more).roundToInt().coerceAtLeast(1)
                        val h = (Tall.toPx() + more).roundToInt().coerceAtLeast(1)
                        val p = measurable.measure(Constraints.fixed(w, h))
                        layout(c.maxWidth, c.maxHeight) {
                            val x = SegmentRules.middle(place.value, count, c.maxWidth.toFloat(), Pad.toPx(), Gap.toPx(), rtl)
                            p.place((x - w / 2f).roundToInt(), ((c.maxHeight - h) / 2f).roundToInt())
                        }
                    }
                    .drawBackdrop(
                        backdrop = layer,
                        shape = { shape },
                        effects = { lens(8.dp.toPx() * knob.clear, 12.dp.toPx() * knob.clear) },
                        highlight = { Highlight.Default.copy(alpha = knob.clear) },
                        shadow = { Shadow(radius = 8.dp, color = Color.Black.copy(alpha = 0.16f * knob.clear)) },
                        innerShadow = { InnerShadow(radius = 4.dp * knob.clear, alpha = knob.clear) },
                        onDrawBackdrop = { draw ->
                            drawRect(thumb)
                            draw()
                        },
                    ),
            )
        } else {
            Row(
                Modifier.matchParentSize().clearAndSetSemantics {}
                    .drawWithContent {
                        val one = SegmentRules.wide(count, size.width, Pad.toPx(), Gap.toPx())
                        val x = SegmentRules.middle(place.value, count, size.width, Pad.toPx(), Gap.toPx(), rtl)
                        val at = Size(one, Tall.toPx())
                        val outline = shape.createOutline(at, layoutDirection, this)
                        val path = Path().apply { addOutline(outline) }
                        path.translate(Offset(x - one / 2f, (size.height - at.height) / 2f))
                        clipPath(path) {
                            drawRect(thumb)
                            this@drawWithContent.drawContent()
                        }
                    }
                    .padding(Pad),
                horizontalArrangement = Arrangement.spacedBy(Gap), content = words,
            )
        }
    }
}

@Composable
private fun RowScope.Label(text: String, color: Color, modifier: Modifier) {
    Box(Modifier.weight(1f).height(Tall).then(modifier), contentAlignment = Alignment.Center) {
        Text(text, color = color, style = tight(13.sp, FontWeight.SemiBold), maxLines = 1)
    }
}
