package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.Filtered
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.Paged
import io.github.grapedjuice.ytmrs.ui.SearchFilter
import io.github.grapedjuice.ytmrs.ui.SearchScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Search tab itself, with made-up results in the place of an answer. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class SearchScreenTest : OfflineScreens() {
    private val list = LazyListState()

    private val found = SearchResults(
        query = "kettle",
        songs = List(6) { Track("s$it", "Kettle ${it + 1}", thumbs = art("s$it")) },
        albums = listOf(Card("Kitchen Songs", "", art("a"), Target.Album("MPRE1"), round = false, kind = ItemKind.Album)),
        artists = listOf(Card("Paper Boats", "", art("b"), Target.Artist("UC1"), round = true, kind = ItemKind.Artist)),
        playlists = listOf(Card("Rainy Window", "", art("c"), Target.Playlist("PL1"), round = false, kind = ItemKind.Playlist)),
        videos = emptyList(),
        lead = Card("Kettle", "", art("d"), Target.Artist("UC2"), round = true, kind = ItemKind.Artist),
    )

    /** The Search tab after a search for "kettle". */
    private fun searched() {
        app(downloads = false)
        search("kettle")
        // The real answer is that there is no network.
        until("No answer") { model.results.value is Load.Failed }
        flow<Load<SearchResults>?>(model, "_results").value = Load.Ready(found)
        show { SearchScreen(model, it, PlayerState(), list) }
    }

    private fun search(words: String) {
        model.searchField.setTextAndPlaceCursorAtEnd(words)
        model.search(words)
    }

    @Test
    fun showAllOpensAtTheTopOfItsList() {
        searched()
        // A long list that is there already: it would show from wherever the page was.
        model.setFilter(SearchFilter.Playlists)
        val playlists = (model.filtered.value as Filtered.Cards).source
        until("No answer") { playlists.state.value is Load.Failed }
        val many = List(40) { Card("Playlist $it", "", art("p$it"), Target.Playlist("P$it"), round = false, kind = ItemKind.Playlist) }
        flow<Load<Paged<Unit, Card>>>(playlists, "_state").value = Load.Ready(Paged(Unit, many, null))
        model.setFilter(SearchFilter.All)
        settle()
        runBlocking { list.scrollToItem(8) }
        settle()
        assertTrue(list.firstVisibleItemIndex > 0)
        screen.onNodeWithContentDescription(string(R.string.show_all_of).format("Playlists")).performClick()
        settle()
        assertEquals(SearchFilter.Playlists, model.filter.value)
        assertTrue(there("Playlist 0"))
        assertEquals(0 to 0, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
    }

    @Test
    fun spacesAroundTheWordsLeaveTheResults() {
        searched()
        assertTrue(there("Kettle 1"))
        for (words in listOf("kettle ", " kettle")) {
            model.searchField.setTextAndPlaceCursorAtEnd(words)
            settle()
            assertTrue("Gone with “$words”", there("Kettle 1"))
        }
        model.searchField.setTextAndPlaceCursorAtEnd("kettles")
        settle()
        assertFalse(there("Kettle 1"))
    }

    @Test
    fun aSearchForOtherWordsStartsAtAll() {
        app(downloads = false)
        search("kettle")
        model.setFilter(SearchFilter.Songs)
        search("kettle")
        assertEquals(SearchFilter.Songs, model.filter.value)
        search("teapot")
        assertEquals(SearchFilter.All, model.filter.value)
    }
}
