package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.Tempo
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.glass.GlassLineKnob
import io.github.grapedjuice.ytmrs.ui.glass.KnobOnTrack
import io.github.grapedjuice.ytmrs.ui.glass.holdsKnob
import io.github.grapedjuice.ytmrs.ui.glass.rememberKnobMotion
import io.github.grapedjuice.ytmrs.ui.material.MaterialLine
import io.github.grapedjuice.ytmrs.ui.material.MaterialLinePad
import io.github.grapedjuice.ytmrs.ui.material.drawSlider
import io.github.grapedjuice.ytmrs.ui.material.handleThin
import io.github.grapedjuice.ytmrs.ui.material.holdsHandle
import io.github.grapedjuice.ytmrs.ui.material.sliderTrack
import io.github.grapedjuice.ytmrs.ui.settings.Toggle
import kotlin.math.roundToInt

/**
 * A line to drag a knob along, in steps: the app's own, 40 high. A tap puts the knob there;
 * [normal] is where the line's fill starts from (1× for the speed, 0 for the transpose).
 */
@Composable
internal fun LineSlider(
    value: Float, from: Float, to: Float, step: Float, normal: Float, enabled: Boolean,
    label: String, valueText: String, ring: Color, modifier: Modifier = Modifier, onChange: (Float) -> Unit,
) {
    val put by rememberUpdatedState(onChange)
    val accent = Ytm.accent
    val line = Ytm.ov2
    val steps = ((to - from) / step).roundToInt()
    val rtl = rightToLeft()
    val style = LocalSpec.current.style
    val material = style == LookStyle.Material
    val track = if (material) sliderTrack(enabled) else Ytm.chipSelBg
    val room = if (material) MaterialLinePad else 12.dp
    val held = remember { mutableStateOf(false) }
    val thin = if (material) handleThin(held.value) else 1f
    fun at(x: Float, width: Float, pad: Float): Float = from + (Sideways.at(x, width, pad, rtl) * steps).roundToInt() * step
    val knob = if (style == LookStyle.Glass) rememberKnobMotion() else null
    val drawn = Modifier.drawBehind {
        val pad = room.toPx()
        val y = size.height / 2f
        fun x(v: Float) = Sideways.x((v - from) / (to - from), size.width, pad, rtl)
        if (material) return@drawBehind drawSlider(MaterialLine, upright = false, pad, x(value), x(normal), thin, track, accent)
        val h = 6.dp.toPx()
        drawRoundRect(line, Offset(pad, y - h / 2f), Size(size.width - 2f * pad, h), CornerRadius(h / 2f))
        if (value != normal) drawLine(accent, Offset(x(normal), y), Offset(x(value), y), h, StrokeCap.Round)
        if (knob != null) return@drawBehind
        drawCircle(ring, 12.dp.toPx(), Offset(x(value), y))
        drawCircle(accent, 9.5.dp.toPx(), Offset(x(value), y))
    }
    Box(
        modifier.fillMaxWidth().height(if (material) 48.dp else 40.dp).graphicsLayer { alpha = if (enabled) 1f else 0.38f }
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value, from..to, steps - 1)
                setProgress { v ->
                    if (enabled) put(from + ((v - from) / step).roundToInt() * step)
                    enabled
                }
            }
            .pointerInput(enabled, rtl, room) {
                if (!enabled) return@pointerInput
                detectTapGestures { put(at(it.x, size.width.toFloat(), room.toPx())) }
            }
            .pointerInput(enabled, rtl, room) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures { change, _ ->
                    put(at(change.position.x, size.width.toFloat(), room.toPx()))
                    change.consume()
                }
            }
            .then(if (knob != null) Modifier.holdsKnob(knob, enabled) else if (material) Modifier.holdsHandle(held, enabled).then(drawn) else drawn),
    ) {
        if (knob != null) {
            KnobOnTrack(knob, GlassLineKnob, { Color.White }, drawn) { size ->
                Offset(Sideways.x((value - from) / (to - from), size.width, room.toPx(), rtl), size.height / 2f)
            }
        }
    }
}

/** Minus, the value, plus, and the line under them: the speed's, the transpose's and the reverb's control. */
@Composable
internal fun Stepped(
    value: Float, from: Float, to: Float, step: Float, normal: Float, enabled: Boolean,
    label: String, text: String, less: String, more: String, ring: Color, onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0.38f }, verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), modifier = Modifier.weight(1f))
            SmallButton(less, "−", enabled = enabled && value > from + step / 2f) { onChange((value - step).coerceAtLeast(from)) }
            Text(
                text, color = Ytm.text, textAlign = TextAlign.Center,
                style = tight(15.sp, FontWeight.Bold).copy(fontFeatureSettings = "tnum"), modifier = Modifier.widthIn(min = 60.dp).padding(horizontal = 6.dp),
            )
            SmallButton(more, "+", enabled = enabled && value < to - step / 2f) { onChange((value + step).coerceAtMost(to)) }
        }
        LineSlider(value, from, to, step, normal, enabled, label, text, ring, onChange = onChange)
    }
}

/** The speed and the transpose, as Settings and Now Playing's sheet both show them ([ring]: the color they sit on). */
@Composable
internal fun SpeedControls(enabled: Boolean, ring: Color) {
    val prefs = YtmServices.get(LocalContext.current).playbackPrefs
    val speed by prefs.speed.collectAsState()
    val keep by prefs.keepPitch.collectAsState()
    val transpose by prefs.transpose.collectAsState()
    Column(Modifier.padding(horizontal = 14.dp)) {
        Stepped(
            speed, Tempo.MIN_SPEED, Tempo.MAX_SPEED, Tempo.STEP, 1f, enabled,
            stringResource(R.string.speed), Tempo.times(speed), stringResource(R.string.slower), stringResource(R.string.faster), ring,
        ) { prefs.setSpeed(Tempo.snap(it)) }
        Spacer(Modifier.height(6.dp))
        // Fast with the pitch kept, the transpose only goes so low.
        val lowest = Tempo.lowestSemitones(speed, keep).toFloat()
        Stepped(
            transpose.toFloat(), -Tempo.MAX_SEMITONES.toFloat(), Tempo.MAX_SEMITONES.toFloat(), 1f, 0f, enabled,
            stringResource(R.string.transpose), Tempo.semitones(transpose), stringResource(R.string.lower), stringResource(R.string.higher), ring,
        ) { prefs.setTranspose(it.coerceAtLeast(lowest).roundToInt()) }
    }
}

/** Now Playing's menu: the speed, shown while "Speed and effects" is on, for the song that plays. */
@Composable
internal fun SpeedMenuItem(ui: Ui, track: Track) {
    val prefs = YtmServices.get(LocalContext.current).playbackPrefs
    val on by prefs.tempoOn.collectAsState()
    val state by ui.player.state.collectAsState()
    if (!on || state.mediaId != track.id || state.computer != null) return
    val speed by prefs.speed.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    MenuItem(
        Icons.Gauge, stringResource(R.string.speed_and_effects),
        trailing = { Text(Tempo.times(if (jam.active) 1f else speed), color = Ytm.dim, style = tight(14.sp, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum")) },
    ) {
        ui.closeAll()
        ui.openSheet { SpeedSheet(ui) }
    }
}

/** The speed, the transpose and the reverb, from Now Playing's menu. */
@Composable
internal fun SpeedSheet(ui: Ui) {
    val services = YtmServices.get(LocalContext.current)
    val prefs = services.playbackPrefs
    val reverb by services.soundPrefs.reverb.collectAsState()
    val speed by prefs.speed.collectAsState()
    val transpose by prefs.transpose.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    val on by prefs.tempoOn.collectAsState()
    val enabled = on && !jam.active
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.speed_and_effects))
        // Opened for a song's own equalizer while they are off.
        if (!on) Box(Modifier.padding(horizontal = 6.dp)) { Toggle(stringResource(R.string.speed_and_effects), null, false) { prefs.setTempoOn(true) } }
        if (jam.active) {
            Text(stringResource(R.string.speed_jam_note), color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.35.em, modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 10.dp))
        }
        QuickSounds(enabled)
        Column(Modifier.padding(horizontal = 6.dp)) {
            SpeedControls(enabled, ring = Ytm.menu)
            Spacer(Modifier.height(6.dp))
            ReverbControls(enabled, ring = Ytm.menu)
            RememberSong(ui)
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp), horizontalArrangement = Arrangement.End) {
            SheetButton(stringResource(R.string.back_to_normal), filled = false, enabled = enabled && (Tempo.changed(speed, transpose) || reverb > 0)) {
                services.soundMemory.normal()
            }
        }
    }
}
