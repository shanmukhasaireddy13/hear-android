package io.github.grapedjuice.ytmrs.ui.np

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import kotlinx.coroutines.delay

/** How far each jump goes, in seconds. */
internal const val JUMP_SECS = 10

/** While held, another one this often. */
private const val JUMP_EVERY_MS = 450L

/** The last place a jump goes to is this long before the song's end, so letting go there doesn't skip the song. */
private const val BEFORE_END_MS = 1_000L

/** Where a jump from [at] goes in a song [durationMs] long, ahead or back by [dir]; null when there is nowhere left to go. */
internal fun jumpFrom(at: Long, dir: Int, durationMs: Long): Long? {
    if (durationMs <= 0) return null
    val last = (durationMs - BEFORE_END_MS).coerceAtLeast(0)
    val there = if (dir > 0) at >= last else at <= 0
    if (there) return null
    return (at + dir * JUMP_SECS * 1000L).coerceIn(0, last)
}

/** Seeks here do something: not those of a jam's guest who may not control it, who is told so. */
internal val PlayerController.takesSeeks: Boolean get() = jam.state.value.let { !it.guest || it.control }

/**
 * Next or Previous held down: it goes through the song 10 seconds at a time until it is let go. The
 * seek bar shows the place it has got to ([bar]) and how far it has gone ([secs]).
 */
@Stable
internal class SongJump(private val player: PlayerController) {
    val bar = SeekHold()

    /** The button held: 1 for Next, -1 for Previous, 0 for none. */
    var held by mutableIntStateOf(0)
        private set

    /** It is going through the song. */
    var on by mutableStateOf(false)
        private set

    /** How far it has gone in all, back when negative. Kept once it is let go, while the badge fades. */
    var secs by mutableIntStateOf(0)
        private set

    fun hold(dir: Int) {
        held = dir
    }

    fun letGo() {
        held = 0
    }

    /** One jump, for a screen reader's long press: nothing is held down then. */
    fun once(dir: Int, state: PlayerState) {
        if (!player.takesSeeks) return refused()
        val to = jumpFrom(player.positionMs(), dir, state.durationMs) ?: return
        bar.letGo(to, state.mediaId, SystemClock.elapsedRealtime())
        player.seekTo(to)
    }

    /** Asks for the place it is at, which the jam answers with why not. */
    private fun refused() = player.seekTo(player.positionMs())

    /** Jumps by [dir] until this is cancelled, the song ends or another one plays. */
    suspend fun go(dir: Int, state: () -> PlayerState) {
        if (!player.takesSeeks) return refused()
        val song = state().mediaId
        // Everyone in a jam hears its host seek, so a guest asks for it once: where the button is let go.
        val guest = player.jam.state.value.guest
        var at = player.positionMs()
        var n = 0
        try {
            while (state().mediaId == song) {
                at = jumpFrom(at, dir, state().durationMs) ?: break
                n++
                secs = n * dir * JUMP_SECS
                on = true
                bar.letGo(at, song, SystemClock.elapsedRealtime())
                if (!guest) player.seekTo(at)
                delay(JUMP_EVERY_MS)
            }
            // At the song's end or start: the badge stays until the button is let go.
            while (state().mediaId == song) {
                if (guest) bar.letGo(at, song, SystemClock.elapsedRealtime())
                delay(JUMP_EVERY_MS)
            }
        } finally {
            on = false
            if (guest && n > 0 && state().mediaId == song) {
                bar.letGo(at, song, SystemClock.elapsedRealtime())
                player.seekTo(at)
            }
        }
    }
}

/** The [SongJump] of Now Playing's buttons, going while one is held. */
@Composable
internal fun rememberSongJump(player: PlayerController, state: PlayerState): SongJump {
    val now by rememberUpdatedState(state)
    val jump = remember(player) { SongJump(player) }
    LaunchedEffect(jump, jump.held) {
        val dir = jump.held
        if (dir != 0) jump.go(dir) { now }
    }
    return jump
}
