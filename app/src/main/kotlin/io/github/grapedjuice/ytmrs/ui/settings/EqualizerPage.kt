package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.EqMath
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Choice
import io.github.grapedjuice.ytmrs.ui.ChoiceMenu
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.RememberSong
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.GlassBandKnob
import io.github.grapedjuice.ytmrs.ui.glass.KnobOnTrack
import io.github.grapedjuice.ytmrs.ui.glass.holdsKnob
import io.github.grapedjuice.ytmrs.ui.glass.rememberKnobMotion
import io.github.grapedjuice.ytmrs.ui.material.MaterialBand
import io.github.grapedjuice.ytmrs.ui.material.drawSlider
import io.github.grapedjuice.ytmrs.ui.material.handleThin
import io.github.grapedjuice.ytmrs.ui.material.holdsHandle
import io.github.grapedjuice.ytmrs.ui.material.sliderTrack
import io.github.grapedjuice.ytmrs.ui.tight
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Settings › Equalizer. */
internal val equalizerSection = SettingsSection(
    page = SettingsPage.Equalizer,
    group = R.string.grp_sound,
    icon = Icons.Sliders,
    title = R.string.equalizer,
    detail = { equalizerDetail(it) },
    words = "sound equalizer bands bass mids treble frequency preset headphone model autoeq clipping headphones crossfeed mono one ear earbud balance left right night quiet compressor output speaker bluetooth wired",
) { EqualizerPage(it) }

/** The preset in use, or that it is off. */
@Composable
private fun equalizerDetail(model: AppModel): String {
    val prefs = model.services.playbackPrefs
    val on by prefs.eqOn.collectAsState()
    val gains by prefs.eqGains.collectAsState()
    return if (on) eqPresetName(gains) else stringResource(R.string.off)
}

private fun presetLabel(p: EqMath.Preset): Int = when (p) {
    EqMath.Preset.Flat -> R.string.eq_flat
    EqMath.Preset.BassBoost -> R.string.eq_bass_boost
    EqMath.Preset.TrebleBoost -> R.string.eq_treble_boost
    EqMath.Preset.Vocal -> R.string.eq_vocal
    EqMath.Preset.Rock -> R.string.eq_rock
    EqMath.Preset.Pop -> R.string.eq_pop
    EqMath.Preset.Electronic -> R.string.eq_electronic
    EqMath.Preset.Acoustic -> R.string.eq_acoustic
    EqMath.Preset.Classical -> R.string.eq_classical
    EqMath.Preset.LateNight -> R.string.eq_late_night
}

/** The preset these bands are, by name: a ready-made one, one of one's own, the headphones they were set for, or "Custom". */
@Composable
internal fun eqPresetName(gains: List<Float>): String {
    val sound = YtmServices.get(LocalContext.current).soundPrefs
    val pick by sound.headphones.collectAsState()
    val own by sound.presets.collectAsState()
    EqMath.presetOf(gains.toFloatArray())?.let { return stringResource(presetLabel(it)) }
    own.firstOrNull { it.gains == gains }?.let { return it.name }
    return pick?.takeIf { it.gains == gains }?.name ?: stringResource(R.string.eq_custom)
}

/** A band's gain as a short number: 0, +6, −2.5. */
private fun dbShort(db: Float): String {
    if (db == 0f) return "0"
    val a = abs(db)
    val n = if (a % 1f == 0f) a.toInt().toString() else ((a * 10f).roundToInt() / 10f).toString()
    return (if (db > 0f) "+" else "−") + n
}

/** Settings › Equalizer: on or off, a preset, one for your headphones, the ten bands, Prevent clipping, the night mode, and what goes to each output and ear. */
@Composable
private fun EqualizerPage(model: AppModel) {
    val ui = LocalUi.current
    val prefs = model.services.playbackPrefs
    val on by prefs.eqOn.collectAsState()
    val gains by prefs.eqGains.collectAsState()
    val noClip by prefs.eqNoClip.collectAsState()
    val playing by ui.player.queue.collectAsState()
    val night by model.services.soundPrefs.night.collectAsState()
    Column {
        Group(stringResource(R.string.equalizer)) {
            Toggle(stringResource(R.string.equalizer), stringResource(R.string.equalizer_detail), on) { prefs.setEqOn(it) }
            Divider()
            Box(Modifier.graphicsLayer { alpha = if (on) 1f else 0.38f }) {
                NavRow(Icons.Sliders, stringResource(R.string.eq_preset), eqPresetName(gains)) {
                    if (!on) return@NavRow
                    val presets = EqMath.Preset.entries.map { ui.string(presetLabel(it)) to it.gains.toList() } +
                        model.services.soundPrefs.presets.value.map { it.name to it.gains }
                    val now = presets.indexOfFirst { it.second == gains }
                    ui.openChoice(
                        ChoiceMenu(ui.string(R.string.eq_preset), presets.mapIndexed { i, p -> Choice(p.first, null, i == now) }) {
                            prefs.setEqGains(presets[it].second)
                        },
                    )
                }
            }
            Divider()
            NavRow(Icons.Headphones, stringResource(R.string.headphone_presets), stringResource(R.string.headphone_presets_detail)) {
                ui.go(Route.Settings(SettingsPage.Headphones))
            }
            Divider()
            EqBands(gains, on) { g, save -> prefs.setEqGains(g, save) }
            Row(
                Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, bottom = 12.dp).graphicsLayer { alpha = if (on) 1f else 0.38f },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.eq_bands_detail), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em, modifier = Modifier.weight(1f).padding(end = 10.dp))
                SheetButton(stringResource(R.string.eq_reset), filled = false, enabled = on && gains.any { it != 0f }) {
                    prefs.setEqGains(List(EqMath.COUNT) { 0f })
                }
            }
            Divider()
            Toggle(stringResource(R.string.prevent_clipping), stringResource(R.string.prevent_clipping_detail), noClip, enabled = on) { prefs.setEqNoClip(it) }
            if (playing.current != null) {
                Divider()
                RememberSong(ui)
            }
            Divider()
            Toggle(stringResource(R.string.night), stringResource(R.string.night_detail), night) { model.services.soundPrefs.setNight(it) }
        }
        OutputSounds(model)
        OwnPresets(model)
        HeadphonesGroup(model)
    }
}

private val BAND_LABELS = listOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
private val VALUE_H = 20.dp
private val LABEL_H = 22.dp

/** Room above and below a band's line, for its knob at either end. */
private val BAND_PAD = 10.dp

/**
 * The ten bands, deep bass first: each a line with a knob to drag up or down in half-dB
 * steps, its gain over it and its frequency under it, with the curve they make together drawn
 * behind. A tap puts the knob there; a double tap puts the band back at 0 dB.
 */
@Composable
private fun EqBands(gains: List<Float>, enabled: Boolean, onChange: (List<Float>, save: Boolean) -> Unit) {
    val curve = remember(gains) { EqMath.response(gains.toFloatArray()) }
    val latest by rememberUpdatedState(gains)
    val change by rememberUpdatedState(onChange)
    val accent = Ytm.accent
    val grid = Ytm.line2
    Row(Modifier.fillMaxWidth().height(236.dp).padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 4.dp).graphicsLayer { alpha = if (enabled) 1f else 0.38f }) {
        // The scale: +12 at the top of the lines, 0 in the middle, −12 at the bottom.
        Column(
            Modifier.width(28.dp).fillMaxHeight().padding(top = VALUE_H + BAND_PAD - 7.dp, bottom = LABEL_H + BAND_PAD - 7.dp, end = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End,
        ) {
            for (t in listOf("+12", "0", "−12")) Text(t, color = Ytm.faint, style = tight(10.sp, FontWeight.SemiBold).copy(fontFeatureSettings = "tnum"), maxLines = 1)
        }
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Canvas(Modifier.fillMaxSize()) {
                val top = (VALUE_H + BAND_PAD).toPx()
                val bottom = size.height - (LABEL_H + BAND_PAD).toPx()
                val mid = (top + bottom) / 2f
                val half = (bottom - top) / 2f
                for (y in listOf(top, mid, bottom)) drawLine(grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                // The curve, with each band's frequency over its own column (the first of them is at the right in a language read from there).
                val column = size.width / EqMath.COUNT
                val path = Path()
                val points = 96
                for (k in 0..points) {
                    val x = size.width * k / points
                    val f = EqMath.BANDS[0] * 2f.pow(x / column - 0.5f)
                    val y = mid - curve(f).coerceIn(-13.5f, 13.5f) / EqMath.MAX_DB * half
                    val at = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                    if (k == 0) path.moveTo(at, y) else path.lineTo(at, y)
                }
                drawPath(path, accent.copy(alpha = 0.45f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            Row(Modifier.fillMaxSize()) {
                for (i in 0 until EqMath.COUNT) {
                    Band(i, gains[i], enabled) { db, save ->
                        val next = latest.toMutableList().also { it[i] = db }
                        if (next != latest || save) change(next, save)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.Band(i: Int, db: Float, enabled: Boolean, set: (Float, Boolean) -> Unit) {
    val hz = EqMath.BANDS[i]
    val name = if (hz >= 1000f) stringResource(R.string.eq_band_khz, (hz / 1000f).roundToInt().toString()) else stringResource(R.string.eq_band_hz, BAND_LABELS[i])
    val value = if (db == 0f) stringResource(R.string.eq_zero_db) else stringResource(R.string.eq_db, dbShort(db))
    val put by rememberUpdatedState(set)
    val accent = Ytm.accent
    val line = Ytm.ov2
    val ring = Ytm.surface
    val style = LocalSpec.current.style
    val knob = if (style == LookStyle.Glass) rememberKnobMotion(upright = true) else null
    val material = style == LookStyle.Material
    val held = remember { mutableStateOf(false) }
    val thin = if (material) handleThin(held.value) else 1f
    val track = if (material) sliderTrack(enabled) else Ytm.chipSelBg
    // Where the knob is on a line [height] tall.
    fun Density.knobAt(height: Float): Float = height / 2f - db / EqMath.MAX_DB * (height / 2f - BAND_PAD.toPx())
    val drawn = Modifier.drawBehind {
        val pad = BAND_PAD.toPx()
        val x = size.width / 2f
        val mid = size.height / 2f
        val y = knobAt(size.height)
        if (material) return@drawBehind drawSlider(MaterialBand, upright = true, pad, y, mid, thin, track, accent)
        drawLine(line, Offset(x, pad), Offset(x, size.height - pad), 4.dp.toPx(), StrokeCap.Round)
        if (db != 0f) drawLine(accent, Offset(x, mid), Offset(x, y), 4.dp.toPx(), StrokeCap.Round)
        if (knob != null) return@drawBehind
        drawCircle(ring, 9.5.dp.toPx(), Offset(x, y))
        drawCircle(accent, 7.5.dp.toPx(), Offset(x, y))
    }
    Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(VALUE_H), contentAlignment = Alignment.Center) {
            Text(dbShort(db), color = if (db != 0f) Ytm.text else Ytm.faint, style = tight(10.5.sp, FontWeight.Bold).copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
        }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .semantics {
                    contentDescription = name
                    stateDescription = value
                    progressBarRangeInfo = ProgressBarRangeInfo(db, -EqMath.MAX_DB..EqMath.MAX_DB, 47)
                    setProgress { v ->
                        if (enabled) put(EqMath.snap(v), true)
                        enabled
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onDoubleTap = { put(0f, true) },
                        onTap = { put(bandAt(it.y, size.height.toFloat(), BAND_PAD.toPx()), true) },
                    )
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    // A drag up or down is the band's from its start, so the page under it stays put.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var dragging = false
                        var last = 0f
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            if (!dragging && abs(change.position.y - down.position.y) > viewConfiguration.touchSlop / 2f) dragging = true
                            if (dragging) {
                                last = bandAt(change.position.y, size.height.toFloat(), BAND_PAD.toPx())
                                put(last, false)
                                change.consume()
                            }
                        }
                        // Saved once the finger lets go.
                        if (dragging) put(last, true)
                    }
                }
                .then(if (knob != null) Modifier.holdsKnob(knob, enabled) else if (material) Modifier.holdsHandle(held, enabled).then(drawn) else drawn),
        ) {
            if (knob != null) KnobOnTrack(knob, GlassBandKnob, { Color.White }, drawn) { room -> Offset(room.width / 2f, knobAt(room.height)) }
        }
        Box(Modifier.height(LABEL_H), contentAlignment = Alignment.Center) {
            Text(BAND_LABELS[i], color = Ytm.dim, style = tight(10.5.sp, FontWeight.SemiBold), maxLines = 1, softWrap = false)
        }
    }
}

/** The gain at [y] of a band [height] tall: +12 at the top of its line, −12 at the bottom, in half-dB steps. */
private fun bandAt(y: Float, height: Float, pad: Float): Float {
    val t = ((y - pad) / (height - 2f * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
    return EqMath.snap(EqMath.MAX_DB - 2f * EqMath.MAX_DB * t)
}
