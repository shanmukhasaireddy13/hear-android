package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Segment
import io.github.grapedjuice.ytmrs.player.PartRules.Step
import kotlin.test.Test
import kotlin.test.assertEquals

class PartRulesTest {
    private val intro = Segment(0.0, 12.0, 200.0)
    private val talk = Segment(90.0, 100.0, 200.0)
    private val outro = Segment(180.0, 199.5, 200.0)
    private val all = listOf(intro, talk, outro)

    @Test fun `a part is skipped once playback is in it`() {
        assertEquals(Step.Skip(intro, 12.0), PartRules.next(all, 0.0, 200.0, 1f))
        assertEquals(Step.Skip(talk, 100.0), PartRules.next(all, 95.0, 200.0, 1f))
    }

    @Test fun `one nearly over is left to finish`() {
        assertEquals(Step.Wait(80_300), PartRules.next(all, 99.75, 200.0, 1f))
    }

    @Test fun `one that runs to the end ends the song`() {
        assertEquals(Step.Skip(outro, 199.95), PartRules.next(all, 180.0, 200.0, 1f))
    }

    @Test fun `it comes back when the next one begins, sooner when the song is faster`() {
        assertEquals(Step.Wait(40_050), PartRules.next(all, 50.0, 200.0, 1f))
        assertEquals(Step.Wait(20_050), PartRules.next(all, 50.0, 200.0, 2f))
        assertEquals(Step.Nothing, PartRules.next(listOf(intro), 50.0, 200.0, 1f))
    }

    @Test fun `parts marked on another cut are left alone`() {
        assertEquals(Step.Nothing, PartRules.next(all, 0.0, 240.0, 1f))
        assertEquals(Step.Skip(Segment(0.0, 5.0), 5.0), PartRules.next(listOf(Segment(0.0, 5.0)), 0.0, 240.0, 1f))
    }

    @Test fun `a part wanted back stays`() {
        assertEquals(Step.Wait(85_050), PartRules.next(all, 5.0, 200.0, 1f, left = setOf(intro)))
    }

    @Test fun `a loop picked inside a part is heard`() {
        assertEquals(Step.Wait(85_050), PartRules.next(all, 95.0, 200.0, 1f, loop = 92.0 to 120.0))
        assertEquals(Step.Skip(talk, 100.0), PartRules.next(all, 95.0, 200.0, 1f, loop = 60.0 to 120.0))
        assertEquals(Step.Skip(talk, 60.0), PartRules.next(all, 95.0, 200.0, 1f, loop = 60.0 to 98.0), "its end is in the part skipped")
    }

    @Test fun `with other sources only parts that say how long their video is count`() {
        val vague = Segment(1.0, 5.0)
        assertEquals(listOf(vague, talk), PartRules.trusted(listOf(vague, talk), onlyYouTube = true))
        assertEquals(listOf(talk), PartRules.trusted(listOf(vague, talk), onlyYouTube = false))
    }
}
