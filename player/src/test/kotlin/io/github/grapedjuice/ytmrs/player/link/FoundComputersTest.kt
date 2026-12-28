package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FoundComputersTest {
    private fun computer(name: String, id: String = "0123456789abcdef", host: String = "192.168.1.20") = FoundComputer(id, name, listOf(LinkAddress(host)))

    @Test
    fun `a computer with another name since is there once, with the new one`() {
        val here = FoundComputers()
        assertTrue(here.found("Old name", computer("Old name")))
        assertTrue(here.found("Laptop", computer("Laptop", "fedcba9876543210")))
        assertTrue(here.found("Desk PC", computer("Desk PC")))
        assertEquals(setOf("Desk PC", "Laptop"), here.all.map { it.name }.toSet())
        // The old name running out takes nothing away.
        assertTrue(here.gone("Old name"))
        assertEquals(setOf("Desk PC", "Laptop"), here.all.map { it.name }.toSet())
        assertTrue(here.gone("Desk PC"))
        assertEquals(listOf("Laptop"), here.all.map { it.name })
    }

    @Test
    fun `the same again is no news`() {
        val here = FoundComputers()
        here.found("Desk PC", computer("Desk PC"))
        assertFalse(here.found("Desk PC", computer("Desk PC")))
        assertFalse(here.gone("Laptop"))
        // One that has another address now, or one more, is.
        assertTrue(here.found("Desk PC", computer("Desk PC", host = "192.168.1.30")))
        assertEquals(listOf("192.168.1.30", "192.168.1.20"), here.all.single().addresses.map { it.host })
        // Either of them again is not.
        assertFalse(here.found("Desk PC", computer("Desk PC")))
        assertFalse(here.found("Desk PC", computer("Desk PC", host = "192.168.1.30")))
        // Another computer by that name has only its own.
        assertTrue(here.found("Desk PC", computer("Desk PC", "fedcba9876543210", "192.168.1.40")))
        assertEquals(listOf("192.168.1.40"), here.all.single().addresses.map { it.host })
    }
}
