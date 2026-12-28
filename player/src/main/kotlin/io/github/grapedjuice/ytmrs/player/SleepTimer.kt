package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The sleep timer's setting. */
sealed interface Sleep {
    data object Off : Sleep
    /** Pauses [minutes] after it was set, at [endsAtMs] on the timer's clock. */
    data class After(val minutes: Int, val endsAtMs: Long) : Sleep
    /** Pauses when the playing song ends. */
    data object EndOfSong : Sleep
}

/** What the sleep timer acts on: the playback service's player. */
interface SleepTarget {
    /** Music plays, or would but for a moment's wait. */
    val playing: Boolean
    fun pause()
    /** Pause when the current song ends instead of going on to the next one. */
    fun pauseAtEndOfSong(on: Boolean)
    /** Turn the music down to nothing over [ms]; it is paused then. */
    fun fade(ms: Long)
    /** It is not to be paused after all: turn it back up. */
    fun unfade()
}

/**
 * Pauses playback after some minutes or at the end of the song. It lives for the process,
 * so it keeps running while the UI is gone; the playback service attaches itself as the
 * [target] and reports songs ending with [songEnded].
 *
 * When the minutes run out the music has been turned down slowly if [fade] says so (null: it
 * never is), or goes on to the end of its song if [finish] does. Both are asked at that moment.
 *
 * [now] is the clock in milliseconds; [schedule] runs a callback after a delay and returns
 * a way to cancel it (a main-thread handler in the app, a fake in tests).
 */
class SleepTimer(
    private val now: () -> Long,
    private val fade: (() -> Boolean)? = null,
    private val finish: () -> Boolean = { false },
    private val schedule: (delayMs: Long, block: () -> Unit) -> () -> Unit,
) {
    private val _state = MutableStateFlow<Sleep>(Sleep.Off)
    val state: StateFlow<Sleep> = _state.asStateFlow()
    private var cancel: (() -> Unit)? = null
    private var cancelFade: (() -> Unit)? = null
    private var fading = false

    var target: SleepTarget? = null
        set(value) {
            field = value
            // A service that comes back while "end of song" is set picks it up.
            value?.pauseAtEndOfSong(_state.value == Sleep.EndOfSong)
        }

    fun set(minutes: Int) {
        clear()
        val ends = now() + minutes * 60_000L
        _state.value = Sleep.After(minutes, ends)
        if (fade != null) cancelFade = schedule(minutes * 60_000L - FADE_MS) { startFade() }
        cancel = schedule(minutes * 60_000L) { fire() }
    }

    fun endOfSong() {
        clear()
        _state.value = Sleep.EndOfSong
        target?.pauseAtEndOfSong(true)
    }

    fun off() {
        clear()
        _state.value = Sleep.Off
    }

    /** A jam plays one song for everyone: with [jamActive] the timer is off, whenever and however the jam began. */
    fun followJam(jamActive: Boolean) {
        if (jamActive && _state.value != Sleep.Off) off()
    }

    /** The service saw the song end and pause because of [Sleep.EndOfSong]. */
    fun songEnded() {
        if (_state.value == Sleep.EndOfSong) off()
    }

    /** Minutes left (rounded up), or null when not counting down. */
    fun minutesLeft(): Int? {
        val s = _state.value as? Sleep.After ?: return null
        val ms = (s.endsAtMs - now()).coerceAtLeast(0)
        return ((ms + 59_999) / 60_000).toInt()
    }

    private fun startFade() {
        cancelFade = null
        if (fade?.invoke() != true || finish()) return
        fading = true
        target?.fade(FADE_MS)
    }

    private fun fire() {
        cancel = null
        // Only a song that plays can be finished: else the next one played would be stopped, whenever that is.
        if (finish() && target?.playing == true) return endOfSong()
        fading = false
        _state.value = Sleep.Off
        target?.pause()
    }

    private fun clear() {
        cancel?.invoke()
        cancel = null
        cancelFade?.invoke()
        cancelFade = null
        if (fading) target?.unfade()
        fading = false
        if (_state.value == Sleep.EndOfSong) target?.pauseAtEndOfSong(false)
    }

    companion object {
        /** How long before the end the music starts to go down. */
        const val FADE_MS = 20_000L
    }
}
