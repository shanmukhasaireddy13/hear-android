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
        val a = Computer("0123456789abcdef", "STUDIO-PC", listOf(LinkAddress("192.168.1.20")), added = 1_766_500_000_000, shareSources = true, sharePlays = true, playsSince = 1_766_500_001_000, shareSettings = true, settingsSince = 1_766_500_002_000)
        val b = Computer("fedcba9876543210", "Laptop", listOf(LinkAddress("10.0.2.2", 26600), LinkAddress("10.0.2.3", 26600), LinkAddress("192.168.1.4")), added = 5)
        val back = read(LinkStore.write(listOf(Kept(a, key), Kept(b, key.reversedArray()))))
        assertEquals(listOf(a, b), back.map { it.computer })
        assertArrayEquals(key, back[0].key)
        assertArrayEquals(key.reversedArray(), back[1].key)
    }

    @Test
    fun `sharing sources, plays and settings is off unless they were switched on`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")))
        val written = LinkStore.write(listOf(Kept(c, key)))
        assertFalse(written.contains("share_sources"))
        assertFalse(written.contains("share_plays"))
        assertFalse(written.contains("share_settings"))
        val back = read(written).single().computer
        assertFalse(back.shareSources)
        assertFalse(back.sharePlays)
        assertFalse(back.shareSettings)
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
    fun `the plays are kept the same since both share them, as the sources are`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")), added = 1_000, sharePlays = true)
        assertEquals(1_000, c.since("plays"))
        assertEquals(0, c.met(setOf("plays"), emptySet(), 2_000).playsSince)
        val both = c.met(setOf("plays"), setOf("plays"), 3_000)
        assertEquals(3_000, both.since("plays"))
        assertEquals(listOf(both), read(LinkStore.write(listOf(Kept(both, key)))).map { it.computer })
        // It goes on in the next session, and not once the computer had it off.
        assertEquals(both, both.met(setOf("plays"), setOf("plays"), 4_000))
        assertEquals(5_000, both.met(setOf("hidden"), emptySet(), 4_000).met(setOf("plays"), setOf("plays"), 5_000).since("plays"))
        // What the sources are is its own: not shared, they are as the pairing left them.
        assertEquals(1_000, both.since("sources"))
    }

    @Test
    fun `the settings are kept the same since both share them, and anew once they were not`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")), added = 1_000, shareSettings = true)
        // An older computer has no such thing.
        assertEquals(0, c.met(setOf("hidden"), setOf("hidden"), 2_000).settingsSince)
        val both = c.met(setOf("settings"), setOf("settings"), 3_000)
        assertEquals(3_000, both.since("settings"))
        assertEquals(both, both.met(setOf("settings"), setOf("settings"), 4_000))
        val again = both.copy(shareSettings = false).met(setOf("settings"), emptySet(), 4_000).copy(shareSettings = true)
        assertEquals(5_000, again.met(setOf("settings"), setOf("settings"), 5_000).since("settings"))
        assertEquals(1_000, both.since("hidden"))
    }

    @Test
    fun `a pairing is never from later than now`() {
        val c = Computer("0123456789abcdef", "PC", listOf(LinkAddress("192.168.1.20")), added = 9_000, shareSources = true, sourcesSince = 9_500, sharePlays = true, playsSince = 9_600, settingsSince = 9_700)
        assertEquals(c, c.asOf(10_000))
        assertEquals(c.copy(added = 5_000, sourcesSince = 5_000, playsSince = 5_000, settingsSince = 5_000), c.asOf(5_000))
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
