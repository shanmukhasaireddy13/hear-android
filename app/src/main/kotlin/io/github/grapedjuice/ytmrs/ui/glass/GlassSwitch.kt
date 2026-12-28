/*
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
 * From Convx (https://github.com/cosmictaserdev-creator/Convx), changed for Aeri in December 2026.
 * This covers the track seen through the thumb and dragging it over. See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.Sideways
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.rightToLeft

/** The thumb: 33 x 27 in the 51 x 31 track, 2 from its edge, so it has 14 to go. */
private val Thumb = KnobSize(rest = DpSize(33.dp, 27.dp), full = DpSize(50.dp, 38.dp), through = 0.75f)
private val Way = 14.dp

/** The least contrast a white thumb has with the track of a switch that is on. */
internal const val THUMB_LEAST = 1.6

/** The thumb's color on a track in [accent]: white, or dark where the accent is so pale that white would be lost on it. */
internal fun thumbOn(accent: Color): Color = if (Palette.contrast(accent, Color.White) < THUMB_LEAST) Palette.onColor(accent) else Color.White

/**
 * The on/off switch of the Liquid Glass look, as big as the design's: a wide white thumb that turns
 * to glass and swells while a finger is on it or as it slides, and is dark on a very pale accent
 * ([thumbOn]). It can be dragged over, too.
 */
@Composable
internal fun GlassSwitch(on: Boolean, label: String, onChange: (Boolean) -> Unit) {
    val motion = LocalMotion.current
    val rtl = rightToLeft()
    val way = with(LocalDensity.current) { Way.toPx() }
    val knob = rememberKnobMotion()
    val at = remember { Animatable(if (on) 1f else 0f) }
    // Where a finger has it, while one does.
    var dragged by remember { mutableStateOf(false) }
    var dragAt by remember { mutableFloatStateOf(0f) }
    val onNow by rememberUpdatedState(on)
    val change by rememberUpdatedState(onChange)
    val slide = motion.spring(520f, 1f, 0.001f)
    LaunchedEffect(on) {
        val to = if (on) 1f else 0f
        if (at.value == to) return@LaunchedEffect
        // Also when something else than a finger on it turned it over: the row it is in, say.
        knob.hold()
        try {
            at.animateTo(to, slide)
        } finally {
            knob.letGo()
        }
    }
    val offColor = Ytm.ov2
    val onColor = Ytm.accent
    val onThumb = thumbOn(Ytm.theme.to.accent)
    fun place(): Float = if (dragged) dragAt else at.value
    Box(
        Modifier.size(width = 60.dp, height = 48.dp)
            .holdsKnob(knob)
            .clickable(interactionSource = null, indication = null, role = Role.Switch, onClickLabel = label) { onChange(!on) }
            .semantics {
                contentDescription = label
                toggleableState = ToggleableState(on)
            }
            .draggable(
                rememberDraggableState { dx -> dragAt = (dragAt + Sideways.along(dx, rtl) / way).coerceIn(0f, 1f) },
                Orientation.Horizontal,
                onDragStarted = {
                    dragAt = at.value
                    dragged = true
                },
                onDragStopped = {
                    val to = dragAt >= 0.5f
                    at.snapTo(dragAt)
                    dragged = false
                    if (to != onNow) change(to)
                    at.animateTo(if (to) 1f else 0f, slide)
                    // One that can't be turned over now goes back.
                    if (onNow != to) at.animateTo(if (onNow) 1f else 0f, slide)
                },
            ),
    ) {
        KnobOnTrack(
            knob, Thumb, { lerp(Color.White, onThumb, place()) },
            track = Modifier.drawBehind {
                val track = Size(51.dp.toPx(), 31.dp.toPx())
                val corner = Offset((size.width - track.width) / 2f, (size.height - track.height) / 2f)
                drawRoundRect(lerp(offColor, onColor, place()), corner, track, CornerRadius(track.height / 2f))
            },
        ) { room -> Offset(room.width / 2f + Sideways.along(place() - 0.5f, rtl) * Way.toPx(), room.height / 2f) }
    }
}
