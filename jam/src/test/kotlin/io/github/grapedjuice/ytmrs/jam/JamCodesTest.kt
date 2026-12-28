package io.github.grapedjuice.ytmrs.jam

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JamCodesTest {
    @Test
    fun codes() {
        repeat(50) {
            val c = JamCodes.new()
            assertEquals(6, c.length)
            assertTrue(c.all { it in JamCodes.ALPHABET })
            assertEquals(c, JamCodes.normalize(c))
            assertEquals(c, JamCodes.normalize("JM$c"))
        }
        assertEquals("ABC234", JamCodes.normalize(" abc-234 "))
        // The JM form, with or without its hyphen, any case.
        assertEquals("ABC234", JamCodes.normalize(" jmab-c234 "))
        assertEquals("ABC234", JamCodes.normalize("JMABC234"))
        // A plain code may start with JM itself.
        assertEquals("JMAB23", JamCodes.normalize("JMAB23"))
        assertEquals("JMAB23", JamCodes.normalize("JMJMAB23"))
        assertNull(JamCodes.normalize("XXAB-C234"))
        assertNull(JamCodes.normalize("JMAB-C23O"))
        assertNull(JamCodes.normalize("JMABC2345"))
        assertNull(JamCodes.normalize("ABC23O"))
        assertNull(JamCodes.normalize("ABC2345"))
        assertNull(JamCodes.normalize(""))
    }

    @Test
    fun shareLinkReadsBack() {
        assertEquals("https://aerimusic.app/jam/?c=ABC234", JamCodes.shareLink("ABC234"))
        assertEquals("ABC234", JamCodes.fromLink(JamCodes.shareLink("ABC234")))
    }

    @Test
    fun links() {
        for (link in listOf(
            "aeri://jam/ABC234",
            "aeri://jam/ABC234/",
            "AERI://JAM/abc234",
            "aeri://jam/?c=ABC234",
            "https://aerimusic.app/jam/?c=abc234",
            "https://aerimusic.app/jam?c=ABC234",
            "https://AeriMusic.app/jam/index.html?x=1&c=ABC234",
            "\"aeri://jam/ABC234\"",
            "  aeri://jam/abc-234#x ",
            "aeri://jam/JMAB-C234",
            "http://aerimusic.app/jam/?x=1&c=ABC234",
        )) {
            assertEquals("ABC234", JamCodes.fromLink(link), link)
        }
        for (link in listOf(
            "aeri://play/ABC234",
            "aeri://show",
            "aeri://jam/ABC23O",
            "https://aerimusic.app/jam/",
            "https://aerimusic.app/?c=ABC234",
            "https://aerimusic.app.evil.example/jam/?c=ABC234",
            "https://evil.example/aerimusic.app/jam/?c=ABC234",
            "aeri://jam/",
            "aeri://jam/ABC234/x",
            "ytm-rs://jam/ABC234",
            "https://grapedjuice.github.io/ytm-rs/jam/?c=ABC234",
            "https://aerimusic.app/other/?c=ABC234",
            "ABC234",
            "",
        )) {
            assertNull(JamCodes.fromLink(link), link)
        }
    }
}
