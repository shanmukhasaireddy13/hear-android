package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util

// What the app's own buttons do to the player, for a computer that controls it as well.

/** The song Next or Previous goes to from list index [from] of [c], past hidden ones; [C.INDEX_UNSET] when there is none. */
internal fun YtmServices.shown(c: Player, from: Int, forward: Boolean): Int {
    val timeline = c.currentTimeline
    if (timeline.isEmpty) return C.INDEX_UNSET
    val repeat = if (c.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    val room = jam.state.value.code
    val to = SkipRules.past(from, c.mediaItemCount, { i ->
        val n = if (forward) timeline.getNextWindowIndex(i, repeat, c.shuffleModeEnabled) else timeline.getPreviousWindowIndex(i, repeat, c.shuffleModeEnabled)
        if (n == C.INDEX_UNSET) -1 else n
    }) { hidden.skips(c.getMediaItemAt(it), room) }
    return if (to < 0) C.INDEX_UNSET else to
}

/** Skips [n] songs in [c], as [PlayerController.jumpBy]. */
internal fun YtmServices.jumpBy(c: Player, n: Int) {
    if (n == 0 || c.mediaItemCount == 0) return
    var i = c.currentMediaItemIndex
    if (n > 0) {
        repeat(n) {
            val nx = shown(c, i, forward = true)
            if (nx != C.INDEX_UNSET) i = nx
        }
        if (i != c.currentMediaItemIndex) c.seekTo(i, 0)
    } else {
        var k = -n
        if (c.currentPosition > RESTART_MS) k--
        repeat(k) {
            val pv = shown(c, i, forward = false)
            if (pv != C.INDEX_UNSET) i = pv
        }
        c.seekTo(i, 0)
    }
    if (!c.isPlaying) c.play()
}

/** Plays the queue item at list [index] of [c]. */
internal fun YtmServices.skipTo(c: Player, index: Int) {
    if (index !in 0 until c.mediaItemCount) return
    hidden.picked = c.getMediaItemAt(index).mediaId
    c.seekTo(index, 0)
    c.play()
}

/** Plays on, whatever it had stopped at. */
@OptIn(UnstableApi::class)
internal fun Player.playOn() {
    if (!Util.shouldShowPlayButton(this)) return
    if (playbackState == Player.STATE_IDLE) prepare()
    if (playbackState == Player.STATE_ENDED) seekToDefaultPosition()
    play()
}

private const val RESTART_MS = 3000L
