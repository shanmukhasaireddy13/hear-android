/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import kotlin.math.abs

/** What the player says it is doing while it casts: the four states a player has. */
enum class RemotePhase { IDLE, BUFFERING, READY, ENDED }

/** One failure, as an object, so the player can tell a new failure from the same one read twice. */
class RemoteError(val message: String)

/** What the remote player asks the receiver to do, in order. */
sealed interface RemoteCommand<out T> {
    /** Send [song] and start it at [startMs]. Reports about it come back under [ticket]. */
    data class Load<T>(val ticket: Int, val song: T, val startMs: Long, val play: Boolean) : RemoteCommand<T>

    /** Only for the song loaded under [ticket]; a later load makes it pointless. */
    data class Seek(val ticket: Int, val positionMs: Long) : RemoteCommand<Nothing>

    data object Play : RemoteCommand<Nothing>
    data object Pause : RemoteCommand<Nothing>
    data object Stop : RemoteCommand<Nothing>
}

/**
 * What the player says while it casts, worked out from what was asked and what the receiver
 * reports, with no Android in it, so that it can be unit tested.
 *
 * It holds the current song only, whether playback is wanted, and where the song is; the queue
 * stays the app's, which gives the next song ([change]) when this one ends or is skipped. Each
 * change of song is a new [RemoteCommand.Load], numbered by a ticket, and a report is only believed
 * when it is about the latest ticket, so a report about a song the listener has already skipped
 * past cannot move the player.
 *
 * Every change returns the commands the receiver needs, and the caller sends them in order. Not
 * thread safe: the player calls it on the main thread only. [now] must be the links' own clock,
 * since positions are carried on from their reports.
 */
class RemotePlayback<T : Any>(private val now: () -> Long) {
    /** The current song, or null when the queue is empty. */
    var song: T? = null
        private set

    /** Its length (ms), as the app or else the receiver knows it; -1 when neither does. */
    var durationMs = -1L
        private set

    var playWhenReady = false
        private set

    /** Whether [playWhenReady] last changed because of something done on the receiver itself. */
    var changedOnReceiver = false
        private set

    var phase = RemotePhase.IDLE
        private set

    /** Why the last song failed, until the next load; set only while [phase] is IDLE. */
    var error: RemoteError? = null
        private set

    /** The number of the latest load. Reports about any other are ignored. */
    var ticket = 0
        private set

    /** Whether the receiver holds [song]. */
    private var held = false

    private var anchorMs = 0L
    private var anchorAt = 0L
    private var moving = false

    /** When the receiver was last asked to play, pause, load or seek, on [now]'s clock. */
    private var askedAt = Long.MIN_VALUE / 2

    /** Plays, pauses and loads the caller has taken on ([sending]) and not yet got to the receiver. */
    private var undelivered = 0

    /** A seek was asked for within [ASK_GRACE_MS], so reports far from where it went are old. */
    private var seeking = false

    /** Where the current song is now, carried on from the last report while it plays. */
    fun positionMs(): Long = positionSnapshot().at(now())

    /**
     * The position as it stands, to be carried on by whoever reads it later without asking here
     * again: the player's state is a snapshot, and two snapshots are compared to find a jump.
     */
    fun positionSnapshot(): PositionSnapshot = PositionSnapshot(anchorMs, anchorAt, moving, durationMs)

    data class PositionSnapshot(val anchorMs: Long, val anchorAt: Long, val moving: Boolean, val durationMs: Long) {
        fun at(now: Long): Long {
            val raw = if (moving) anchorMs + (now - anchorAt).coerceAtLeast(0) else anchorMs
            return if (durationMs > 0) raw.coerceIn(0, durationMs) else raw.coerceAtLeast(0)
        }
    }

    /**
     * The caller is sending a play, pause or load from here. Until it reaches the receiver
     * ([delivered]), what the receiver says about playing or pausing is from before it, however late
     * it arrives: a DLNA renderer is asked in polls that hold the line, so a pause pressed during
     * one waits for it, and its "playing" is heard after the pause was pressed.
     */
    fun sending() {
        undelivered++
    }

    /** A command from [sending] reached the receiver, or failed to; the grace runs from now. */
    fun delivered() {
        if (undelivered > 0) undelivered--
        askedAt = now()
    }

    /**
     * What the receiver starts from when casting begins: the phone's song, its position and whether
     * it was playing. Nothing is sent; [prepare] loads the song.
     */
    fun begin(song: T?, durationMs: Long, startMs: Long, play: Boolean) {
        this.song = song
        this.durationMs = durationMs
        playWhenReady = play
        phase = RemotePhase.IDLE
        error = null
        held = false
        anchor(startMs.coerceAtLeast(0), moving = false)
    }

    /**
     * Another song is the current one: skipped to, next in the queue, or the one in its place after
     * the queue changed. Null when the queue has run out of songs. An idle player stays idle.
     */
    fun change(song: T?, durationMs: Long, startMs: Long = 0): List<RemoteCommand<T>> {
        this.song = song
        this.durationMs = if (song == null) -1 else durationMs
        val start = startMs.coerceAtLeast(0)
        if (song == null) {
            val stop = held
            held = false
            anchor(0, moving = false)
            if (phase != RemotePhase.IDLE) phase = RemotePhase.ENDED
            ticket++
            return if (stop) listOf(RemoteCommand.Stop) else emptyList()
        }
        if (phase == RemotePhase.IDLE) {
            held = false
            error = null
            anchor(start, moving = false)
            return emptyList()
        }
        return load(start)
    }

    /** The queue's own item for the current song was replaced by one that plays the same song. */
    fun update(song: T, durationMs: Long) {
        this.song = song
        if (durationMs > 0) this.durationMs = durationMs
    }

    /** Within the song the receiver holds, a seek there; after its end, the song again from there. */
    fun seek(positionMs: Long): List<RemoteCommand<T>> {
        if (song == null) return emptyList()
        val position = positionMs.coerceAtLeast(0)
        if (held && (phase == RemotePhase.BUFFERING || phase == RemotePhase.READY)) {
            anchor(position, moving = moving)
            askedAt = now()
            seeking = true
            return listOf(RemoteCommand.Seek(ticket, position))
        }
        if (phase == RemotePhase.IDLE) {
            anchor(position, moving = false)
            return emptyList()
        }
        return load(position)
    }

    fun setPlayWhenReady(play: Boolean): List<RemoteCommand<T>> {
        if (play == playWhenReady) return emptyList()
        anchor(positionMs(), moving = play && phase == RemotePhase.READY)
        playWhenReady = play
        changedOnReceiver = false
        askedAt = now()
        val holding = held && (phase == RemotePhase.BUFFERING || phase == RemotePhase.READY)
        return if (holding) listOf(if (play) RemoteCommand.Play else RemoteCommand.Pause) else emptyList()
    }

    /** Loads the current song where it stands, after a stop, a failure or the start of casting. */
    fun prepare(): List<RemoteCommand<T>> {
        if (phase != RemotePhase.IDLE) return emptyList()
        error = null
        if (song == null) {
            phase = RemotePhase.ENDED
            return emptyList()
        }
        return load(positionMs())
    }

    fun stop(): List<RemoteCommand<T>> {
        val stop = held
        anchor(positionMs(), moving = false)
        phase = RemotePhase.IDLE
        error = null
        held = false
        // Anything still to come about the song that was playing is about nothing now.
        ticket++
        return if (stop) listOf(RemoteCommand.Stop) else emptyList()
    }

    /**
     * The receiver is gone. The song stands paused where it was last heard of: what played since,
     * if anything did, nobody knows. Nothing is sent, and no more is believed about it.
     */
    fun lost() {
        val at = PositionSnapshot(anchorMs, anchorAt, moving = false, durationMs).at(now())
        anchor(at, moving = false)
        playWhenReady = false
        changedOnReceiver = true
        held = false
        ticket++
    }

    /** The song under [ticket] could not be sent at all: the phone could not get it, or the receiver cannot play it. */
    fun onLoadFailed(ticket: Int, message: String) {
        if (ticket == this.ticket && held) fail(message)
    }

    /**
     * What the receiver said about the song under [ticket]. True when that song has just played to
     * its end, once for each time it does: the caller then says what comes next with [change], or
     * leaves the player ended.
     */
    fun onReceiver(ticket: Int, status: ReceiverStatus): Boolean {
        // Once the song has ended, the receiver's word on it changes nothing: a repeat of its end
        // report must not skip another song.
        if (ticket != this.ticket || !held || phase == RemotePhase.ENDED) return false
        // The receiver knows the length when the app did not, and the progress bar needs it.
        if (status.durationMs > 0 && durationMs <= 0) durationMs = status.durationMs
        // A receiver reports every second or so, and a report made just before it heard a pause
        // can arrive just after it: believed, it would start the player again by itself. So for a
        // moment after asking, a report that says the opposite of what was asked is left for the
        // next one. Nor is one heard while a command is still on its way (see [sending]).
        val fresh = undelivered == 0 && status.reportedAt - askedAt >= ASK_GRACE_MS
        if (fresh) seeking = false
        // The same goes for where it is: a report from before a seek landed would pull the progress
        // bar back to where the listener left for a second.
        val playingOrPaused = status.state == ReceiverState.PLAYING || status.state == ReceiverState.PAUSED
        if (seeking && playingOrPaused && abs(status.positionMs - positionMs()) > SEEK_SLACK_MS) return false
        when (status.state) {
            ReceiverState.LOADING -> if (phase != RemotePhase.BUFFERING) {
                anchor(positionMs(), moving = false)
                phase = RemotePhase.BUFFERING
            }
            ReceiverState.PLAYING -> {
                if (!playWhenReady) {
                    if (!fresh) return false
                    playWhenReady = true
                    changedOnReceiver = true
                }
                phase = RemotePhase.READY
                anchorAt(status.positionMs, status.reportedAt, moving = true)
            }
            ReceiverState.PAUSED -> {
                if (playWhenReady) {
                    if (!fresh) return false
                    playWhenReady = false
                    changedOnReceiver = true
                }
                phase = RemotePhase.READY
                anchorAt(status.positionMs, status.reportedAt, moving = false)
            }
            ReceiverState.ENDED -> {
                anchor(durationMs.takeIf { it > 0 } ?: positionMs(), moving = false)
                phase = RemotePhase.ENDED
                return true
            }
            ReceiverState.FAILED -> fail(status.error ?: "The song could not be played")
            ReceiverState.IDLE -> {
                // Stopped on the receiver, or another sender took it over. Held paused here, so
                // play loads the song again where it was, which is what an idle player does.
                anchor(positionMs(), moving = false)
                phase = RemotePhase.IDLE
                held = false
                if (playWhenReady) {
                    playWhenReady = false
                    changedOnReceiver = true
                }
            }
        }
        return false
    }

    private fun load(startMs: Long): List<RemoteCommand<T>> {
        val song = song ?: return emptyList()
        ticket++
        seeking = false
        held = true
        error = null
        phase = RemotePhase.BUFFERING
        anchor(startMs, moving = false)
        askedAt = now()
        return listOf(RemoteCommand.Load(ticket, song, startMs, playWhenReady))
    }

    private fun fail(message: String) {
        anchor(positionMs(), moving = false)
        error = RemoteError(message)
        phase = RemotePhase.IDLE
        held = false
    }

    private fun anchor(positionMs: Long, moving: Boolean) = anchorAt(positionMs, now(), moving)

    private fun anchorAt(positionMs: Long, at: Long, moving: Boolean) {
        anchorMs = positionMs
        anchorAt = at
        this.moving = moving
    }

    companion object {
        /** How long a report that contradicts a play or pause just asked for is put down to lag. */
        const val ASK_GRACE_MS = 2_000L

        /** How far a report may be from where a seek just went and still be about after it. */
        const val SEEK_SLACK_MS = 3_000L
    }
}
