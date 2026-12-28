package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadioRulesTest {
    private fun songs(vararg ids: String) = ids.map { Track(id = it, title = it) }

    @Test fun `songs heard or queued already are left out, and none comes twice`() {
        val fresh = RadioRules.fresh(songs("a", "b", "c", "b", "d"), setOf("a", "d")) { false }
        assertEquals(listOf("b", "c"), fresh.map { it.id })
    }

    @Test fun `barred songs are left out`() {
        assertEquals(listOf("a"), RadioRules.fresh(songs("a", "b"), emptySet()) { it.id == "b" }.map { it.id })
    }

    @Test fun `it asks when autoplay's songs run out`() {
        fun wants(autoplay: Boolean = true, repeat: Boolean = false, guest: Boolean = false, toCome: Int = RadioRules.LOW, lastIsAuto: Boolean = true) =
            RadioRules.wants(autoplay, repeat, guest, toCome, lastIsAuto)
        assertTrue(wants())
        assertTrue(wants(toCome = 0))
        assertFalse(wants(toCome = RadioRules.LOW + 1))
        assertFalse(wants(autoplay = false))
        assertFalse(wants(repeat = true), "the queue starts over")
        assertFalse(wants(guest = true), "the host's queue")
        assertFalse(wants(lastIsAuto = false), "an album ends where it ends")
    }
}
