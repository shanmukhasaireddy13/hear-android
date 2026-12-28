package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class QueueStoreTest {
    private fun t(id: String) = Track(id, "Song $id", listOf(Link("Artist", "UC$id")), album = Link("Album", "MPRE$id"), duration = 200)

    @Test
    fun aQueueComesBackAsItWasSaved() {
        val q = SavedQueue(
            listOf(SavedItem(t("a"), Origin.Context), SavedItem(t("b"), Origin.User), SavedItem(t("c"), Origin.Auto)),
            index = 1, positionMs = 61_500, shuffle = true, repeatMode = 2,
            source = PlaySource(SourceKind.Album, "Thriller", "MPREx"),
        )
        val back = QueueJson.decode(TrackJson.read(TrackJson.write(QueueJson.encode(q))))
        assertEquals(q, back)
    }

    @Test
    fun aSongWithoutALengthIsSavedWithThePlayers() {
        val card = t("a").copy(duration = null)
        assertEquals(213, card.withLength(213_904).duration)
        // Not known yet: the player says so with the smallest number there is.
        assertNull(card.withLength(Long.MIN_VALUE + 1).duration)
        assertNull(card.withLength(0).duration)
        // The song's own stays.
        assertEquals(200, t("a").withLength(213_904).duration)
        val saved = SavedQueue(listOf(SavedItem(card.withLength(213_904), Origin.Context)), index = 0, positionMs = 29_000)
        val back = QueueJson.decode(TrackJson.read(TrackJson.write(QueueJson.encode(saved))))!!
        assertEquals(213, back.items.single().track.duration)
        assertEquals(29_000L, back.positionMs)
    }

    @Test
    fun aQueueSavedWithoutLengthsStillComesBack() {
        val back = QueueJson.decode(TrackJson.read("""{"v":1,"index":0,"position":29000,"items":[{"track":{"id":"a","title":"A"},"origin":"Context"}]}"""))!!
        assertNull(back.items.single().track.duration)
        assertEquals(29_000L, back.positionMs)
    }

    @Test
    fun nothingSavedOrEmptyIsNothingToRestore() {
        assertNull(QueueJson.decode(null))
        assertNull(QueueJson.decode(TrackJson.read("""{"v":1,"index":0,"items":[]}""")))
        assertNull(QueueJson.decode(TrackJson.read("not json")))
    }

    @Test
    fun aBadIndexStaysInTheQueue() {
        val back = QueueJson.decode(TrackJson.read("""{"index":9,"position":-5,"items":[{"track":{"id":"a","title":"A"},"origin":"Weird"}]}"""))!!
        assertEquals(0, back.index)
        assertEquals(0L, back.positionMs)
        assertEquals(Origin.Context, back.items.single().origin)
    }

    @Test
    fun aLongQueueKeepsThePlaceInIt() {
        val items = (0 until 1200).map { SavedItem(t("s$it"), Origin.Auto) }
        val back = QueueJson.decode(QueueJson.encode(SavedQueue(items, index = 300, positionMs = 0)))!!
        assertEquals(QueueJson.MAX_ITEMS, back.items.size)
        // Still on the same song, with some of what came before it.
        assertEquals("s300", back.items[back.index].track.id)
        assertEquals(50, back.index)
        // Near the end, the last songs are all kept.
        val end = QueueJson.decode(QueueJson.encode(SavedQueue(items, index = 1150, positionMs = 0)))!!
        assertEquals("s1150", end.items[end.index].track.id)
        assertEquals("s1199", end.items.last().track.id)
    }
}
