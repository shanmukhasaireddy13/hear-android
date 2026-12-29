package io.github.grapedjuice.ytmrs.player

import android.media.AudioAttributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OtherAudioTest {
    private val rules = OtherAudioRules()

    private val music = sound(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MUSIC)
    private val video = sound(AudioAttributes.USAGE_MEDIA, AudioAttributes.CONTENT_TYPE_MOVIE)
    private val game = sound(AudioAttributes.USAGE_GAME, AudioAttributes.CONTENT_TYPE_SONIFICATION)

    private fun sound(usage: Int, content: Int) = OtherAudioRules.Sound(usage, content)

    private fun look(at: Long, vararg sounds: OtherAudioRules.Sound, own: Boolean = false) = rules.look(sounds.toList(), own, at)

    @Test fun `another app's music, video or game counts at once`() {
        for (other in listOf(music, video, game)) {
            rules.reset()
            assertNull(look(0, other))
            assertTrue(rules.plays)
        }
    }

    @Test fun `notifications, ringtones and directions do not count`() {
        look(
            0,
            sound(AudioAttributes.USAGE_NOTIFICATION, AudioAttributes.CONTENT_TYPE_SONIFICATION),
            sound(AudioAttributes.USAGE_NOTIFICATION_RINGTONE, AudioAttributes.CONTENT_TYPE_MUSIC),
            sound(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.CONTENT_TYPE_SPEECH),
        )
        assertFalse(rules.plays)
    }

    @Test fun `it stops counting only after a while of quiet`() {
        look(0, music)
        assertEquals(OtherAudioRules.QUIET_MS, look(1_000))
        assertTrue(rules.plays)
        assertEquals(1L, look(1_000 + OtherAudioRules.QUIET_MS - 1))
        assertTrue(rules.plays)
        assertNull(look(1_000 + OtherAudioRules.QUIET_MS))
        assertFalse(rules.plays)
    }

    @Test fun `a gap between songs is not noticed, and the wait starts over`() {
        look(0, music)
        look(1_000)
        look(2_000, music)
        assertEquals(OtherAudioRules.QUIET_MS, look(10_000))
        assertTrue(rules.plays)
    }

    @Test fun `the own player is not another app, also while one song fades into the next`() {
        look(0, music, own = true)
        look(1_000, music, music, own = true)
        assertFalse(rules.plays)
    }

    @Test fun `a game or a video beside the own player counts`() {
        look(0, music, game, own = true)
        assertTrue(rules.plays)
        rules.reset()
        look(0, music, video, own = true)
        assertTrue(rules.plays)
    }

    @Test fun `the own player still listed just after it stopped is not another app`() {
        look(0, music, own = true)
        assertEquals(OtherAudioRules.OWN_TAIL_MS, look(60_000, music))
        assertFalse(rules.plays)
        assertNull(look(60_100))
        assertFalse(rules.plays)
    }

    @Test fun `music that goes on after the own player stopped is another app's`() {
        look(0, music, own = true)
        look(1_000, music)
        look(1_000 + OtherAudioRules.OWN_TAIL_MS, music)
        assertTrue(rules.plays)
    }

    @Test fun `reset forgets`() {
        look(0, music)
        look(1_000)
        rules.reset()
        assertFalse(rules.plays)
        assertNull(look(1_500))
    }
}
