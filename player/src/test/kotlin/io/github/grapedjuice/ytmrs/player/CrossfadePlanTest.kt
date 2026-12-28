package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.player.CrossfadePlan.Step
import kotlin.test.Test
import kotlin.test.assertEquals

class CrossfadePlanTest {
    private fun at(ms: Long, length: Long = 6_000, speed: Float = 1f) = CrossfadePlan.step(length, ms, 200_000, speed)

    @Test fun `it waits until the next song has to be ready`() {
        assertEquals(Step.Wait(184_000), at(0))
        assertEquals(Step.Wait(1), at(183_999))
        assertEquals(Step.Prepare(10_000), at(184_000))
        assertEquals(Step.Prepare(1), at(193_999))
    }

    @Test fun `it starts when the fade fits what is left`() {
        assertEquals(Step.Start(5_900), at(194_000), "silent a moment before the very end")
        assertEquals(Step.Start(2_900), at(197_000), "late, it is shorter")
    }

    @Test fun `too late there is none`() {
        assertEquals(Step.None, at(199_000))
        assertEquals(Step.None, at(200_500))
        assertEquals(Step.None, at(0, length = 0))
    }

    @Test fun `stopping at the end of the song takes the fade back, and going on brings it again`() {
        val join = SongJoin(secs = 6, current = FadeSide(3, "a", 200_000), next = FadeSide(4, "b", 180_000))
        assertEquals(Step.Prepare(5_000), at(189_000, length = Fades.length(join)))
        assertEquals(Step.None, at(189_000, length = Fades.length(join.copy(stopsAtEnd = true))))
    }

    @Test fun `a faster song gets there sooner`() {
        // 100 s of the song left before a fade of 12 s of it: 50 s at twice the speed.
        assertEquals(Step.Wait(40_000), at(88_000, length = 12_000, speed = 2f))
    }
}
