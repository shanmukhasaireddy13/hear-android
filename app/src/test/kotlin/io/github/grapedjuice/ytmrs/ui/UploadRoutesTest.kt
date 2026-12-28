package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Link
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UploadRoutesTest {
    @Test
    fun uploadLinksOpenTheirOwnPages() {
        val album = "FEmusic_library_privately_owned_release_detailb_po_abc"
        val artist = "FEmusic_library_privately_owned_artist_detaila_po_def"
        assertEquals(Route.Album(album, "Mine"), routeFor(Link("Mine", album)))
        assertEquals(Route.Artist(artist, "Me"), routeFor(Link("Me", artist)))
        // The uploads list itself is not a page a link opens.
        assertNull(routeFor(Link("Uploads", "FEmusic_library_privately_owned_tracks")))
        // Ordinary links are unchanged.
        assertEquals(Route.Album("MPREb_1", "A"), routeFor(Link("A", "MPREb_1")))
    }
}
