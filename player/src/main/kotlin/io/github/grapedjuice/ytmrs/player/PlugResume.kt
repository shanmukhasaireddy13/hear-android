/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 * This covers the PlugResume class.
 */

package io.github.grapedjuice.ytmrs.player

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Settings › Playback › Resume when plugged in: music that stopped because the headphones, the
 * car or the speaker it played through went away starts again when one is connected, if that is
 * soon enough after. This is the whole decision, with no Android in it but the player's numbers
 * and the audio device types.
 *
 * What it must never do is start music somebody stopped. A pause looks the same to the player
 * whoever made it, so what is kept is why the music stopped last, and only two stops count:
 *
 * - The player pausing as the sound was about to come out of the phone instead
 *   (PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) while it played.
 * - A pause sent by the device itself as it went: a car sends one as it is switched off, and
 *   some headphones do as they power down, a moment before they are gone. A pause the output
 *   follows within [GOING_MS] is taken for that.
 *
 * The player can report the first one again for music that was already paused, so the music has
 * to have been playing. Anything else that stops or starts it forgets the stop.
 */
internal class PlugResume {
    /** playWhenReady as the player last reported it. */
    private var playing = false

    /** When a pause last stopped music that was playing: maybe the device's own. */
    private var pausedAt: Long? = null

    /** When the music stopped because its output went away, or null when it did not. */
    var outputLostAt: Long? = null
        private set

    /** The outputs for music besides the phone's own that are there now, by the system's id for each. */
    private val outputs = HashSet<Int>()

    val anyOutput: Boolean get() = outputs.isNotEmpty()

    /** What the player reported, at [now] on the clock the other calls are given. */
    fun playWhenReadyChanged(playWhenReady: Boolean, reason: Int, now: Long) {
        val wasPlaying = playing
        playing = playWhenReady
        when {
            playWhenReady -> {
                outputLostAt = null
                pausedAt = null
            }
            // Paused already, the stop was somebody's, or the device's own, which outputsRemoved has kept.
            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> if (wasPlaying) outputLostAt = now
            else -> {
                outputLostAt = null
                pausedAt = if (wasPlaying && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) now else null
            }
        }
    }

    /** The music is not wanted any more, whatever it stopped for. */
    fun calledOff() {
        outputLostAt = null
        pausedAt = null
    }

    /** The outputs there when the watch begins, which are not arrivals. */
    fun outputsThere(ids: Collection<Int>) {
        outputs.clear()
        outputs.addAll(ids)
    }

    /** Outputs reported connected. True when one of them was not there before, which is an arrival. */
    fun outputsAdded(ids: Collection<Int>): Boolean = ids.count { outputs.add(it) } > 0

    /** Outputs reported gone, at [now]. A pause just before is then the device's own, as it went. */
    fun outputsRemoved(ids: Collection<Int>, now: Long) {
        if (ids.count { outputs.remove(it) } == 0) return
        val paused = pausedAt ?: return
        if (!playing && now - paused in 0..GOING_MS) outputLostAt = paused
    }

    /**
     * Whether to start the music again now that an output has connected: it stopped because its
     * output went away no longer than [RESUME_WITHIN_MS] ago, and the player still holds a song
     * it is ready to play.
     */
    fun shouldResume(now: Long, playWhenReady: Boolean, playbackState: Int, hasSong: Boolean): Boolean {
        val lost = outputLostAt ?: return false
        return !playWhenReady && hasSong &&
            (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING) &&
            now - lost in 0..RESUME_WITHIN_MS
    }

    companion object {
        /**
         * Half an hour, from the stop. In practice it can be less: the system may stop a paused
         * playback service sooner, and nothing is started by one that is not running.
         */
        const val RESUME_WITHIN_MS = 30L * 60 * 1000

        /** How soon after a pause its output may go for the pause to be the device's own. */
        const val GOING_MS = 2_000L

        /** How long after the output connects the music starts: the route to it is new, and a car often sends a play or a pause of its own. */
        const val SETTLE_MS = 1_500L

        /**
         * Whether an audio device is one music plays through other than the phone: headphones,
         * speakers and cars, by wire, USB or Bluetooth. Not the link for calls, and not the
         * microphones that come with a headset.
         */
        @SuppressLint("InlinedApi")
        fun isMusicOutput(type: Int, isSink: Boolean, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
            isSink && when (type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> true
                AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> sdkInt >= Build.VERSION_CODES.S
                else -> false
            }
    }
}

/**
 * Settings › Playback: whether the music pauses when the headphones come out, and whether it
 * starts again when they are back ([PlugResume]). The outputs are only watched while the
 * second is on. Not for a jam's guest, whose playback is the host's, nor while the music plays
 * on a speaker or a computer.
 */
@OptIn(UnstableApi::class)
internal class PlugPart(private val context: Context, private val services: YtmServices, private val main: Handler) : PlaybackPart, Player.Listener {
    private lateinit var player: SwapPlayer
    private val audio = context.getSystemService(AudioManager::class.java)
    private val resume = PlugResume()
    private var watching = false
    private val start = Runnable { startAgain() }

    private val outputs = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
            if (!resume.outputsAdded(added.music()) || !due()) return
            main.removeCallbacks(start)
            main.postDelayed(start, PlugResume.SETTLE_MS)
        }

        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = resume.outputsRemoved(removed.music(), SystemClock.elapsedRealtime())
    }

    private fun Array<AudioDeviceInfo>.music(): List<Int> = filter { PlugResume.isMusicOutput(it.type, it.isSink) }.map { it.id }

    override fun attach(player: SwapPlayer, scope: CoroutineScope) {
        this.player = player
        player.addListener(this)
        scope.launch { services.playingPrefs.pauseUnplugged.collect { on -> main.post { player.pausesUnplugged = on } } }
        scope.launch { services.playingPrefs.resumePlugged.collect { on -> main.post { watch(on) } } }
    }

    override fun detach() {
        watch(false)
        player.removeListener(this)
    }

    private fun watch(on: Boolean) {
        if (on == watching || audio == null) return
        watching = on
        if (on) {
            resume.outputsThere(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).music())
            audio.registerAudioDeviceCallback(outputs, main)
        } else {
            main.removeCallbacks(start)
            audio.unregisterAudioDeviceCallback(outputs)
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        resume.playWhenReadyChanged(playWhenReady, reason, SystemClock.elapsedRealtime())
        if (playWhenReady) main.removeCallbacks(start)
    }

    /** The sleep timer ran out: what stopped before that stays stopped. */
    fun calledOff() = resume.calledOff()

    private fun due(): Boolean = !services.jam.guest && player.elsewhere == null && services.link.now.value.picked == null &&
        resume.shouldResume(SystemClock.elapsedRealtime(), player.playWhenReady, player.playbackState, player.mediaItemCount > 0)

    /** The output has had a moment to settle: plays, when that still makes sense. */
    private fun startAgain() {
        if (!watching || !resume.anyOutput || !due()) return
        Log.i("aeri", "playing again: the sound has somewhere to go")
        player.play()
    }
}
