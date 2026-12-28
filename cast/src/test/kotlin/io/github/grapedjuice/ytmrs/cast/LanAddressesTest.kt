package io.github.grapedjuice.ytmrs.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class LanAddressesTest {
    private fun address(literal: String): InetAddress = InetAddress.getByName(literal)

    private fun pick(vararg literals: String) = LanAddresses.pick(literals.map(::address))

    @Test
    fun `the Wi-Fi address picked is IPv4 first, or else a unique local IPv6 one`() {
        assertEquals(address("192.168.1.20"), pick("fe80::1", "2a01:e0a::5", "192.168.1.20"))
        assertEquals(address("fd12:3456::5"), pick("fe80::1", "2a01:e0a::5", "fd12:3456::5"))
        assertEquals(address("192.168.1.20"), pick("fd12:3456::5", "192.168.1.20"))
    }

    @Test
    fun `an address the internet could reach is never picked, nor one no receiver could`() {
        assertNull(pick("fe80::1", "2a01:e0a::5"))
        assertNull(pick("127.0.0.1", "::1", "fe80::1", "169.254.3.4", "0.0.0.0", "224.0.0.1"))
        assertNull(pick())
    }
}
