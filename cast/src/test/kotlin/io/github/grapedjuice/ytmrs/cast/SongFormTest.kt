package io.github.grapedjuice.ytmrs.cast

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SongFormTest {
    private val asked = mutableListOf<Boolean>()

    /** A song that is [asIs], and can be had as AAC unless [aac] is off. */
    private fun form(support: FormatSupport, asIs: String = "audio/webm", aac: Boolean = true, refused: Set<String> = emptySet()): SongForm {
        asked.clear()
        return SongForm.of(support, refused) { wantsAac ->
            asked += wantsAac
            when {
                !wantsAac -> CastOffer("http://192.168.1.2:1/c/a/song", asIs, 10)
                aac -> CastOffer("http://192.168.1.2:1/c/b/song", CastFormats.AAC_MIME, 10)
                else -> throw CastUnavailableException("offline")
            }
        }
    }

    @Test
    fun `a receiver that says nothing gets AAC, and only that is looked up`() {
        val form = form(FormatSupport.Unknown)
        assertEquals(FormatChoice.Aac, form.choice)
        assertEquals(CastFormats.AAC_MIME, form.offer.mimeType)
        assertEquals(listOf(true), asked)
    }

    @Test
    fun `with no AAC to be had it gets the song as it is, and there is nothing to retry with`() {
        val form = form(FormatSupport.Unknown, aac = false)
        assertEquals(FormatChoice.AsIs, form.choice)
        assertEquals("audio/webm", form.offer.mimeType)
        assertTrue(form.noAac)
        assertEquals(listOf(true, false), asked)
    }

    @Test
    fun `Opus goes as it is to a receiver that lists it`() {
        val form = form(FormatSupport.Listed(setOf("audio/webm", "audio/mp4")))
        assertEquals(FormatChoice.AsIs, form.choice)
        assertFalse(form.noAac)
        assertEquals(listOf(false), asked)
    }

    @Test
    fun `FLAC goes as it is to a receiver that lists it, and as AAC to one that does not`() {
        assertEquals(FormatChoice.AsIs, form(FormatSupport.Listed(setOf("audio/x-flac", "audio/mp4")), "audio/flac").choice)
        assertEquals(FormatChoice.Aac, form(FormatSupport.Listed(setOf("audio/mp4")), "audio/flac").choice)
    }

    @Test
    fun `a type it failed before goes as AAC, and is remembered as what the song was`() {
        val form = form(FormatSupport.Listed(setOf("audio/webm", "audio/mp4")), refused = setOf("audio/webm"))
        assertEquals(FormatChoice.Aac, form.choice)
        assertEquals("audio/webm", form.mimeType)
        assertEquals(CastFormats.AAC_MIME, form.offer.mimeType)
    }

    @Test
    fun `a receiver that plays neither is told apart, with what it does play`() {
        val e = assertFailsWith<CastUnavailableException> { form(FormatSupport.Listed(setOf("audio/L16", "audio/mpeg"))) }
        assertTrue("audio/webm" in e.message!! && "audio/mpeg" in e.message!!, e.message)
        assertFailsWith<CastUnavailableException> { form(FormatSupport.Listed(setOf("audio/mp4")), aac = false) }
    }

    @Test
    fun `a song that can't be had at all says so`() {
        assertFailsWith<CastUnavailableException> { SongForm.of(FormatSupport.Unknown, emptySet()) { throw CastUnavailableException("offline") } }
    }

    @Test
    fun `after a song comes the next, held paused where the sleep timer stops`() {
        assertEquals(AfterSong.GO_ON, AfterSong.of(hasNext = true, stopsHere = false))
        assertEquals(AfterSong.GO_ON_PAUSED, AfterSong.of(hasNext = true, stopsHere = true))
        assertEquals(AfterSong.END, AfterSong.of(hasNext = false, stopsHere = false))
        assertEquals(AfterSong.END, AfterSong.of(hasNext = false, stopsHere = true))
    }

    @Test
    fun `the volume goes both ways without drifting`() {
        for (steps in 0..CastVolume.MAX) assertEquals(steps, CastVolume.toSteps(CastVolume.toLevel(steps)))
        assertEquals(100, CastVolume.toSteps(1.7f))
        assertEquals(0f, CastVolume.toLevel(-5))
    }
}
