package io.github.grapedjuice.ytmrs.ui

import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.jam.JamRules
import io.github.grapedjuice.ytmrs.player.Origin
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView

/**
 * The lengths of the songs still to play, null for one that doesn't say. Null for all of them when
 * how long the queue plays on can't be told: it repeats, or only a part of it came across from the
 * picked computer or the jam's host ([guest]).
 */
internal fun lengthsToCome(state: PlayerState, queue: QueueView, autoplay: Boolean, guest: Boolean): List<Long?>? {
    val now = queue.current ?: return null
    if (state.repeatMode != Player.REPEAT_MODE_OFF) return null
    if (state.computer != null && now.index + 1 + queue.user.size < state.queueSize) return null
    if (guest && queue.user.size + queue.rest.size >= JamRules.AFTER - 1) return null
    return (queue.user + queue.rest.filter { autoplay || guest || it.origin != Origin.Auto })
        .filter { !it.hidden }.map { it.lengthMs }
}

private val QueueItem.lengthMs: Long? get() = item.mediaMetadata.durationMs?.takeIf { it > 0 }

/**
 * How long the queue plays on: [current] is left of the song playing, and [lengths] are of the ones
 * after it. A song that doesn't say counts as long as the others are; null when most of them don't.
 */
internal fun timeLeftMs(current: Long, lengths: List<Long?>): Long? {
    val known = lengths.filterNotNull()
    val unknown = lengths.size - known.size
    if (unknown > known.size) return null
    val total = known.sum()
    return current.coerceAtLeast(0) + total + if (unknown > 0) total / known.size * unknown else 0L
}

/** [ms] in whole minutes, never none. */
internal fun wholeMinutes(ms: Long): Int = ((ms + 30_000) / 60_000).toInt().coerceAtLeast(1)

/** Where Up next opens with [played] songs above the current one: the last two in view, as list rows (the heading is one). */
internal fun opensAt(played: Int): Int = if (played <= 2) 0 else played - 1
