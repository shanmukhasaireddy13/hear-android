package io.github.grapedjuice.ytmrs.link

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LinkAddressTest {
    private fun at(vararg hosts: String) = hosts.map { LinkAddress(it) }

    @Test
    fun aComputerHasTheAddressesFoundAndThoseItLists() {
        assertEquals(at("192.168.1.210", "192.168.86.38"), LinkAddress.all(listOf("192.168.1.210"), "192.168.1.210,192.168.86.38", LinkAddress.PORT))
        // An older one lists none.
        assertEquals(at("192.168.1.210"), LinkAddress.all(listOf("192.168.1.210"), null, LinkAddress.PORT))
        // Only those of a home network, and on the port it says.
        assertEquals(
            listOf(LinkAddress("10.0.0.4", 4000), LinkAddress("172.31.0.1", 4000)),
            LinkAddress.all(listOf("8.8.8.8", "169.254.3.4"), " 10.0.0.4,172.32.0.1, 172.31.0.1:99,pc.local,,1.2.3", 4000),
        )
        assertEquals(LinkAddress.MOST, LinkAddress.all(emptyList(), (1..20).joinToString(",") { "10.0.0.$it" }, 4000).size)
    }

    @Test
    fun theOneThatWorkedIsFirstThenThoseNearby() {
        val all = at("192.168.1.210", "10.0.0.4", "192.168.86.38", "192.168.86.40")
        val near = { a: LinkAddress -> a.within("192.168.86.29", 24) }
        assertEquals(at("192.168.86.38", "192.168.86.40", "192.168.1.210", "10.0.0.4"), LinkAddress.ordered(all, null, near))
        assertEquals(at("10.0.0.4", "192.168.86.38", "192.168.86.40", "192.168.1.210"), LinkAddress.ordered(all, LinkAddress("10.0.0.4"), near))
        assertEquals(all, LinkAddress.ordered(all, null) { false })
    }

    @Test
    fun aNetworkIsAsLongAsItSays() {
        val a = LinkAddress("192.168.86.38")
        assertTrue(a.within("192.168.86.29", 24))
        assertFalse(a.within("192.168.86.29", 28))
        assertTrue(a.within("192.168.80.1", 20))
        assertFalse(a.within("192.168.87.1", 24))
        assertTrue(a.within("192.168.86.38", 32))
        assertFalse(a.within("fe80::1", 64))
    }
}
