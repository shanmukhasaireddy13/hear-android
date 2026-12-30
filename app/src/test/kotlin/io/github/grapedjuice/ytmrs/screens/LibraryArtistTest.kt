package io.github.grapedjuice.ytmrs.screens

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.ArtistShelf
import io.github.grapedjuice.ytmrs.innertube.ArtistShelfKind
import io.github.grapedjuice.ytmrs.innertube.BrowseRef
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.PlaylistPage
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.ArtistScreen
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Paged
import io.github.grapedjuice.ytmrs.ui.PlaylistPage
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.Ui
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "From your library" on an artist's page, and the page with all of those songs. Everything is made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class LibraryArtistTest : OfflineScreens() {
    private val ann = Link("Ann Example", "UC5")
    private val name = "Ann Example · From your library"
    private val songs = listOf("Blue Kettle", "Long Way Down", "Tin Roof").map { Track(it, it, listOf(ann), Link("Kitchen Songs", "MPRE9"), 200, art(it)) }

    /** What the server would have answered: there is none in a test, so the page's own load fails first. */
    private fun answer(source: Any, page: Any) {
        val state = flow<Load<Any>>(source, "_state")
        until("The page did not fail") { state.value is Load.Failed }
        state.value = Load.Ready(page)
    }

    @Test
    fun theArtistsPageHasTheShelfAndMoreOpensAllOfThem() {
        app(downloads = false)
        online(true)
        val cards = songs.map { Card(it.title, "", it.thumbs, Target.Song(it), round = false) }
        answer(
            model.pages.artist("UC5"),
            ArtistPage(
                id = "UC5", name = "Ann Example", banner = emptyList(), bannerUrl = null, description = null, subscribers = null, subscribersText = null,
                monthlyAudience = null, channelId = "UC5", play = null, shuffle = null, radio = null, topSongs = emptyList(), topSongsMore = null,
                shelves = listOf(ArtistShelf(ArtistShelfKind.Library, "From your library", cards, BrowseRef("MPLAUC5"))),
            ),
        )
        val route = Route.Artist("UC5", "Ann Example")
        model.nav.push(route)
        val entry = model.nav.top
        show { ArtistScreen(entry, route, model) }
        screen.onNodeWithText("From your library").assertExists()
        assertTrue(there("Blue Kettle"))
        picture("artist_from_library_aeri")
        screen.onNodeWithText(string(R.string.more)).performClick()
        settle()
        assertEquals(Route.Playlist("MPLAUC5", name, artist = ann), model.nav.top.route)
    }

    @Test
    fun theListPlaysAndDownloadsButIsNotOneToSaveOrShare() {
        app(downloads = false)
        online(true)
        val page = PlaylistPage(
            id = "MPLAUC5", title = "Ann Example", owners = listOf(ann), thumbs = art("Blue Kettle"), count = 3, durationSec = 600,
            description = null, tracks = songs, continuation = null, shuffle = null, mix = null,
        )
        answer(model.pages.playlist("MPLAUC5"), Paged(page, songs, null))
        val route = Route.Playlist("MPLAUC5", name, artist = ann)
        model.nav.push(route)
        val entry = model.nav.top
        lateinit var ui: Ui
        show {
            ui = LocalUi.current
            PlaylistPage(entry, route, model)
        }
        assertTrue("It says what it is, not only whose", there(name))
        assertEquals(0, screen.onAllNodesWithText("Playlist", substring = true).fetchSemanticsNodes().size)
        inOrder("Blue Kettle", "Long Way Down", "Tin Roof")
        screen.onNodeWithText("Play").assertIsEnabled()
        picture("library_artist_page_aeri")
        screen.onNodeWithContentDescription(string(R.string.save_to_library)).assertDoesNotExist()
        // The page's own is over the list, drawn after its rows'.
        screen.onAllNodesWithContentDescription(string(R.string.more_options)).onLast().performClick()
        settle()
        val labels = ui.actions!!.actions.map { it.label }
        assertTrue("$labels", string(R.string.download) in labels && string(R.string.go_to_artist) in labels)
        for (no in listOf(R.string.share, R.string.save_to_library, R.string.pin_dial)) assertTrue("$labels", string(no) !in labels)
    }
}
