package io.github.grapedjuice.ytmrs.player

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PartVolumeTest {
    /** What the phone's player was set to, in order. */
    private val phone = mutableListOf<Float>()
    private val volume = PartVolume { phone += it }

    @Test
    fun onThePhoneItIsWhatWasAskedTimesTheFade() {
        assertTrue(volume.ask(0.5f))
        volume.gain = 0.5f
        assertEquals(listOf(0.5f, 0.25f), phone)
    }

    @Test
    fun theSameVolumeAgainIsNoChange() {
        volume.ask(0.5f)
        assertFalse(volume.ask(0.5f))
        assertEquals(listOf(0.5f), phone)
    }

    @Test
    fun outOfRangeIsHeldWithin() {
        volume.ask(3f)
        volume.ask(-1f)
        volume.gain = 2f
        assertEquals(0f, volume.asked)
        assertEquals(1f, volume.gain)
    }

    @Test
    fun whileCastingNothingAPartAsksForGoesAnywhere() {
        volume.ask(0.8f)
        volume.elsewhere = true
        phone.clear()
        // Loudness leveling for the next song, a fade on pause or of the sleep timer, a fade between songs.
        volume.ask(0.3f)
        for (step in 10 downTo 0) volume.ask(0.3f * step / 10)
        for (step in 10 downTo 0) volume.gain = step / 10f
        assertEquals(emptyList(), phone)
    }

    @Test
    fun backOnThePhoneTheLastWordCounts() {
        volume.elsewhere = true
        phone.clear()
        volume.gain = 0f
        volume.ask(0.4f)
        volume.gain = 1f
        volume.elsewhere = false
        assertEquals(listOf(0.4f), phone)
    }
}
