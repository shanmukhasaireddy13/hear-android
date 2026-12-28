package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ResumePointsTest {
    private var points = emptyList<ResumePoint>()

    private fun note(id: String, at: Int, length: Int) {
        points = ResumePoints.note(points, id, at, length)
    }

    private fun at(id: String): Int? = points.firstOrNull { it.id == id }?.at

    @Test
    fun aLongSongLeftPartwayPicksUpThere() {
        note("ep", 1500, 3600)
        assertEquals(1500, at("ep"))
        // Left again later: from there.
        note("ep", 2000, 3600)
        assertEquals(2000, at("ep"))
        // Barely begun (skipped past): still from there.
        note("ep", 20, 3600)
        assertEquals(2000, at("ep"))
        // Played to (nearly) the end: from the top next time.
        note("ep", 3590, 3600)
        assertNull(at("ep"))
        note("ep", 1500, 3600)
        points = ResumePoints.forget(points, "ep")
        assertNull(at("ep"))
        // A song isn't long enough to come back to.
        note("song", 120, 240)
        assertNull(at("song"))
    }

    @Test
    fun onlyTheLatestAreKept() {
        for (i in 0..ResumePoints.KEPT) note(i.toString(), 600, ResumePoints.LONG)
        assertNull(at("0"))
        assertNotNull(at("1"))
        assertNotNull(at(ResumePoints.KEPT.toString()))
    }

    @Test
    fun theFileReadsBackAsTheDesktopWritesIt() {
        val kept = listOf(ResumePoint("a", 600), ResumePoint("b", 61))
        assertEquals("""[["a",600],["b",61]]""", ResumePoints.encode(kept).toString())
        assertEquals(kept, ResumePoints.decode(Json.parseToJsonElement("""[["a",600],["b",61]]""")))
        // What does not read costs only itself.
        assertEquals(listOf(ResumePoint("b", 61)), ResumePoints.decode(Json.parseToJsonElement("""[["a"],[1,2],["",5],["c",-1],["b",61],{}]""")))
        assertEquals(emptyList<ResumePoint>(), ResumePoints.decode(null))
    }

    @Test
    fun episodesOfAShowShareTheirSound() {
        val episode = Track("v1", "One", artists = listOf(Link("Radiolab", "MPSPPL1")))
        assertEquals("MPSPPL1", episode.soundKey)
        assertEquals("v2", Track("v2", "Song", artists = listOf(Link("Someone", "UC1"))).soundKey)
    }
}
