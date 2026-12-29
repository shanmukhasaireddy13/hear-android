package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadedListsTest {
    private val cover = listOf(Thumb("https://lh3.googleusercontent.com/x=w120-h120", 120, 120))
    private val newCover = listOf(Thumb("https://lh3.googleusercontent.com/y=w544-h544", 544, 544))
    private val record = DownloadedList("PLmade", SavedKind.Playlist, "Rainy Window", "Sam Example", cover, listOf("a", "b", "c"), complete = true)
    private val album = DownloadedList("MPREx", SavedKind.Album, "Glass Harvest", tracks = listOf("d"), complete = true)

    private fun download(id: String, at: Long, listId: String? = null) = Downloaded(Track(id, id), at, listId, size = 10)

    private fun newFile(): File = File.createTempFile("lists", ".json").apply { delete() }

    private fun read(text: String) = DownloadedListsJson.decode(TrackJson.read(text))

    @Test
    fun recordsComeBackAsTheyWereWritten() {
        val list = listOf(
            record.copy(title = "\"Rainy\" Window \u2014 caf\u00e9", thumbs = cover + newCover),
            album,
            DownloadedList("MPSPx", SavedKind.Podcast, "A show"),
        )
        assertEquals(list, read(TrackJson.write(DownloadedListsJson.encode(list))))
        assertEquals(emptyList(), read(TrackJson.write(DownloadedListsJson.encode(emptyList()))))
    }

    @Test
    fun aMissingOrBrokenFileReadsAsNothing() {
        assertEquals(emptyList(), DownloadedListsJson.decode(null))
        assertEquals(emptyList(), read(""))
        assertEquals(emptyList(), read("{ not json"))
        assertEquals(emptyList(), read("""{"a":1}"""))
        assertEquals(emptyList(), read("\"PLmade\""))
    }

    @Test
    fun whatCanBeReadOfAPartlyBrokenFileIsKept() {
        val some = """[
            5, "x", null,
            {"kind":"Album"},
            {"id":7,"kind":"Album"},
            {"id":"nokind"},
            {"id":"x","kind":"Nope"},
            {"id":"bare","kind":"Album"},
            {"id":"odd","kind":"Playlist","title":3,"tracks":[1,"a",{},null,"b"],"thumbs":[{"w":1},"u",{"url":"https://c"}]},
            {"id":"flat","kind":"Podcast","title":"A show","tracks":"a","thumbs":{}}
        ]"""
        assertEquals(
            listOf(
                DownloadedList("bare", SavedKind.Album, ""),
                DownloadedList("odd", SavedKind.Playlist, "", thumbs = listOf(Thumb("https://c", 0, 0)), tracks = listOf("a", "b")),
                DownloadedList("flat", SavedKind.Podcast, "A show"),
            ),
            read(some),
        )
    }

    @Test
    fun aListTwiceInTheFileIsReadOnce() {
        val twice = listOf(record, album, record.copy(title = "An older one"))
        assertEquals(listOf(record, album), read(TrackJson.write(DownloadedListsJson.encode(twice))))
    }

    @Test
    fun aListIsTheSameWithOrWithoutThePageIdsVl() {
        assertEquals("PLmade", DownloadedListsJson.key("VLPLmade"))
        assertEquals("PLmade", DownloadedListsJson.key("PLmade"))
        assertEquals("MPREx", DownloadedListsJson.key("MPREx"))

        assertEquals(listOf(record), DownloadedListsJson.put(listOf(record), record.copy(id = "VLPLmade")))
        val renamed = record.copy(id = "VLPLmade", title = "Renamed")
        assertEquals(listOf(record.copy(title = "Renamed")), DownloadedListsJson.seen(listOf(record), renamed, emptyList()))

        // The downloads may have either form, and so may the list that is seen.
        val card = DownloadedList("VLPLold", SavedKind.Playlist, "Road Trip North")
        for (listId in listOf("PLold", "VLPLold")) {
            for (id in listOf("PLold", "VLPLold")) {
                val made = DownloadedListsJson.seen(emptyList(), card.copy(id = id), listOf(download("a", 1, listId))).single()
                assertEquals("PLold", made.id)
                assertEquals(listOf("a"), made.tracks)
            }
        }
    }

    @Test
    fun aListDownloadedAgainReplacesItsRecordAndComesFirst() {
        val again = DownloadedList("PLmade", SavedKind.Playlist, "Rainy Window II", tracks = listOf("c", "e"))
        // The whole record: nothing of the old one stays.
        assertEquals(listOf(again, album), DownloadedListsJson.put(listOf(album, record), again))
        assertEquals(listOf(record, album), DownloadedListsJson.put(listOf(album), record))
    }

    @Test
    fun aListSeenAgainTakesItsNewNameCoverAndOrderWhereItIs() {
        val now = DownloadedList("PLmade", SavedKind.Playlist, "Sunny Window", "Alex Example", newCover, listOf("c", "e", "a"), complete = true)
        assertEquals(listOf(album, now), DownloadedListsJson.seen(listOf(album, record), now, emptyList()))
        assertEquals(listOf(album, record), DownloadedListsJson.seen(listOf(album, record), record, emptyList()))
    }

    @Test
    fun whatIsPartlyLoadedDoesNotReplaceTheSongs() {
        val card = DownloadedList("VLPLmade", SavedKind.Playlist, "Rainy Window, renamed")
        val after = DownloadedListsJson.seen(listOf(record), card, emptyList()).single()
        assertEquals("Rainy Window, renamed", after.title)
        assertEquals(record.tracks, after.tracks)
        assertEquals(record.thumbs, after.thumbs)
        assertEquals("Sam Example", after.subtitle)
        // Nothing at all in it: nothing changes.
        assertEquals(listOf(record), DownloadedListsJson.seen(listOf(record), card.copy(title = ""), emptyList()))
        // All of it loaded: its order now.
        val full = DownloadedListsJson.seen(listOf(record), record.copy(tracks = listOf("c", "a")), emptyList()).single()
        assertEquals(listOf("c", "a"), full.tracks)
    }

    @Test
    fun aListThatMovedOnKeepsItsDownloadedSongs() {
        val now = record.copy(tracks = listOf("x", "y"))
        val after = DownloadedListsJson.seen(listOf(record), now, listOf(download("a", 2), download("c", 1))).single()
        assertEquals(listOf("x", "y", "a", "c"), after.tracks)
        // Seen the same again: nothing changes.
        assertEquals(listOf(after), DownloadedListsJson.seen(listOf(after), now, listOf(download("a", 2), download("c", 1))))
        // With one of the new ones on the phone the record is the list as it is now.
        assertEquals(listOf(now), DownloadedListsJson.seen(listOf(record), now, listOf(download("a", 2), download("x", 1))))
        // And with none of either, too.
        assertEquals(listOf(now), DownloadedListsJson.seen(listOf(record), now, emptyList()))
    }

    @Test
    fun aRecordIsCompleteOnlyWithTheWholeList() {
        val downloads = listOf(download("a", 2, "PLold"), download("b", 1, "PLold"))
        val card = DownloadedList("PLold", SavedKind.Playlist, "Road Trip North")
        // Its songs are only the downloads'.
        val made = DownloadedListsJson.seen(emptyList(), card, downloads)
        assertFalse(made.single().complete)
        assertFalse(DownloadedListsJson.seen(made, card, downloads).single().complete)
        // Seen with all its songs later: the whole list now, and a card seen after that leaves it so.
        val full = DownloadedListsJson.seen(made, card.copy(tracks = listOf("a", "b", "c")), downloads)
        assertTrue(full.single().complete)
        assertTrue(DownloadedListsJson.seen(full, card, downloads).single().complete)
        assertTrue(DownloadedListsJson.seen(emptyList(), card.copy(tracks = listOf("a", "b")), downloads).single().complete)
        // The list moved on: what the record holds is no longer one list.
        assertFalse(DownloadedListsJson.seen(full, card.copy(tracks = listOf("x")), downloads).single().complete)
        // Kept in the file; not there, it reads as false.
        assertEquals(full, read(TrackJson.write(DownloadedListsJson.encode(full))))
        assertFalse(read("""[{"id":"PLold","kind":"Playlist","tracks":["a"]}]""").single().complete)
    }

    @Test
    fun anOlderDownloadGetsItsRecordOnceItsListIsSeen() {
        // As downloading a list writes them: each a millisecond before the one after it.
        var downloads = listOf(download("z", 2_000))
        listOf("a", "b", "c").forEachIndexed { i, id -> downloads = DownloadsJson.put(downloads, download(id, 1_000L - i, "PLold")) }
        val card = DownloadedList("PLold", SavedKind.Playlist, "Road Trip North", "Sam Example", cover)
        val made = card.copy(tracks = listOf("a", "b", "c"))
        assertEquals(listOf(made, album), DownloadedListsJson.seen(listOf(album), card, downloads))
        // The order is the times', not the one the downloads are given in.
        assertEquals(listOf(made), DownloadedListsJson.seen(emptyList(), card, downloads.reversed()))
    }

    @Test
    fun anOlderDownloadsListSeenWholeHasTheListsOwnOrder() {
        val downloads = listOf(download("a", 1_000, "PLold"), download("b", 999, "PLold"))
        val whole = DownloadedList("PLold", SavedKind.Playlist, "Road Trip North", tracks = listOf("e", "b", "a"), complete = true)
        assertEquals(listOf(whole), DownloadedListsJson.seen(emptyList(), whole, downloads))
    }

    @Test
    fun aListThatWasNeverDownloadedGetsNoRecord() {
        val card = DownloadedList("PLother", SavedKind.Playlist, "Not mine to keep", thumbs = cover)
        assertEquals(emptyList(), DownloadedListsJson.seen(emptyList(), card, emptyList()))
        val downloads = listOf(download("a", 2, "PLold"), download("b", 1))
        assertEquals(emptyList(), DownloadedListsJson.seen(emptyList(), card, downloads))
        // Having some of the same songs, downloaded another way, is not having downloaded it.
        assertEquals(listOf(album), DownloadedListsJson.seen(listOf(album), card.copy(tracks = listOf("a", "b")), downloads))
    }

    @Test
    fun aListWithNoNameMakesNoRecord() {
        val card = DownloadedList("PLold", SavedKind.Playlist, "")
        assertEquals(emptyList(), DownloadedListsJson.seen(emptyList(), card, listOf(download("a", 1, "PLold"))))
    }

    @Test
    fun aRecordGoesOnceNoneOfItsSongsIsDownloaded() {
        assertEquals(listOf(record), DownloadedListsJson.prune(listOf(record), setOf("c", "z")))
        assertEquals(emptyList(), DownloadedListsJson.prune(listOf(record), setOf("z")))
        assertEquals(listOf(album), DownloadedListsJson.prune(listOf(record, album), setOf("d")))
        assertEquals(listOf(record, album), DownloadedListsJson.prune(listOf(record, album), setOf("d", "a")))
        assertEquals(emptyList(), DownloadedListsJson.prune(listOf(record, album), emptySet()))
    }

    @Test
    fun theFileKeepsWhatWasPut() = runBlocking {
        val file = newFile()
        val store = DownloadedLists { file }
        store.put(record)
        store.seen(listOf(record.copy(title = "New name", tracks = emptyList())), emptyList())
        store.loaded()
        val again = DownloadedLists { file }
        again.loaded()
        assertEquals(listOf(record.copy(title = "New name")), again.entries.value)
        again.prune { emptySet() }
        again.loaded()
        assertTrue(again.entries.value.isEmpty())
        val last = DownloadedLists { file }
        last.loaded()
        assertTrue(last.entries.value.isEmpty())
        file.delete()
        Unit
    }

    @Test
    fun whatIsAskedOfTheStoreIsDoneInOrderAfterItsFileIsRead() = runBlocking {
        val file = newFile()
        file.writeText(TrackJson.write(DownloadedListsJson.encode(listOf(album))))
        val store = DownloadedLists { file }
        // Not waited for: the file's records are not lost.
        store.put(record)
        store.put(record.copy(id = "PLtwo", title = "Two"))
        store.put(record.copy(title = "One again"))
        store.loaded()
        val expected = listOf(record.copy(title = "One again"), record.copy(id = "PLtwo", title = "Two"), album)
        assertEquals(expected, store.entries.value)
        assertEquals(expected, read(file.readText()))
        file.delete()
        Unit
    }

    @Test
    fun theStoreSeesManyListsAtOnce() = runBlocking {
        val file = newFile()
        val store = DownloadedLists { file }
        store.put(record)
        val old = DownloadedList("VLPLold", SavedKind.Playlist, "Road Trip North")
        val never = DownloadedList("PLnever", SavedKind.Playlist, "Never downloaded")
        store.seen(listOf(record.copy(title = "New name"), old, never), listOf(download("e", 1, "PLold")))
        store.loaded()
        val expected = listOf(
            DownloadedList("PLold", SavedKind.Playlist, "Road Trip North", tracks = listOf("e")),
            record.copy(title = "New name"),
        )
        assertEquals(expected, store.entries.value)
        assertEquals(expected, read(file.readText()))
        file.delete()
        Unit
    }

    @Test
    fun clearingLeavesNoRecords() = runBlocking {
        val file = newFile()
        val store = DownloadedLists { file }
        store.put(record)
        store.put(album)
        store.clear()
        store.loaded()
        assertTrue(store.entries.value.isEmpty())
        val again = DownloadedLists { file }
        again.loaded()
        assertTrue(again.entries.value.isEmpty())
        file.delete()
        Unit
    }

    @Test
    fun aBrokenFileIsWrittenAnew() = runBlocking {
        val file = newFile()
        file.writeText("{ not json")
        val store = DownloadedLists { file }
        store.loaded()
        assertTrue(store.entries.value.isEmpty())
        store.put(record)
        store.loaded()
        assertEquals(listOf(record), read(file.readText()))
        file.delete()
        Unit
    }

    @Test
    fun aCoverIsGivenOnlyWhenARecordGetsANewOne() = runBlocking {
        val file = newFile()
        file.writeText(TrackJson.write(DownloadedListsJson.encode(listOf(album.copy(thumbs = cover)))))
        val store = DownloadedLists { file }
        val got = mutableListOf<List<Thumb>>()
        // Listening before anything is asked: nothing is replayed to a late listener.
        val listening = launch(start = CoroutineStart.UNDISPATCHED) { store.covers.collect { got.add(it) } }
        suspend fun given(): List<List<Thumb>> {
            store.loaded()
            yield()
            return got.toList()
        }
        // Reading the file gives none.
        assertEquals(emptyList(), given())
        store.put(record)
        assertEquals(listOf(cover), given())
        // The same again, another name, and a list with no cover.
        store.put(record)
        store.seen(listOf(record.copy(title = "New name", thumbs = emptyList())), emptyList())
        store.put(DownloadedList("PLbare", SavedKind.Playlist, "No cover", tracks = listOf("a")))
        assertEquals(listOf(cover), given())
        store.seen(listOf(record.copy(thumbs = newCover)), emptyList())
        assertEquals(listOf(cover, newCover), given())
        store.prune { setOf("a") }
        store.clear()
        assertEquals(listOf(cover, newCover), given())
        listening.cancel()
        file.delete()
        Unit
    }

    @Test
    fun likedIdsAreKeptNewestFirst() = runBlocking {
        val file = newFile()
        val store = LikedIds { file }
        store.set(listOf("a", "b"))
        store.put("c", true)
        store.put("a", false)
        store.loaded()
        val again = LikedIds { file }
        again.loaded()
        assertEquals(listOf("c", "b"), again.ids.value)
        again.clear()
        again.loaded()
        assertTrue(again.ids.value.isEmpty())
        val last = LikedIds { file }
        last.loaded()
        assertTrue(last.ids.value.isEmpty())
        file.delete()
        Unit
    }

    @Test
    fun aLikedSongIsThereOnce() = runBlocking {
        val file = newFile()
        val store = LikedIds { file }
        store.set(listOf("a", "b", "a", "c"))
        store.loaded()
        assertEquals(listOf("a", "b", "c"), store.ids.value)
        // Liked again: it is the newest. Unliking what isn't liked does nothing.
        store.put("c", true)
        store.put("z", false)
        store.loaded()
        assertEquals(listOf("c", "a", "b"), store.ids.value)
        // The account's list read again replaces what was there.
        store.set(listOf("d", "a"))
        store.loaded()
        assertEquals(listOf("d", "a"), store.ids.value)
        file.delete()
        Unit
    }

    @Test
    fun theLikedFileIsReadBeforeAChangeAndMayBeBroken() = runBlocking {
        val file = newFile()
        file.writeText("""["a",1,{},null,"b"]""")
        val store = LikedIds { file }
        store.put("c", true)
        store.loaded()
        assertEquals(listOf("c", "a", "b"), store.ids.value)
        for (broken in listOf("not json", """{"a":1}""")) {
            file.writeText(broken)
            val other = LikedIds { file }
            other.loaded()
            assertTrue(other.ids.value.isEmpty())
        }
        file.delete()
        Unit
    }
}
