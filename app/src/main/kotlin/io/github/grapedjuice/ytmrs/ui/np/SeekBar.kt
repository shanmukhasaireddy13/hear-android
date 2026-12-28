package io.github.grapedjuice.ytmrs.ui.np

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.SoundInfo
import io.github.grapedjuice.ytmrs.player.SoundOrigin
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.material.rememberSquiggle
import io.github.grapedjuice.ytmrs.ui.material.seekSquiggle
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import io.github.grapedjuice.ytmrs.ui.ColorEase
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.SeekLook
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.GlassSeekBar
import io.github.grapedjuice.ytmrs.ui.glass.GlassSeekKnob
import io.github.grapedjuice.ytmrs.ui.glass.KnobOnTrack
import io.github.grapedjuice.ytmrs.ui.glass.holdsKnob
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.playerGlass
import io.github.grapedjuice.ytmrs.ui.glass.rememberKnobMotion
import io.github.grapedjuice.ytmrs.ui.leftToRight
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.playsElsewhere
import io.github.grapedjuice.ytmrs.ui.uiFont

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

/**
 * The seek bar: the played part is a flat bar, then a round knob and the unplayed track, with the
 * part of it that has loaded a little stronger. Dragging anywhere on it seeks, with a time bubble
 * over the knob, which stays where it was let go until the player is there ([SeekHold]). Under it
 * the elapsed time, what the sound is ("Opus 124 kbps", a tap says more: [openSound]) and the
 * length; a tap on that one shows what is left in its place. While playing and shown it redraws
 * only when the knob has moved a pixel; paused, only as more of the song loads.
 *
 * It is drawn 32 tall but takes touches (and is announced as a slider) over 48. On a song
 * change it keeps the old song's place and times until the title's step of the ladder
 * (200 ms in, [SongSwap]), so the new song's time never shows under the old title; the times
 * then fade over to the new song's. While Next or Previous is held it shows how far that has gone ([jump]).
 */
@Composable
internal fun SeekBar(state: PlayerState, ui: Ui, visible: Boolean, compact: Boolean = false, jump: SongJump? = null) {
    val motion = LocalMotion.current
    val player = ui.player
    val liveDuration = state.durationMs
    // The knob moves while play is wanted (play or pause as the person asked, not a moment of buffering).
    val playing = state.playWhenReady && visible
    var touching by remember { mutableStateOf(false) }
    var seekFrac by remember { mutableFloatStateOf(0f) }
    var frame by remember { mutableLongStateOf(0L) }

    // Which song the bar and times show, and that song's last place and length.
    val swap = remember { SongSwap(state.mediaId) }
    val held = swap.held(state.mediaId)
    val duration = if (held) swap.heldDurationMs else liveDuration.also { swap.heldDurationMs = it }
    val hold = jump?.bar ?: remember { SeekHold() }
    fun position(): Long = if (held) swap.heldPositionMs else hold.shown(player.positionMs()).also { swap.heldPositionMs = it }
    // The elapsed time, as it is shown.
    var pos by remember { mutableLongStateOf(position()) }
    fun seekTo(ms: Long) {
        // A guest who may not control the jam is told so, and nothing moves.
        if (player.takesSeeks) hold.letGo(ms, state.mediaId, SystemClock.elapsedRealtime())
        player.seekTo(ms)
        pos = hold.shown(player.positionMs())
    }
    LaunchedEffect(hold.count, state.mediaId) {
        while (hold.waits(player.positionMs(), state.mediaId, SystemClock.elapsedRealtime())) delay(50)
    }
    val timesAlpha = remember { Animatable(1f) }
    LaunchedEffect(state.mediaId) {
        if (!swap.held(state.mediaId)) {
            timesAlpha.snapTo(1f)
            return@LaunchedEffect
        }
        // The title's step: it starts to change 200 ms in (see [FadeSwapText]).
        delay(motion.fade(SongSwap.STEP_MS).toLong())
        timesAlpha.animateTo(0f, motion.fadeTween(180))
        swap.shownId = state.mediaId
        timesAlpha.animateTo(1f, motion.fadeTween(320))
    }

    var barPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(playing, visible, state.mediaId, state.jumps, held, duration, barPx) {
        frame = player.positionMs()
        // A redraw only when the knob has moved a pixel (the times tick on their own). Nothing when paused.
        val step = if (duration > 0 && barPx > 0) (duration / barPx).coerceIn(16L, 1000L) else 1000L
        while (playing) {
            kotlinx.coroutines.delay(step)
            frame = player.positionMs()
        }
    }
    // What the sound is, for the phone's own player only: a computer or a speaker doesn't say.
    val services = YtmServices.get(LocalContext.current)
    val sounds by services.sound.collectAsState()
    val sound = sounds?.takeIf { state.computer == null && it.videoId == state.mediaId }
    // What stands between the times (Now Playing only) and opens what is known of the sound: without words of its own, just "Sound".
    val away = !compact && state.mediaId != null && playsElsewhere(ui) != null
    val quality = if (compact || (sound == null && !away)) null else sound?.let { qualityWords(it) } ?: stringResource(R.string.set_sound)
    // How much has loaded, looked at once a second until all of it has, or it is paused and no more comes. Read only as the bar is drawn.
    val loaded = remember { mutableLongStateOf(0L) }
    val onPhone = sound?.origin == SoundOrigin.Downloaded
    LaunchedEffect(visible, playing, state.buffering, state.mediaId, state.jumps, held, duration, onPhone) {
        var same = 0
        while (visible && !held && duration > 0) {
            val to = if (onPhone) duration else player.bufferedMs()
            same = if (to == loaded.longValue) same + 1 else 0
            loaded.longValue = to
            if (to >= duration || (!playing && same >= 6)) break
            delay(1000)
        }
    }
    // The elapsed time goes on once a second, while it can be seen.
    LaunchedEffect(state.isPlaying, state.mediaId, state.jumps, held, touching, visible, hold.on, hold.count) {
        pos = position()
        while (visible && state.isPlaying && !touching) {
            delay(1000 - pos % 1000)
            pos = position()
        }
    }
    val touchScale by animateFloatAsState(if (touching) 1.4f else 1f, motion.moveTween(180), label = "seekTouch")
    // The Liquid Glass look has a slim bar, and its own knob on it.
    val glass = LocalSpec.current.style == LookStyle.Glass
    val look = if (glass) GlassSeekBar else SeekLook()
    val knob = if (glass) rememberKnobMotion() else null
    val accent = Ytm.accent

    fun fraction(): Float = when {
        touching -> seekFrac
        duration > 0 -> (position().toFloat() / duration).coerceIn(0f, 1f)
        else -> 0f
    }

    val ready = { if (duration > 0 && !held) (loaded.longValue.toFloat() / duration).coerceIn(0f, 1f) else 0f }

    val label = stringResource(R.string.seek_bar)
    val shownPos = if (touching) (seekFrac * liveDuration).toLong() else pos
    val stateText = stringResource(R.string.seek_state, formatTime(shownPos), formatTime(duration))
    val canSeek = liveDuration > 0 && state.mediaId != null
    // The song runs the way the language does, as the times under it do.
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Not under a sheet, and not while the Lyrics screen has hidden its controls.
    val seen by remember(ui, compact) { derivedStateOf { ui.sheet == Sheet.None && (!compact || ui.lyricsBars.value > 0f) } }
    val bar = if (LocalSpec.current.style == LookStyle.Material) Modifier.seekSquiggle(
        rememberSquiggle(waving = playing && !touching && (compact || !ui.lyricsOpen), runs = state.isPlaying && seen), fraction = ::fraction, loaded = ready, frame = { frame }, touch = { touchScale },
        played = accent, track = Ytm.npTrack, more = Ytm.npText.copy(alpha = 0.24f),
    ) else Modifier.drawWithSeek(
        fraction = ::fraction,
        loaded = ready,
        frame = { frame },
        touch = { touchScale },
        accent = accent,
        knob = PText,
        track = Ytm.npTrack,
        more = Ytm.npText.copy(alpha = 0.24f),
        look = look,
        dot = !glass,
    )
    Column {
        Box(
            Modifier.fillMaxWidth().height(32.dp)
                // Touches and the slider's box: 48 tall, centered on the drawn 32.
                .minTouchTarget()
                .onSizeChanged { barPx = it.width }
                .semantics {
                    contentDescription = label
                    stateDescription = stateText
                    progressBarRangeInfo = ProgressBarRangeInfo(if (duration > 0) (shownPos.toFloat() / duration).coerceIn(0f, 1f) else 0f, 0f..1f)
                    if (canSeek) {
                        setProgress { f ->
                            seekTo((f.coerceIn(0f, 1f) * liveDuration).toLong())
                            true
                        }
                    } else {
                        disabled()
                    }
                }
                .pointerInput(liveDuration, state.mediaId, rtl) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (liveDuration <= 0) return@awaitEachGesture
                        down.consume()
                        try {
                            seekFrac = SeekWay.share(down.position.x, size.width.toFloat(), rtl)
                            touching = true
                            while (true) {
                                val e = awaitPointerEvent()
                                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                                c.consume()
                                if (!c.pressed) break
                                seekFrac = SeekWay.share(c.position.x, size.width.toFloat(), rtl)
                            }
                            seekTo((seekFrac * liveDuration).toLong())
                        } finally {
                            // Another song under the finger ends this without a seek.
                            touching = false
                        }
                    }
                }
                .then(if (knob != null) Modifier.holdsKnob(knob, canSeek) else bar),
        ) {
            if (knob != null) {
                // Its own knob, of glass under a finger, where the drawn one would be.
                KnobOnTrack(knob, GlassSeekKnob, { Color.White }, bar) { room ->
                    frame
                    Offset(SeekWay.knob(fraction(), room.width, seekKnobRadius(look, touchScale) * density, rtl), room.height / 2f)
                }
            }
            if (touching) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val x = (seekFrac * maxWidth.value - 22f).coerceIn(-6f, maxWidth.value - 40f)
                    // 34 over the drawn bar's top, which is 8 below this (48 tall) box's.
                    Text(
                        formatTime((seekFrac * liveDuration).toLong()),
                        color = if (glass) PText else Ytm.onNpText, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.offset(x = x.dp, y = (-26).dp)
                            .then(if (glass) Modifier.playerGlass(Ytm.corners.thumb(9)) else Modifier.clip(Ytm.corners.thumb(9)).background(PText))
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (!compact || visible) {
            // Waiting for the network: a short line between the times, in the dim color (Now Playing only).
            val waiting by ui.player.waitingForNetwork.collectAsState()
            val timeLeft by services.playingPrefs.timeLeft.collectAsState()
            SeekTimes(
                shownPos, duration, timeLeft, onFlip = { services.playingPrefs.setTimeLeft(!timeLeft) },
                quality = quality, onQuality = ui::openSound,
                waiting = !compact && waiting && state.mediaId != null && state.computer == null,
                jump = jump,
                modifier = Modifier.graphicsLayer { alpha = timesAlpha.value },
            )
        }
    }
}

/** The baseline of the elapsed time: the bottom of what is seen of the seek bar. */
internal val TimesBaseline = HorizontalAlignmentLine(::maxOf)

/** Where things are on the seek bar, which starts at its left or, in a language that runs from the right ([rtl]), at its right. */
internal object SeekWay {
    /** How far into the song the place [x] is on a bar [width] wide, 0 to 1. */
    fun share(x: Float, width: Float, rtl: Boolean): Float {
        if (width <= 0f) return 0f
        val s = (x / width).coerceIn(0f, 1f)
        return if (rtl) 1f - s else s
    }

    /** Where the middle of the knob is, [radius] large, for a place [share] of the way into the song. All of it stays on the bar, at both ends too. */
    fun knob(share: Float, width: Float, radius: Float, rtl: Boolean): Float {
        val x = (share * width).coerceIn(minOf(radius, width / 2f), maxOf(width - radius, width / 2f))
        return if (rtl) width - x else x
    }
}

/**
 * Which song the seek bar and its times show: [shownId] follows the playing song one ladder
 * step late, holding the old song's last place and length until then.
 */
internal class SongSwap(initialId: String?) {
    var shownId by mutableStateOf(initialId)
    /** The last place and length read for [shownId]; shown while the next song is held back. */
    var heldPositionMs = 0L
    var heldDurationMs = 0L

    /** Whether [currentId] is not shown yet (the old song's place and times still are). */
    fun held(currentId: String?): Boolean = currentId != shownId

    companion object {
        /** The title's step of the track-change ladder, in ms. */
        const val STEP_MS = 200
    }
}

/**
 * Where the bar was let go. It stays there until the player is near that place, which takes a moment
 * on a speaker, a computer or a jam's host; and no longer than [WAIT_MS] when the player doesn't go
 * there, nor over to another song.
 */
internal class SeekHold {
    private var at by mutableLongStateOf(NONE)
    private var song: String? = null
    private var since = 0L

    /** Counts the places let go at. */
    var count by mutableIntStateOf(0)
        private set

    /** The bar is held at the place let go. */
    val on: Boolean get() = at != NONE

    /** Let go at [positionMs] of the song [songId], at the time [now]. */
    fun letGo(positionMs: Long, songId: String?, now: Long) {
        song = songId
        since = now
        at = positionMs.coerceAtLeast(0)
        count++
    }

    /** The place to show for a player at [positionMs]. */
    fun shown(positionMs: Long): Long = if (on) at else positionMs

    /** Whether it still holds, with the player at [positionMs] of [songId]; done for good once it doesn't. */
    fun waits(positionMs: Long, songId: String?, now: Long): Boolean {
        if (!on) return false
        if (songId == song && now - since < WAIT_MS && abs(positionMs - at) > NEAR_MS) return true
        at = NONE
        return false
    }

    companion object {
        private const val NONE = -1L
        const val NEAR_MS = 1_500L
        const val WAIT_MS = 4_000L
    }
}

/** The seek bar on the Lyrics screen: the same bar and times. */
@Composable
fun CompactSeek(state: PlayerState, ui: Ui) {
    SeekBar(state, ui, visible = ui.lyricsOpen, compact = true)
}

/** What the sound is, in a word or two: "Opus 124 kbps", "FLAC 24-bit". Null when its file doesn't say. */
@Composable
internal fun qualityWords(sound: SoundInfo): String? {
    val much = sound.bitDepth?.let { stringResource(R.string.sound_bits, it) }
        ?: sound.kbps?.let { stringResource(R.string.sound_kbps, it) }
        ?: sound.khz?.let { stringResource(R.string.sound_khz, it) }
    return listOfNotNull(sound.codec, much).joinToString(" ").ifEmpty { null }
}

/** The time at the bar's right: the song's length, or with [left] what is left of it, "-1:04". Nothing while the length isn't known. */
internal fun endTime(elapsedMs: Long, durationMs: Long, left: Boolean): String = when {
    durationMs <= 0 -> ""
    // Whole seconds of both, so that it goes down as the elapsed time goes up.
    left -> leftToRight("-" + formatTime((durationMs / 1000 - elapsedMs / 1000).coerceAtLeast(0) * 1000))
    else -> formatTime(durationMs)
}

/**
 * Elapsed on the left, the song's length on the right or what is [left] of it (a tap flips them), and
 * the [quality] of the sound between them, to tap for more (16 tall, more with large text). While
 * the player [waiting]s for the network, a short line says so in the quality's place; they fade over
 * in 200 ms, and nothing around them moves. While a [jump] goes through the song, how far it has
 * gone is there.
 */
@Composable
private fun SeekTimes(elapsedMs: Long, durationMs: Long, left: Boolean, onFlip: () -> Unit, quality: String?, onQuality: () -> Unit, waiting: Boolean, jump: SongJump?, modifier: Modifier = Modifier) {
    val motion = LocalMotion.current
    val style = TextStyle(fontFamily = uiFont, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    val notice by animateFloatAsState(if (waiting) 1f else 0f, motion.fadeTween(200, ColorEase), label = "waitingNetwork")
    val said by animateFloatAsState(if (quality != null) 1f else 0f, motion.fadeTween(200, ColorEase), label = "quality")
    val going = jump?.on == true
    val badge by animateFloatAsState(if (going) 1f else 0f, motion.fadeTween(if (going) 120 else 200, EaseOut), label = "jump")
    Row(modifier.fillMaxWidth().heightIn(min = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        // Both times have the same room, so what is between them stays in the middle.
        Text(
            formatTime(elapsedMs), color = PDim, style = style,
            modifier = Modifier.layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                layout(p.width, p.height, mapOf(TimesBaseline to p[LastBaseline])) { p.place(0, 0) }
            }.widthIn(min = 48.dp),
        )
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            if (quality != null && notice < 1f) {
                Text(
                    quality, color = pText(0.62f), style = style.copy(fontSize = 11.5.sp), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.tapLine(stringResource(R.string.sound_details), onQuality).widthIn(min = 48.dp).graphicsLayer { alpha = said * (1f - notice) * (1f - badge) },
                )
            }
            if (notice > 0f) {
                Text(
                    stringResource(R.string.waiting_for_network), color = PDim, style = style.copy(fontFeatureSettings = null),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer { alpha = notice * (1f - badge) }.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (jump != null && badge > 0f) JumpBadge(jump.secs, Modifier.graphicsLayer { alpha = badge })
        }
        val flip = if (durationMs > 0) Modifier.tapLine(stringResource(if (left) R.string.show_length else R.string.show_time_left), onFlip) else Modifier
        Text(endTime(elapsedMs, durationMs, left), color = PDim, style = style, textAlign = TextAlign.End, maxLines = 1, modifier = flip.widthIn(min = 48.dp))
    }
}

/** How far a held Next or Previous has gone, "+20 s": 26 tall on the middle of the times, whose row stays as tall as it was. */
@Composable
private fun JumpBadge(secs: Int, modifier: Modifier) {
    val way = if (secs < 0) R.string.jump_back else R.string.jump_ahead
    Text(
        leftToRight(stringResource(way, abs(secs))), color = if (isGlass()) PText else Ytm.accentText, maxLines = 1,
        style = TextStyle(fontFamily = uiFont, fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
        modifier = Modifier.layout { measurable, _ ->
            val p = measurable.measure(Constraints())
            layout(p.width, 0) { p.place(0, -p.height / 2) }
        }.then(modifier)
            .then(if (isGlass()) Modifier.playerGlass(Ytm.corners.button(13)) else Modifier.clip(Ytm.corners.button(13)).background(Ytm.accentSoft))
            .padding(horizontal = 11.dp, vertical = 5.dp).clearAndSetSemantics {},
    )
}

/**
 * Makes a line under the seek bar one to tap. It is drawn where it was, at its size, and takes
 * touches a little above it and down to the buttons below: all the room there is between them.
 */
private fun Modifier.tapLine(label: String, onClick: () -> Unit): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val above = 4.dp.roundToPx()
    layout(p.width, (p.height - above - 10.dp.roundToPx()).coerceAtLeast(0)) { p.place(0, -above) }
}
    .clickable(interactionSource = null, indication = null, onClickLabel = label, role = Role.Button, onClick = onClick)
    .padding(top = 4.dp, bottom = 10.dp)

/** The knob's radius in dp, with the bar [touch] times as thick as at rest: it is a dot 8 wider than the bar is tall and grows by 8 under a finger. */
private fun seekKnobRadius(look: SeekLook, touch: Float): Float =
    (look.height + 8f + ((touch - 1f) / 0.4f * 8f).coerceAtLeast(0f)) / 2f

private fun Modifier.drawWithSeek(
    fraction: () -> Float,
    /** How much of the song has loaded, 0 to 1. */
    loaded: () -> Float,
    /** Read so the bar is drawn again when it changes: the position it was last drawn for. */
    frame: () -> Long,
    touch: () -> Float,
    accent: Color,
    knob: Color,
    track: Color,
    /** Over the [track], where the song has loaded. */
    more: Color,
    look: SeekLook,
    /** Whether the knob is drawn here, too. */
    dot: Boolean = true,
): Modifier = drawBehind {
        frame()
        val f = fraction()
        val dp = density
        // The bar's centerline: the middle of the box (16 into the drawn 32).
        val cy = size.height / 2f
        val w = size.width
        val s = touch()
        val r = seekKnobRadius(look, s) * dp
        val rtl = layoutDirection == LayoutDirection.Rtl
        val x = SeekWay.knob(f, w, r, rtl)
        val barH = look.height * dp * s
        val barTop = cy - barH / 2
        val round = CornerRadius(look.radius * dp * s)
        // The unplayed track from the knob to the end, and on it the part that has loaded.
        clipRect(if (rtl) 0f else x, 0f, if (rtl) x else w, size.height) {
            drawRoundRect(track, Offset(0f, barTop), Size(w, barH), round)
            val to = loaded() * w
            if (to > (if (rtl) w - x else x)) drawRoundRect(more, Offset(if (rtl) w - to else 0f, barTop), Size(to, barH), round)
        }
        // Played part: a flat bar up to the knob.
        if (if (rtl) x < w else x > 0f) {
            clipRect(if (rtl) x else 0f, 0f, if (rtl) w else x, size.height) {
                drawRoundRect(accent, Offset(0f, barTop), Size(w, barH), round)
            }
        }
        if (!dot) return@drawBehind
        // Its shadow (0 2 8 at .35) keeps its edge on a pale bar.
        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = knob.toArgb()
                setShadowLayer(8f * dp / 2f, 0f, 2f * dp, android.graphics.Color.argb(89, 0, 0, 0))
            }
            canvas.nativeCanvas.drawCircle(x, cy, r, paint)
        }
}
