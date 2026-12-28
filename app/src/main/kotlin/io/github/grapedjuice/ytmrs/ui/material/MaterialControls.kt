package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.tight
import kotlin.math.roundToInt

/** Material's own switch, radio button or checkbox, [on] or not. With Reduce motion it is a new one each time, so nothing in it slides. */
@Composable
private fun Still(on: Boolean, content: @Composable () -> Unit) {
    key(if (LocalMotion.current.still) on else null) { content() }
}

/** Material's switch, with a check or a cross on its thumb, in the room the design's has. */
@Composable
internal fun MaterialSwitch(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(width = 60.dp, height = 48.dp)
            // The press shows around the thumb, which Material's switch does itself.
            .clickable(press, indication = null, role = Role.Switch, onClickLabel = label) { onChange(!on) }
            .semantics {
                contentDescription = label
                toggleableState = ToggleableState(on)
            },
        contentAlignment = Alignment.Center,
    ) {
        Still(on) {
            Switch(
                checked = on, onCheckedChange = null, interactionSource = press,
                thumbContent = { Icon(if (on) Icons.Check else Icons.Close, contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) },
            )
        }
    }
}

/** A radio button to look at: its row takes the touch and says what it is. */
@Composable
internal fun MaterialRadioMark(on: Boolean, enabled: Boolean) {
    Still(on) { RadioButton(selected = on, onClick = null, enabled = enabled) }
}

/** The same for a checkbox, in a box [size] large. */
@Composable
internal fun MaterialCheckMark(on: Boolean, size: Dp = 24.dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Still(on) { Checkbox(checked = on, onCheckedChange = null) }
    }
}

/** A row to tick: a checkbox and its words. */
@Composable
internal fun MaterialCheckRow(label: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(on, role = Role.Checkbox) { onClick() }.padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaterialCheckMark(on)
        Spacer(Modifier.width(16.dp))
        Text(label, color = Ytm.text, style = tight(16.sp, FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** A choice of a few: connected buttons, the chosen one a pill in the accent. A pressed one gets squarer. */
@Composable
internal fun MaterialSegmented(labels: List<String>, selected: Int, disabled: Set<Int> = emptySet(), onPick: (Int) -> Unit) {
    val motion = LocalMotion.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        labels.forEachIndexed { i, l ->
            val on = i == selected
            val press = remember { MutableInteractionSource() }
            val down by press.collectIsPressedAsState()
            val inner by animateFloatAsState(if (on) 20f else if (down) 4f else 8f, motion.moveTween(180), label = "segment")
            val back by animateColorAsState(if (on) Ytm.accent else Ytm.surface2, motion.fadeTween(180), label = "segmentBack")
            Box(
                // Drawn 40 high, 48 to touch.
                Modifier.weight(1f).height(48.dp)
                    .selectable(selected = on, enabled = i !in disabled, interactionSource = press, indication = null, role = Role.RadioButton) { onPick(i) }
                    .alpha(if (i in disabled) 0.38f else 1f),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.fillMaxWidth().height(40.dp).clip(connected(i, labels.size, inner.dp)).background(back).indication(press, LocalIndication.current),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(l, color = if (on) Ytm.onAccent else Ytm.dim, style = tight(13.sp, FontWeight.SemiBold), maxLines = 1)
                }
            }
        }
    }
}

/** What a text field stands in: an outline, thicker and in the accent while one types in it. A field that draws this as its own decoration says that by [typing]: it can't be seen from in there. */
@Composable
internal fun Modifier.materialField(typing: Boolean? = null): Modifier {
    var inside by remember { mutableStateOf(false) }
    val focused = typing ?: inside
    return onFocusChanged { inside = it.hasFocus }.heightIn(min = 56.dp)
        .border(if (focused) 2.dp else 1.dp, if (focused) Ytm.accent else Ytm.faint, Ytm.corners.button(4))
        .padding(horizontal = 16.dp)
}

// Groups of rows

/** How far apart a group's rows are, and how round they are where they meet. */
private val GAP = 2.dp
private val INNER = 4.dp

/** The parts, from and to, that gaps [gap] tall at [cuts] leave of a box [height] tall. */
internal fun groupParts(height: Float, cuts: List<Float>, gap: Float): List<Pair<Float, Float>> {
    var from = 0f
    return buildList {
        for (cut in cuts.sorted()) {
            if (cut > from) add(from to minOf(cut, height))
            from = maxOf(from, cut + gap)
        }
        if (height > from) add(from to height)
    }
}

/** Where a gap between two rows is. Told again each time it is placed, also when that is the same object. */
@Stable
internal class GroupGap {
    var at by mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy())
}

/** The gaps in a group's box, wherever in it they are. */
@Stable
internal class GroupGaps {
    val all = mutableStateListOf<GroupGap>()
    var box: LayoutCoordinates? = null

    /** From the box's top to each of them. */
    fun tops(): List<Float> {
        val box = box?.takeIf { it.isAttached } ?: return emptyList()
        return all.mapNotNull { gap -> gap.at?.takeIf { it.isAttached }?.let { box.localPositionOf(it, Offset.Zero).y } }
    }
}

/** The gaps of the group around this; null outside of one. */
internal val LocalGroupGaps = staticCompositionLocalOf<GroupGaps?> { null }

/** The box of a group: each row is a container of its own, with a gap where a [MaterialGap] is, so the page shows between them. */
@Composable
internal fun MaterialPanel(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val gaps = remember { GroupGaps() }
    val shape = Ytm.corners.panel(24)
    val fill = Ytm.surface
    CompositionLocalProvider(LocalGroupGaps provides gaps) {
        Column(
            modifier.fillMaxWidth().onPlaced { gaps.box = it }
                .drawWithContent { drawParts(groupParts(size.height, gaps.tops(), GAP.toPx()), shape.topStart.toPx(size, this), fill) },
            content = content,
        )
    }
}

/** The gap between two rows of a [MaterialPanel], whose [gaps] these are. */
@Composable
internal fun MaterialGap(gaps: GroupGaps) {
    val gap = remember(gaps) { GroupGap() }
    DisposableEffect(gaps, gap) {
        gaps.all += gap
        onDispose { gaps.all -= gap }
    }
    Spacer(Modifier.fillMaxWidth().height(GAP).onPlaced { gap.at = it })
}

/** The same box for rows that are all [row] tall. The gaps stand still while rows are dragged past them. */
@Composable
internal fun Modifier.materialRows(row: Dp): Modifier {
    val shape = Ytm.corners.panel(24)
    val fill = Ytm.surface
    return drawWithContent {
        val tall = row.toPx()
        val gap = GAP.toPx()
        val cuts = (1 until (size.height / tall).roundToInt()).map { it * tall - gap / 2f }
        drawParts(groupParts(size.height, cuts, gap), shape.topStart.toPx(size, this), fill)
    }
}

/** What is here, on [fill] and cut to [parts]: [outer] round at the first one's top and the last one's bottom. */
private fun ContentDrawScope.drawParts(parts: List<Pair<Float, Float>>, outer: Float, fill: Color) {
    val inner = minOf(INNER.toPx(), outer)
    val path = Path()
    parts.forEachIndexed { i, (from, to) ->
        val top = CornerRadius(if (i == 0) outer else inner)
        val bottom = CornerRadius(if (i == parts.lastIndex) outer else inner)
        path.addRoundRect(RoundRect(Rect(0f, from, size.width, to), top, top, bottom, bottom))
    }
    clipPath(path) {
        drawRect(fill)
        this@drawParts.drawContent()
    }
}

// Sliders

/** A slider's sizes: how [thick] its line is, how [tall] its handle is across the line, the [gap] between the two, and the [dot] at an open end. */
internal class SliderLook(val thick: Dp, val tall: Dp, val gap: Dp, val dot: Dp)

/** Volume, speed, reverb and the like. */
internal val MaterialLine = SliderLook(thick = 16.dp, tall = 40.dp, gap = 6.dp, dot = 4.dp)

/** An equalizer band, in its narrow column. */
internal val MaterialBand = SliderLook(thick = 8.dp, tall = 20.dp, gap = 4.dp, dot = 2.dp)

/** How thick a handle is at rest; half of it under a finger. */
private val HANDLE = 4.dp

/** From a line's end to the middle of the handle when it is there. */
internal val MaterialLinePad = HANDLE / 2

/** A piece of a slider's line, [lit] when it is between where the fill starts and the handle. */
internal data class LinePart(val from: Float, val to: Float, val lit: Boolean)

/**
 * The pieces of a line from 0 to [length], with the handle at [handle] and the fill starting at
 * [origin]. They keep [room] from the handle's middle, and [notch] from an [origin] between the ends.
 */
internal fun lineParts(length: Float, handle: Float, origin: Float, room: Float, notch: Float): List<LinePart> {
    val apart = if (origin <= 0f || origin >= length) 0f else notch
    return listOf(
        LinePart(0f, minOf(origin - apart, handle - room), lit = false),
        if (handle > origin) LinePart(origin + apart, handle - room, lit = true) else LinePart(handle + room, origin - apart, lit = true),
        LinePart(maxOf(origin + apart, handle + room), length, lit = false),
    ).filter { it.to > it.from }
}

/**
 * Material's slider: a thick line in two colors with a gap on both sides of an upright bar, the
 * handle. The handle goes from [pad] to as far from the other end, and is at [handle]; the fill
 * starts at [origin]. An [upright] one goes up and down. [thin] is 1 at rest and 0.5 held. In px.
 */
internal fun DrawScope.drawSlider(look: SliderLook, upright: Boolean, pad: Float, handle: Float, origin: Float, thin: Float, track: Color, lit: Color) {
    val half = HANDLE.toPx() / 2f
    val thick = look.thick.toPx()
    // The line is as long as the handle's way, with room for half of the handle at both ends.
    val start = pad - half
    val length = (if (upright) size.height else size.width) - 2f * start
    if (length <= 0f) return
    val middle = (if (upright) size.width else size.height) / 2f
    val from = (origin - start).let { if (it <= half + 0.5f) 0f else if (it >= length - half - 0.5f) length else it }
    fun box(a: Float, b: Float, wide: Float): Rect =
        if (upright) Rect(middle - wide / 2f, start + a, middle + wide / 2f, start + b) else Rect(start + a, middle - wide / 2f, start + b, middle + wide / 2f)
    val round = CornerRadius(thick / 2f)
    val square = CornerRadius(2.dp.toPx())
    val path = Path()
    for (part in lineParts(length, handle - start, from, half * thin + look.gap.toPx(), 1.dp.toPx())) {
        val first = if (part.from <= 0f) round else square
        val last = if (part.to >= length) round else square
        path.rewind()
        path.addRoundRect(
            if (upright) RoundRect(box(part.from, part.to, thick), first, first, last, last) else RoundRect(box(part.from, part.to, thick), first, last, last, first),
        )
        drawPath(path, if (part.lit) lit else track)
        // A dot where the line ends without being filled, as long as there is room for it.
        if (part.lit || part.to - part.from < thick) continue
        for (end in listOfNotNull((thick / 2f).takeIf { part.from <= 0f }, (length - thick / 2f).takeIf { part.to >= length })) {
            drawCircle(lit, look.dot.toPx() / 2f, box(end, end, 0f).center)
        }
    }
    val at = box(handle - start - half * thin, handle - start + half * thin, look.tall.toPx())
    drawRoundRect(lit, Offset(at.left, at.top), Size(at.width, at.height), CornerRadius(half * thin))
}

/** How strong the line of a slider that is off is before all of the slider is drawn at [SLIDER_OFF]: Material's 12% in the end. */
internal const val OFF_TRACK = 0.32f

/** How strong a slider that is off is. */
internal const val SLIDER_OFF = 0.38f

/** The color of a slider's line. Off and on a light page the usual one would be as pale as the box it is on. */
@Composable
internal fun sliderTrack(enabled: Boolean): Color = if (enabled || !Ytm.light) Ytm.chipSelBg else Ytm.text.copy(alpha = OFF_TRACK)

/** Whether a finger is on this, told to [held]. It takes nothing from the gestures already here. */
internal fun Modifier.holdsHandle(held: MutableState<Boolean>, enabled: Boolean): Modifier =
    if (!enabled) this else pointerInput(held) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            held.value = true
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                }
            } finally {
                held.value = false
            }
        }
    }

/** How thin the handle is while [held]: see [drawSlider]. */
@Composable
internal fun handleThin(held: Boolean): Float {
    val thin by animateFloatAsState(if (held) 0.5f else 1f, LocalMotion.current.moveTween(120), label = "handle")
    return thin
}
