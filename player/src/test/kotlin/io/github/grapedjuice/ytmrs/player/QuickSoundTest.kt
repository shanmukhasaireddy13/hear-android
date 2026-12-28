package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QuickSoundTest {
    @Test
    fun oneIsInOnceItsSettingsAre() {
        val usual = TempoSound(room = RoomSize.BigHall)
        assertNull(QuickSound.of(usual))
        for (q in QuickSound.entries) assertEquals(q, QuickSound.of(q.over(usual)))
        // One into the other.
        assertEquals(QuickSound.SpedUp, QuickSound.of(QuickSound.SpedUp.over(QuickSound.SlowedReverb.over(usual))))
        // Moved on from there, it is one's own.
        assertNull(QuickSound.of(QuickSound.SlowedReverb.over(usual).copy(reverb = 45)))
        assertNull(QuickSound.of(QuickSound.SpedUp.over(usual).copy(transpose = 1)))
    }

    /** Sped up has no reverb: the room picked for it is left alone. */
    @Test
    fun theRoomStaysWhereItIsNotHeard() {
        assertEquals(RoomSize.BigHall, QuickSound.SpedUp.over(TempoSound(room = RoomSize.BigHall)).room)
        assertEquals(RoomSize.Hall, QuickSound.SlowedReverb.over(TempoSound(room = RoomSize.BigHall)).room)
    }
}
