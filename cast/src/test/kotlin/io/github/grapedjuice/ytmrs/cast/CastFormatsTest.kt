/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Opus where the receiver says it plays it, AAC otherwise. */
class CastFormatsTest {
    private val tv = FormatSupport.Listed(setOf("audio/mpeg", "audio/x-m4a", "audio/flac"))

    @Test
    fun `types are matched across their spellings`() {
        assertTrue(CastFormats.plays(setOf("audio/x-m4a"), "audio/mp4"))
        assertTrue(CastFormats.plays(setOf("video/mp4"), "audio/mp4"))
        assertTrue(CastFormats.plays(setOf("audio/x-matroska"), "audio/webm; codecs=\"opus\""))
        assertTrue(CastFormats.plays(setOf("video/webm"), "audio/webm"))
        assertTrue(CastFormats.plays(setOf("audio/mp3"), "audio/mpeg"))
        assertTrue(CastFormats.plays(setOf("audio/x-flac"), "audio/flac"))
        assertFalse(CastFormats.plays(setOf("audio/ogg"), "audio/webm"))
        assertFalse(CastFormats.plays(setOf("audio/aac"), "audio/mp4"))
        assertFalse(CastFormats.plays(setOf("audio/mpeg"), "application/octet-stream"))
    }

    @Test
    fun `opus goes as it is where it is listed, as AAC where only MP4 is`() {
        val webmTv = FormatSupport.Listed(setOf("audio/webm", "audio/mp4"))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(webmTv, "audio/webm", canFetchAac = true))
        assertEquals(FormatChoice.Aac, CastFormats.choose(tv, "audio/webm", canFetchAac = true))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(tv, "audio/mp4", canFetchAac = true))
    }

    @Test
    fun `a local file goes as it is or not at all`() {
        assertEquals(FormatChoice.AsIs, CastFormats.choose(tv, "audio/flac", canFetchAac = false))
        assertEquals(FormatChoice.Unplayable("audio/ogg"), CastFormats.choose(tv, "audio/ogg", canFetchAac = false))
        assertEquals(FormatChoice.Unplayable("audio/webm"), CastFormats.choose(tv, "audio/webm", canFetchAac = false))
    }

    @Test
    fun `a renderer that takes neither our type nor MP4 cannot be sent the song`() {
        val mp3Only = FormatSupport.Listed(setOf("audio/mpeg"))
        assertEquals(FormatChoice.Unplayable("audio/webm"), CastFormats.choose(mp3Only, "audio/webm; codecs=\"opus\"", canFetchAac = true))
    }

    @Test
    fun `a receiver that said nothing gets AAC, and one retry as AAC when only the song as it is could be sent`() {
        val unknown = FormatSupport.Unknown
        assertEquals(FormatChoice.Aac, CastFormats.choose(unknown, "audio/webm", canFetchAac = true))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(unknown, "audio/webm", canFetchAac = false))
        assertTrue(CastFormats.retryAsAac(unknown, FormatChoice.AsIs, "audio/webm", canFetchAac = true))
        assertFalse(CastFormats.retryAsAac(unknown, FormatChoice.Aac, "audio/webm", canFetchAac = true))
        assertFalse(CastFormats.retryAsAac(unknown, FormatChoice.AsIs, "audio/mp4", canFetchAac = true))
        assertFalse(CastFormats.retryAsAac(unknown, FormatChoice.AsIs, "audio/webm", canFetchAac = false))
        // A renderer that takes no AAC has nothing to retry with.
        assertFalse(CastFormats.retryAsAac(FormatSupport.Listed(setOf("audio/webm", "audio/flac")), FormatChoice.AsIs, "audio/webm", canFetchAac = true))
    }

    @Test
    fun `a type a receiver failed goes as AAC from then on, where it takes AAC`() {
        val refused = setOf("audio/webm")
        assertEquals(FormatChoice.Aac, CastFormats.choose(FCast.PLAYS, "audio/webm; codecs=\"opus\"", canFetchAac = true, refused = refused))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(FCast.PLAYS, "audio/mp4", canFetchAac = true, refused = refused))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(FCast.PLAYS, "audio/flac", canFetchAac = true, refused = refused))
        // A song with no AAC copy has only itself to send.
        assertEquals(FormatChoice.AsIs, CastFormats.choose(FCast.PLAYS, "audio/webm", canFetchAac = false, refused = refused))
        // A receiver that takes no AAC keeps getting the song as it is.
        assertEquals(FormatChoice.AsIs, CastFormats.choose(FormatSupport.Listed(setOf("audio/webm")), "audio/webm", canFetchAac = true, refused = refused))
    }

    @Test
    fun `a TV that lists Matroska but fails Opus gets one retry as AAC, then AAC from the start`() {
        val tv = FormatSupport.Listed(setOf("video/x-matroska", "video/mp4", "audio/mpeg"))
        val opus = "audio/webm; codecs=\"opus\""
        assertEquals(FormatChoice.AsIs, CastFormats.choose(tv, opus, canFetchAac = true))
        assertTrue(CastFormats.retryAsAac(tv, FormatChoice.AsIs, opus, canFetchAac = true))
        val refused = setOf("audio/webm")
        assertEquals(FormatChoice.Aac, CastFormats.choose(tv, opus, canFetchAac = true, refused = refused))
        // A file on the phone has only itself, and AAC is not sent twice.
        assertFalse(CastFormats.retryAsAac(tv, FormatChoice.AsIs, opus, canFetchAac = false))
        assertFalse(CastFormats.retryAsAac(tv, FormatChoice.Aac, opus, canFetchAac = true))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(tv, opus, canFetchAac = false, refused = refused))
    }

    @Test
    fun `a renderer that names AAC only by its bare names gets AAC in MP4`() {
        val speaker = FormatSupport.Listed(setOf("audio/mpeg", "audio/aac", "audio/x-ms-wma"))
        assertEquals(FormatChoice.Aac, CastFormats.choose(speaker, "audio/webm; codecs=\"opus\"", canFetchAac = true))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(speaker, "audio/mp4", canFetchAac = true))
        assertEquals(FormatChoice.AsIs, CastFormats.choose(speaker, "audio/mp4", canFetchAac = false))
        assertEquals(FormatChoice.Unplayable("audio/webm"), CastFormats.choose(speaker, "audio/webm", canFetchAac = false))
        for (name in listOf("audio/x-aac", "audio/aacp", "audio/vnd.dlna.adts")) {
            assertEquals(name, FormatChoice.Aac, CastFormats.choose(FormatSupport.Listed(setOf(name)), "audio/webm", canFetchAac = true))
        }
    }

    @Test
    fun `the track is described in the receiver's own words`() {
        assertEquals("audio/x-m4a", CastFormats.spelling(setOf("audio/mpeg", "audio/x-m4a"), "audio/mp4"))
        assertEquals("audio/aac", CastFormats.spelling(setOf("audio/mpeg", "audio/aac"), "audio/mp4"))
        assertEquals("video/x-matroska", CastFormats.spelling(setOf("video/x-matroska"), "audio/webm; codecs=\"opus\""))
        assertEquals("audio/mp4", CastFormats.spelling(setOf("audio/mp4", "audio/aac"), "audio/mp4"))
        assertEquals("audio/flac", CastFormats.spelling(setOf("audio/mpeg"), "audio/flac"))
    }

    @Test
    fun `AAC is asked for at once where Opus and FLAC are not played`() {
        assertTrue(CastFormats.aacFirst(FormatSupport.Unknown))
        assertTrue(CastFormats.aacFirst(FormatSupport.Listed(setOf("audio/mpeg", "audio/mp4"))))
        assertFalse(CastFormats.aacFirst(FormatSupport.Listed(setOf("audio/webm", "audio/mp4"))))
        assertFalse(CastFormats.aacFirst(FormatSupport.Listed(setOf("audio/flac", "audio/mp4"))))
        // Nothing we can fetch is played: the song as it is decides.
        assertFalse(CastFormats.aacFirst(FormatSupport.Listed(setOf("audio/mpeg"))))
        assertFalse(CastFormats.aacFirst(FCast.PLAYS))
    }
}
