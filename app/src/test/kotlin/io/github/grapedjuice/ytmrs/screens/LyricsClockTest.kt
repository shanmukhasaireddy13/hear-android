package io.github.grapedjuice.ytmrs.screens

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.lyricsClock
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The lyrics' clock as the screen holds it, over a made-up player. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = PHONE)
class LyricsClockTest {
    @get:Rule
    val screen = createComposeRule()

    private val state = mutableStateOf(PlayerState(isPlaying = true, mediaId = "a"))
    private val run = mutableStateOf(true)

    /** Where the player says it is; not state, as the real one does not tell when it moves. */
    private var place = 10_000L
    private var reads = 0
    private lateinit var clock: () -> Long

    private fun start() {
        screen.mainClock.autoAdvance = false
        screen.setContent {
            clock = lyricsClock(state.value, run.value) {
                reads++
                place
            }
        }
        frames()
    }

    private fun frames() = repeat(3) { screen.mainClock.advanceTimeByFrame() }

    private fun shownAt(ms: Long): Long {
        screen.runOnUiThread { place = ms }
        frames()
        return screen.runOnUiThread { clock() }
    }

    private fun change(playing: Boolean = state.value.isPlaying, mediaId: String? = state.value.mediaId, jumps: Int = state.value.jumps) {
        screen.runOnUiThread {
            state.value = state.value.copy(isPlaying = playing, mediaId = mediaId, jumps = jumps)
            run.value = playing
            // With the test's clock held, nothing else tells the screen of the change.
            Snapshot.sendApplyNotifications()
        }
        frames()
    }

    @Test
    fun itFollowsEveryFrameButNotAStepBack() {
        start()
        assertEquals(10_016, shownAt(10_016))
        assertEquals(10_500, shownAt(10_500))
        assertEquals(10_500, shownAt(10_300))
        assertEquals(10_516, shownAt(10_516))
    }

    @Test
    fun aPauseDoesNotForgetThePlace() {
        start()
        assertEquals(10_500, shownAt(10_500))
        change(playing = false)
        assertEquals(10_500, screen.runOnUiThread { clock() })
        screen.runOnUiThread { place = 10_300 }
        change(playing = true)
        assertEquals(10_500, screen.runOnUiThread { clock() })
        assertEquals(10_600, shownAt(10_600))
    }

    @Test
    fun aJumpOrAnotherSongGoesBackAtOnce() {
        start()
        assertEquals(10_500, shownAt(10_500))
        screen.runOnUiThread { place = 10_300 }
        change(jumps = 1)
        assertEquals(10_300, screen.runOnUiThread { clock() })
        screen.runOnUiThread { place = 10_100 }
        change(mediaId = "b")
        assertEquals(10_100, screen.runOnUiThread { clock() })
    }

    @Test
    fun standingItReadsOnlyOnAChange() {
        run.value = false
        state.value = state.value.copy(isPlaying = false)
        start()
        val before = reads
        assertEquals(10_000, shownAt(12_000))
        assertEquals(before, reads)
        change(jumps = 1)
        assertEquals(12_000, screen.runOnUiThread { clock() })
        assertEquals(before + 1, reads)
    }
}
