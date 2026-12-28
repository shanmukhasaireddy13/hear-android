package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkStoreTest {
    private val key = ByteArray(32) { it.toByte() }

    private fun read(text: String) = LinkStore.read(text.toByteArray())

    @Test
    fun `computers come back as they were saved`() {
        val a = Computer("0123456789abcdef", "STUDIO-PC", listOf(LinkAddress("192.168.1.20")), added = 1_766_500_000_000, shareSources = true)
        val b = Computer("fedcba9876543210", "Laptop", listOf(LinkAddress("10.0.2.2", 26600), LinkAddress("10.0.2.3", 26600), LinkAddress("192.168.1.4")), added = 5)
        val back = read(LinkStore.write(listOf(Kept(a, key), Kept(b, key.reversedArray()))))
        assertEquals(listOf(a, b), back.map { it.computer })
        assertArrayEquals(key, back[0].key)
        assertArrayEquals(key.reversedArray(), back[1].key)
    }

    @Test
    fun `sharing sources is off unless it was switched on`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")))
        assertFalse(LinkStore.write(listOf(Kept(c, key))).contains("share_sources"))
        assertFalse(read(LinkStore.write(listOf(Kept(c, key)))).single().computer.shareSources)
    }

    @Test
    fun `sources are kept the same since both share them, and the rest since it was paired`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")), added = 1_000)
        assertEquals(1_000, c.since("hidden"))
        // Not shared on either side, on one, and then on both.
        assertEquals(0, c.met(setOf("hidden"), setOf("hidden"), 2_000).sourcesSince)
        assertEquals(0, c.met(setOf("sources"), emptySet(), 2_000).sourcesSince)
        val on = c.copy(shareSources = true)
        assertEquals(0, on.met(setOf("hidden"), emptySet(), 2_000).sourcesSince)
        val both = on.met(setOf("sources"), setOf("sources"), 3_000)
        assertEquals(3_000, both.since("sources"))
        assertEquals(1_000, both.since("hidden"))
        assertEquals(listOf(both), read(LinkStore.write(listOf(Kept(both, key)))).map { it.computer })
        // It goes on in the next session, also when they are not read here yet.
        assertEquals(both, both.met(setOf("sources"), setOf("sources"), 4_000))
        assertEquals(both, both.met(setOf("sources"), emptySet(), 4_000))
        // Not once the computer had it off: what went there in between says nothing here.
        val off = both.met(setOf("hidden"), emptySet(), 4_000)
        assertEquals(5_000, off.met(setOf("sources"), setOf("sources"), 5_000).since("sources"))
        assertEquals(6_000, both.copy(added = 6_000).since("sources"))
    }

    @Test
    fun `a pairing is never from later than now`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")), added = 9_000, shareSources = true, sourcesSince = 9_500)
        assertEquals(c, c.asOf(10_000))
        assertEquals(c.copy(added = 5_000, sourcesSince = 5_000), c.asOf(5_000))
    }

    @Test
    fun `what cannot be read is left out, and the rest stays`() {
        val good = """{"id":"0123456789abcdef","name":"PC","key":"AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=","host":"192.168.1.20"}"""
        val list = read("""[{"id":"nope"},{"id":"0123456789abcdef","key":"AAEC","host":"192.168.1.20"},$good,7]""")
        assertEquals(listOf("PC"), list.map { it.computer.name })
        assertEquals(LinkAddress.PORT, list.single().computer.addresses.single().port)
        assertTrue(read("not json").isEmpty())
        assertTrue(read("{}").isEmpty())
    }

    @Test
    fun `retries slow down and then stop`() {
        assertEquals(listOf<Long?>(1_000, 2_000, 5_000, 10_000, null, null), (0..5).map { LinkRetries.after(it, used = false) })
        assertNull(LinkRetries.after(100, used = false))
        // The one in use is tried on and on, and looked for too once it is not where it was.
        assertEquals(listOf<Long?>(1_000, 10_000, 30_000, 30_000), listOf(0, 3, 4, 100).map { LinkRetries.after(it, used = true) })
    }
}
