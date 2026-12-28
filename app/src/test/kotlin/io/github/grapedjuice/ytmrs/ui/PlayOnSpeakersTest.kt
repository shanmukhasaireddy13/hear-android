package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.cast.CastDevice
import io.github.grapedjuice.ytmrs.cast.CastProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayOnSpeakersTest {
    private fun device(id: String, name: String, protocol: CastProtocol = CastProtocol.DLNA, model: String? = null) =
        CastDevice(protocol, id, name, "192.168.1.20", 8009, model = model)

    private val tv = device("tv", "Living room")
    private val speaker = device("speaker", "Kitchen", CastProtocol.CHROMECAST)

    @Test
    fun theListStaysAsFoundWhileItHasTheOneInUse() {
        assertEquals(listOf(speaker, tv), withCurrent(listOf(speaker, tv), tv))
        assertEquals(listOf(speaker, tv), withCurrent(listOf(speaker, tv), null))
        // Found again under another address, it is still the same one.
        val moved = tv.copy(host = "192.168.1.30")
        assertEquals(listOf(moved), withCurrent(listOf(moved), tv))
    }

    @Test
    fun theOneInUseIsListedWhenTheSearchDoesNotHaveIt() {
        assertEquals(listOf(tv), withCurrent(emptyList(), tv))
        assertEquals(listOf(tv, speaker), withCurrent(listOf(speaker), tv))
        // The same id in another protocol is another device.
        val other = device("tv", "Living room", CastProtocol.FCAST)
        assertEquals(listOf(tv, other), withCurrent(listOf(other), tv))
    }

    @Test
    fun aDeviceIsDescribedByItsModelOrHowItIsPlayedOn() {
        assertEquals("BRAVIA 4K", deviceDetail(device("a", "Living room", model = "BRAVIA 4K")))
        assertEquals("DLNA", deviceDetail(device("a", "Living room")))
        assertEquals("DLNA", deviceDetail(device("a", "BRAVIA 4K", model = "BRAVIA 4K")))
        assertEquals("FCast", deviceDetail(device("a", "TV", CastProtocol.FCAST, model = " ")))
        assertEquals("Chromecast", deviceDetail(speaker))
    }
}
