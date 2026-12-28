package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** How the sleep timer ends: turned down slowly, or once the song is over. */
class SleepFadeTest {
    private var now = 0L
    private val pending = mutableListOf<Pair<Long, () -> Unit>>()
    private var fade = true
    private var finish = false
    private var plays = true
    private val said = mutableListOf<String>()
    private val timer = SleepTimer(now = { now }, fade = { fade }, finish = { finish }) { delay, block ->
        val entry = (now + delay) to block
        pending += entry
        ({ pending.remove(entry) })
    }

    init {
        timer.target = object : SleepTarget {
            override val playing get() = plays
            override fun pause() { said += "pause" }
            override fun pauseAtEndOfSong(on: Boolean) { said += "at end $on" }
            override fun fade(ms: Long) { said += "fade $ms" }
            override fun unfade() { said += "unfade" }
        }
        said.clear()
    }

    private fun advance(ms: Long) {
        now += ms
        pending.filter { it.first <= now }.forEach { if (pending.remove(it)) it.second() }
    }

    @Test
    fun itTurnsTheMusicDownBeforeItPauses() {
        timer.set(5)
        advance(5 * 60_000L - SleepTimer.FADE_MS - 1)
        assertEquals(emptyList(), said)
        advance(1)
        assertEquals(listOf("fade ${SleepTimer.FADE_MS}"), said)
        advance(SleepTimer.FADE_MS)
        assertEquals(listOf("fade ${SleepTimer.FADE_MS}", "pause"), said)
        assertEquals(Sleep.Off, timer.state.value)
        assertEquals(0, pending.size)
    }

    @Test
    fun changedDuringTheFadeTheMusicComesBackUp() {
        timer.set(5)
        advance(5 * 60_000L - 1000)
        timer.set(15)
        assertEquals(listOf("fade ${SleepTimer.FADE_MS}", "unfade"), said)
        advance(60_000)
        assertEquals(2, said.size, "the old time is not up any more")
        // Not turned down, there is nothing to bring back.
        timer.off()
        assertEquals(2, said.size)
        assertEquals(0, pending.size)
    }

    /** The switches are on the timer's own sheet: they count as they are when the time comes, not as they were when it was set. */
    @Test
    fun theSwitchesCountWhenTheTimeComes() {
        fade = false
        timer.set(5)
        fade = true
        advance(5 * 60_000L - 1000)
        assertEquals(listOf("fade ${SleepTimer.FADE_MS}"), said)
        finish = true
        advance(1000)
        assertEquals(listOf("fade ${SleepTimer.FADE_MS}", "unfade", "at end true"), said)
        assertEquals(Sleep.EndOfSong, timer.state.value)
        said.clear()
        fade = false
        finish = false
        timer.set(5)
        advance(5 * 60_000L)
        assertEquals(listOf("at end false", "pause"), said)
    }

    @Test
    fun theSongGoesOnToItsEnd() {
        finish = true
        timer.set(5)
        advance(5 * 60_000L)
        assertEquals(listOf("at end true"), said)
        assertEquals(Sleep.EndOfSong, timer.state.value)
        timer.songEnded()
        assertEquals(Sleep.Off, timer.state.value)
        assertEquals(listOf("at end true", "at end false"), said)
    }

    /** The crossfade is planned anew when the state changes, a message later: the player has to have been told by then. */
    @Test
    fun endOfSongTellsThePlayerAsItIsSwitched() {
        timer.endOfSong()
        assertEquals(Sleep.EndOfSong, timer.state.value)
        assertEquals(listOf("at end true"), said)
        timer.off()
        assertEquals(Sleep.Off, timer.state.value)
        assertEquals(listOf("at end true", "at end false"), said)
    }

    /** Else the next song played, hours later, would be stopped at its end. */
    @Test
    fun withNothingPlayingThereIsNoSongToFinish() {
        finish = true
        plays = false
        timer.set(5)
        advance(5 * 60_000L)
        assertEquals(listOf("pause"), said)
        assertEquals(Sleep.Off, timer.state.value)
    }

    @Test
    fun itGoesDownEvenlyToTheEarAndComesBack() {
        assertEquals(1f, PauseFader.dimAt(1f, 0f, 0, 20_000))
        assertEquals(0.25f, PauseFader.dimAt(1f, 0f, 10_000, 20_000), 0.001f)
        assertEquals(0f, PauseFader.dimAt(1f, 0f, 20_000, 20_000))
        assertEquals(0.25f, PauseFader.dimAt(0.25f, 1f, 0, 500), 0.001f)
        assertEquals(1f, PauseFader.dimAt(0.25f, 1f, 500, 500))
        var last = 1f
        for (t in 0L..20_000L step 50) {
            val v = PauseFader.dimAt(1f, 0f, t, 20_000)
            assertTrue(v <= last && last - v < 0.01f, "a step at $t")
            last = v
        }
    }
}
