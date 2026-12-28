package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AbRulesTest {
    private val none = AbLoop("song")

    @Test fun `it repeats once it has an end`() {
        val started = AbRules.startAt(none, 30.0)
        assertNull(AbRules.stretch(started))
        assertEquals(30.0 to 45.0, AbRules.stretch(AbRules.endAt(started, 45.0)))
    }

    @Test fun `an end alone repeats from the beginning`() {
        assertEquals(0.0 to 45.0, AbRules.stretch(AbRules.endAt(none, 45.0)))
    }

    @Test fun `a new start past the end drops the end`() {
        val l = AbLoop("song", 10.0, 20.0)
        assertEquals(AbLoop("song", 15.0, 20.0), AbRules.startAt(l, 15.0))
        assertEquals(AbLoop("song", 19.0, null), AbRules.startAt(l, 19.0), "too close to it")
        assertEquals(AbLoop("song", 50.0, null), AbRules.startAt(l, 50.0))
        assertEquals(AbLoop("song", 0.0, 20.0), AbRules.startAt(l, -3.0))
    }

    @Test fun `a new end before the start goes from the beginning`() {
        val l = AbLoop("song", 30.0, 40.0)
        assertEquals(AbLoop("song", 0.0, 20.0), AbRules.endAt(l, 20.0))
        assertEquals(AbLoop("song", 0.0, 31.0), AbRules.endAt(l, 31.0), "too close to it")
        assertEquals(AbLoop("song", 0.0, null), AbRules.endAt(l, 1.0), "too short to repeat")
    }

    @Test fun `an end keeps clear of the end of the song`() {
        val latest = AbRules.latest(200.0, 2f)
        assertEquals(199.0, latest)
        assertEquals(199.0, AbRules.endAt(AbLoop("song", 100.0), 200.0, latest).end)
        val late = AbLoop("song", 197.5)
        assertEquals(late, AbRules.endAt(late, 200.0, latest), "nothing changes when that is too close to the start")
    }

    @Test fun `a speed set later moves the end, or stops the repeating`() {
        val l = AbLoop("song", 197.0, 199.4)
        assertEquals(197.0 to 199.4, AbRules.stretch(l, AbRules.latest(200.0, 1f)))
        assertEquals(197.0 to 199.0, AbRules.stretch(l, AbRules.latest(200.0, 2f)))
        assertNull(AbRules.stretch(l, AbRules.latest(200.0, 3f)))
    }
}
