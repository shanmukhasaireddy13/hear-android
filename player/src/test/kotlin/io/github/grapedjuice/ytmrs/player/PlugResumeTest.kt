/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import android.media.AudioDeviceInfo
import androidx.media3.common.Player
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlugResumeTest {
    private val resume = PlugResume().apply { outputsThere(listOf(1)) }

    private fun play(at: Long) = resume.playWhenReadyChanged(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST, at)
    private fun pause(at: Long) = resume.playWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST, at)
    private fun noisy(at: Long) = resume.playWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY, at)
    private fun resumes(at: Long, state: Int = Player.STATE_READY) = resume.shouldResume(at, playWhenReady = false, playbackState = state, hasSong = true)

    @Test fun `pulled out and put back in, it plays again`() {
        play(0)
        noisy(1_000)
        resume.outputsRemoved(listOf(1), 1_100)
        assertTrue(resume.outputsAdded(listOf(2)))
        assertTrue(resumes(5_000))
        assertFalse(resumes(1_000 + PlugResume.RESUME_WITHIN_MS + 1), "too long ago")
        assertFalse(resumes(5_000, Player.STATE_IDLE), "stopped since")
    }

    @Test fun `music somebody paused stays paused`() {
        play(0)
        pause(1_000)
        noisy(10_000)
        resume.outputsRemoved(listOf(1), 10_100)
        assertFalse(resumes(12_000))
    }

    @Test fun `a pause the device sends as it goes counts as its going`() {
        play(0)
        pause(1_000)
        resume.outputsRemoved(listOf(1), 2_500)
        assertEquals(1_000L, resume.outputLostAt)
        assertTrue(resumes(4_000))
    }

    @Test fun `playing in between forgets it`() {
        play(0)
        noisy(1_000)
        play(2_000)
        pause(3_000)
        assertFalse(resumes(4_000))
    }

    @Test fun `once the sleep timer has run out it stays silent`() {
        play(0)
        noisy(1_000)
        resume.calledOff()
        assertFalse(resumes(5_000))
        play(10_000)
        noisy(11_000)
        assertTrue(resumes(12_000), "played again, it counts again")
    }

    @Test fun `an output that was there already is no arrival`() {
        assertFalse(resume.outputsAdded(listOf(1)))
        assertTrue(resume.outputsAdded(listOf(1, 2)))
    }

    @Test fun `headphones and speakers count, the phone's own don't`() {
        fun counts(type: Int, sink: Boolean = true, sdk: Int = 34) = PlugResume.isMusicOutput(type, sink, sdk)
        assertTrue(counts(AudioDeviceInfo.TYPE_WIRED_HEADPHONES))
        assertTrue(counts(AudioDeviceInfo.TYPE_USB_HEADSET))
        assertTrue(counts(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP))
        assertTrue(counts(AudioDeviceInfo.TYPE_BLE_HEADSET))
        assertFalse(counts(AudioDeviceInfo.TYPE_BLE_HEADSET, sdk = 30))
        assertFalse(counts(AudioDeviceInfo.TYPE_WIRED_HEADSET, sink = false), "its microphone")
        assertFalse(counts(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))
        assertFalse(counts(AudioDeviceInfo.TYPE_BLUETOOTH_SCO), "for calls")
    }
}
