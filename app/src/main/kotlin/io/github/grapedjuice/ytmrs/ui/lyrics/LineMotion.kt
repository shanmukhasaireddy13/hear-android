package io.github.grapedjuice.ytmrs.ui.lyrics

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/*
 * When a line is sung, and how it stands. What starts it goes by the song time, what follows its end by the wall
 * time, so that this finishes in a pause.
 */

/** Where the lyrics are when the player is at [positionMs]: less the person's offset, and a little ahead. */
internal fun songTime(positionMs: Long, offsetMs: Int, wordTimed: Boolean): Double =
    (positionMs - offsetMs) / 1000.0 + if (wordTimed) LyricSeconds.WORD_LEAD else LyricSeconds.LINE_LEAD

/**
 * Whether the song jumped since the last frame, as it went on by [dSong] and the wall clock by [dWall] seconds.
 * Paused, or just playing again, the wall clock ran on alone: only the song's time counts.
 */
internal fun jumped(dSong: Double, dWall: Double, playing: Boolean, playedBefore: Boolean, first: Boolean): Boolean {
    val drift = if (playing && playedBefore) dSong - dWall else dSong
    return first || abs(drift) > LyricSeconds.JUMP
}

/** When the line after line [i] starts; infinity after the last one. */
internal fun nextStart(lines: List<LineTime>, i: Int): Double =
    if (i + 1 < lines.size) lines[i + 1].start else Double.POSITIVE_INFINITY

/** When [line] is over, the next one starting at [next]: a gap after it isn't dark at once, and lines may lie over each other. */
private fun lineOver(line: LineTime, next: Double): Double = max(next, line.end + LyricSeconds.END_SLACK)

/**
 * One frame of [line], at the song time [t], [passed] seconds of wall time after the last one; [next] is the next
 * line's start. Writes all but how far the text under it has come in.
 */
internal fun LineLight.step(line: LineTime, next: Double, t: Double, passed: Double, playing: Boolean, jumped: Boolean, moves: Boolean) {
    val over = lineOver(line, next)
    val was = selected
    // A line that was only made ready has no light to fade when the song jumps back from it.
    val wasOn = on
    selected = t + (if (playing) LyricSeconds.SELECT_EARLY else 0.0) >= line.start && t < over
    if (selected) {
        exitFor = -1.0
    } else if (was) {
        // Not after a jump far past it.
        val near = t <= over + LyricSeconds.EXIT + LyricSeconds.END_SLACK
        exitFor = if (wasOn && (playing || jumped) && near) 0.0 else -1.0
        exitAt = t
    } else if (jumped) {
        exitFor = -1.0
    } else if (exitFor >= 0.0) {
        exitFor += passed
        if (exitFor > LyricSeconds.EXIT) exitFor = -1.0
    }
    on = selected && t >= line.start
    this.t = t
    start = line.start
    this.moves = moves
    scale = if (moves) lineScale(if (on) t - line.start else -1.0, exitFor) else 1f
}

/** A line's size [sinceStart] seconds of song after its start or [sinceExit] of wall time after its end; less than 0 for not. */
internal fun lineScale(sinceStart: Double, sinceExit: Double): Float = when {
    sinceExit >= 0.0 -> mix(1f, LyricShare.REST_SCALE, Curves.EASE.at(sinceExit / LyricSeconds.SCALE))
    sinceStart >= 0.0 -> mix(LyricShare.REST_SCALE, 1f, Curves.EASE.at(sinceStart / LyricSeconds.SCALE))
    else -> LyricShare.REST_SCALE
}

/** How far a romanization or translation has come in, [since] seconds after it was first seen. */
internal fun decoIn(since: Double): Float = Curves.DECO.at(since / LyricSeconds.DECO_IN)

/** The writers' strength [since] seconds after it began to change. */
internal fun creditsShare(from: Float, to: Float, since: Double): Float =
    mix(from, to, (since / LyricSeconds.CREDITS).coerceIn(0.0, 1.0).toFloat())

/** Whether [line] changes by itself now. */
internal fun lineBusy(line: LineTime, light: LineLight): Boolean {
    if (light.leaving) return true
    if (light.on) {
        if (light.t - line.start < LyricSeconds.SCALE) return true
        // The note is full at the break's end, which may be long before the song's.
        if (line.instrumental && light.t <= line.end) return true
    }
    if (!light.live) return false
    val words = line.words
    for (i in words.indices) if (wordBusy(words[i], light.t)) return true
    return false
}

/** The next song time after [t] at which a line at rest starts to change: it starts, ends, or its next word is near. Infinity for none. */
internal fun nextLineChange(lines: List<LineTime>, t: Double): Double {
    var next = Double.POSITIVE_INFINITY
    for (i in lines.indices) {
        val line = lines[i]
        if (line.start > t) {
            next = min(next, line.start)
            // A word may be timed to start before its line, which is ready early.
            val words = line.words
            for (k in words.indices) {
                val at = max(words[k].start, line.start - LyricSeconds.SELECT_EARLY)
                if (at > t) next = min(next, at)
            }
            continue
        }
        val over = lineOver(line, nextStart(lines, i))
        if (over <= t) continue
        next = min(next, over)
        val words = line.words
        for (k in words.indices) {
            val near = words[k].start - WORD_EARLY
            if (near > t) next = min(next, near)
        }
    }
    return next
}
