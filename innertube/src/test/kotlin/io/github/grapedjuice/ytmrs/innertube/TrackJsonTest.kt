package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TrackJsonTest {
    @Test
    fun aTrackComesBackAsItWent() {
        val t = Track(
            id = "abc", title = "Paper Lanterns", artists = listOf(Link("Hana Okabe", "UC1"), Link("Guest")),
            album = Link("Lanterns", "MPRE1"), duration = 215, thumbs = listOf(Thumb("https://i/1", 60, 60)),
            musicVideo = true, explicit = true,
        )
        assertEquals(t, TrackJson.decode(TrackJson.read(TrackJson.write(TrackJson.encode(t)))))
        assertEquals(listOf(t, Track("x", "")), TrackJson.decodeList(TrackJson.encodeList(listOf(t, Track("x", "")))))
    }

    @Test
    fun withoutAnIdThereIsNoTrack() {
        assertNull(TrackJson.decode(TrackJson.read("""{"title":"x"}""")))
        assertNull(TrackJson.read("{"))
    }
}
