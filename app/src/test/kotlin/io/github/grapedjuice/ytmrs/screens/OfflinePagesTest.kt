package io.github.grapedjuice.ytmrs.screens

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.DownloadedList
import io.github.grapedjuice.ytmrs.player.SavedKind
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.downloadedOf
import io.github.grapedjuice.ytmrs.ui.openCardMenu
import io.github.grapedjuice.ytmrs.ui.playCard
import io.github.grapedjuice.ytmrs.ui.AlbumPage
import io.github.grapedjuice.ytmrs.ui.ArtistScreen
import io.github.grapedjuice.ytmrs.ui.LikedPage
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.PlaylistPage
import io.github.grapedjuice.ytmrs.ui.Route
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.ConnectException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The pages behind the Library's cards with no network: made from what was downloaded, or an error
 * with a way to try again when nothing of them is on the phone. Everything is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class OfflinePagesTest : OfflineScreens() {
    private val retry = "Try again"

    /** Opens [route] on the app's stack and draws its page. */
    private fun open(route: Route) {
        model.nav.push(route)
        val entry = model.nav.top
        show {
            when (route) {
                is Route.Album -> AlbumPage(entry, route, model)
                is Route.Playlist -> PlaylistPage(entry, route, model)
                is Route.Artist -> ArtistScreen(entry, route, model)
                else -> LikedPage(entry, model)
            }
        }
    }

    /** Waits for the page's own load to fail: there is nobody to answer it. */
    private fun unanswered(state: StateFlow<Load<*>>) {
        until("The page did not fail") { state.value is Load.Failed }
        settle()
    }

    /**
     * From here on the loads of [source] are counted, by putting another one in place of its
     * [fetch] function; none of them is answered.
     */
    private fun counted(source: Any, fetch: String): AtomicInteger {
        val asked = AtomicInteger()
        val answer: suspend () -> Nothing = {
            asked.incrementAndGet()
            throw ConnectException()
        }
        field(source, fetch).set(source, answer)
        return asked
    }

    /**
     * Taps Play. No player is connected in a test, so what shows that it was handed the list is
     * that it looked at whose list it is.
     */
    private fun play() {
        services.hidden.ownList = true
        screen.onNodeWithText("Play").assertIsEnabled().performClick()
        assertFalse("Play did not reach the player", services.hidden.ownList)
    }

    // ------------------------------------------------------------------ made from the downloads

    @Test
    fun aPlaylistPage() {
        app()
        val source = model.pages.playlist("PL2")
        open(Route.Playlist("PL2"))
        unanswered(source.state)
        assertTrue(there("Rainy Window"))
        screen.onNodeWithText("Playlist · 2 songs").assertExists()
        inOrder("Slow Ferry", "Paper Kite Parade")
        assertTrue(!there("Harbor Lights") && !there(retry))
        screen.onNodeWithContentDescription(string(R.string.start_radio)).assertDoesNotExist()
        picture("offline_playlist_page_aeri")
        play()
    }

    @Test
    fun anAlbumPage() {
        app()
        val source = model.pages.album("MPRE1")
        open(Route.Album("MPRE1"))
        unanswered(source.state)
        // Its name is known from its songs alone: no record of it was kept.
        assertTrue(there("Glass Harvest"))
        screen.onNodeWithText("Album · 2 songs").assertExists()
        inOrder("Paper Kite Parade", "Teapot Weather")
        assertTrue(!there("Slow Ferry") && !there(retry))
        play()
    }

    /** Tall, so the albums under the songs are drawn. */
    @Test
    @Config(qualifiers = "w411dp-h1800dp-420dpi")
    fun anArtistPage() {
        app()
        val source = model.pages.artist("UC1")
        open(Route.Artist("UC1"))
        unanswered(source.state)
        assertTrue(there("The Paper Kites Club"))
        screen.onNodeWithText("Artist · 5 songs").assertExists()
        inOrder("Paper Kite Parade", "Teapot Weather", "Nine Green Ladders", "Slow Ferry", "Harbor Lights")
        screen.onNodeWithText("Albums").assertExists()
        assertTrue(!there(retry))
        play()
        screen.onAllNodesWithText("Small Engines").onLast().performClick()
        settle()
        assertEquals("MPRE2", (model.nav.top.route as Route.Album).id)
    }

    @Test
    fun theLikedPage() {
        app()
        open(Route.Liked)
        assertTrue(there("Liked songs"))
        screen.onNodeWithText("Auto playlist · 2 songs").assertExists()
        inOrder("Slow Ferry", "Teapot Weather")
        assertTrue(!there("Harbor Lights") && !there(retry))
        play()
    }

    /** Only a record with every song on the phone makes the page the whole list. */
    private fun downloadButtons() = listOf(R.string.download, R.string.all_downloaded).sumOf { screen.onAllNodesWithContentDescription(string(it)).fetchSemanticsNodes().size }

    @Test
    fun aWholePlaylistHasTheDownloadButton() {
        app()
        val source = model.pages.playlist("PL2")
        open(Route.Playlist("PL2"))
        unanswered(source.state)
        assertEquals(1, downloadButtons())
    }

    @Test
    fun aPartOfAPlaylistClaimsNothing() {
        app()
        services.offline.lists.put(DownloadedList("PL3", SavedKind.Playlist, "Half Here", tracks = listOf("Slow Ferry", "Not on the phone"), complete = true))
        val source = model.pages.playlist("PL3")
        open(Route.Playlist("PL3"))
        unanswered(source.state)
        assertTrue(there("Slow Ferry"))
        assertEquals(0, downloadButtons())
    }

    @Test
    fun theArtistsDownloadsHaveNoDownloadButton() {
        app()
        val source = model.pages.artist("UC1")
        open(Route.Artist("UC1"))
        unanswered(source.state)
        assertTrue(there("Slow Ferry"))
        assertEquals(0, downloadButtons())
    }

    // ------------------------------------------------------------------ a card's own actions

    @Test
    fun aCardPlaysWhatIsDownloadedWithNoNetwork() {
        app()
        var found: Ui? = null
        show { found = LocalUi.current }
        val ui = found!!
        val playlist = Card("Rainy Window", "", emptyList(), Target.Playlist("VLPL2"), round = false)
        val album = Card("Glass Harvest", "", emptyList(), Target.Album("MPRE1"), round = false)
        val artist = Card("The Paper Kites Club", "", emptyList(), Target.Artist("UC1"), round = true)
        fun played(card: Card) = ui.downloadedOf(card)?.first?.tracks?.map { it.id }
        assertEquals(listOf("Slow Ferry", "Paper Kite Parade"), played(playlist))
        assertEquals(listOf("Paper Kite Parade", "Teapot Weather"), played(album))
        assertEquals(5, played(artist)?.size)
        assertNull(played(Card("Somewhere Else", "", emptyList(), Target.Album("MPRE7"), round = false)))

        services.hidden.ownList = true
        screen.runOnIdle { ui.playCard(playlist) }
        assertFalse("Play did not reach the player", services.hidden.ownList)

        for (card in listOf(playlist, album, artist)) {
            screen.runOnIdle { ui.openCardMenu(card) }
            val labels = ui.actions!!.actions.map { it.label }
            assertTrue("$labels", string(R.string.play) in labels && string(R.string.shuffle) in labels)
            for (no in listOf(R.string.start_radio, R.string.download, R.string.export_playlist)) assertFalse("$labels", string(no) in labels)
        }

        online(true)
        assertNull(played(playlist))
    }

    /** A network with no internet: the list does not load, and the downloads play instead. */
    @Test
    fun aCardPlaysTheDownloadsWhenTheListCannotLoad() {
        app()
        online(true)
        var found: Ui? = null
        show { found = LocalUi.current }
        val ui = found!!
        var why = R.string.error_offline
        val asked = AtomicInteger()
        val load: suspend (String, (Int) -> Unit) -> List<Track>? = { _, failed ->
            asked.incrementAndGet()
            failed(why)
            null
        }
        field(ui, "tracksOf").set(ui, load)
        val card = Card("Rainy Window", "", emptyList(), Target.Playlist("PL2"), round = false)

        fun played(): Boolean {
            services.hidden.ownList = true
            val before = asked.get()
            screen.runOnIdle { ui.playCard(card) }
            // The press runs with the screen's frames.
            settle()
            assertEquals("The list was not asked for", before + 1, asked.get())
            return !services.hidden.ownList
        }
        assertTrue("The downloads did not play", played())
        // Any other failure is only said.
        why = R.string.error_generic
        assertFalse("The downloads played", played())
    }

    // ------------------------------------------------------------------ nothing of it on the phone

    @Test
    fun aPlaylistWithNothingOnThePhone() {
        app()
        val source = model.pages.playlist("PL9")
        open(Route.Playlist("PL9", "Somewhere Else"))
        unanswered(source.state)
        assertTrue(there("Somewhere Else"))
        assertTrue(!there("Slow Ferry"))
        val asked = counted(source, "first")
        screen.onNodeWithText(retry).performClick()
        until("Try again did not load the page") { asked.get() == 1 }
    }

    @Test
    fun anAlbumWithNothingOnThePhone() {
        app()
        val source = model.pages.album("MPRE7")
        open(Route.Album("MPRE7", "Somewhere Else"))
        unanswered(source.state)
        assertTrue(!there("Slow Ferry"))
        val asked = counted(source, "fetch")
        screen.onNodeWithText(retry).performClick()
        until("Try again did not load the page") { asked.get() == 1 }
    }

    @Test
    fun anArtistWithNothingOnThePhone() {
        app()
        val source = model.pages.artist("UC9")
        open(Route.Artist("UC9", "Nobody Here"))
        unanswered(source.state)
        assertTrue(there("Nobody Here"))
        assertTrue(!there("Slow Ferry"))
        val asked = counted(source, "fetch")
        screen.onNodeWithText(retry).performClick()
        until("Try again did not load the page") { asked.get() == 1 }
    }

    @Test
    fun theLikedPageWithNothingOnThePhone() {
        app(likes = false)
        open(Route.Liked)
        screen.onNodeWithText(string(R.string.error_offline)).assertExists()
        val before = model.library.remote.value.liked
        screen.onNodeWithText(retry).performClick()
        settle()
        assertNotSame(before, model.library.remote.value.liked)
    }

    // ------------------------------------------------------------------ the network is back

    /** The page shows the downloads over a load that failed for want of a network: it loads again. */
    private fun loadsAgain(route: Route, source: Any, state: StateFlow<Load<*>>, fetch: String) {
        open(route)
        unanswered(state)
        // As the phone has it with no network, whatever the made-up one here failed with.
        flow<Load<Any>>(source, "_state").value = Load.Failed(R.string.error_offline)
        settle()
        val asked = counted(source, fetch)
        assertEquals(0, asked.get())
        networkReturns()
        settle()
        until("The page did not load again") { asked.get() > 0 }
        settle()
        assertEquals("Loaded over and over", 1, asked.get())
    }

    @Test
    fun aPlaylistPageLoadsAgainWhenTheNetworkReturns() {
        app()
        val source = model.pages.playlist("PL2")
        loadsAgain(Route.Playlist("PL2"), source, source.state, "first")
    }

    @Test
    fun anAlbumPageLoadsAgainWhenTheNetworkReturns() {
        app()
        val source = model.pages.album("MPRE1")
        loadsAgain(Route.Album("MPRE1"), source, source.state, "fetch")
    }

    @Test
    fun anArtistPageLoadsAgainWhenTheNetworkReturns() {
        app()
        val source = model.pages.artist("UC1")
        loadsAgain(Route.Artist("UC1"), source, source.state, "fetch")
    }

    /** A failure of no particular kind shows the downloads only while there is no network. */
    @Test
    fun aPageThatFailedOtherwiseLoadsAgainToo() {
        app()
        val source = model.pages.playlist("PL2")
        open(Route.Playlist("PL2"))
        unanswered(source.state)
        flow<Load<Any>>(source, "_state").value = Load.Failed(R.string.error_generic)
        settle()
        val asked = counted(source, "first")
        networkReturns()
        settle()
        until("The page did not load again") { asked.get() > 0 }
    }

    @Test
    fun theLikedPageLoadsAgainWhenTheNetworkReturns() {
        app()
        open(Route.Liked)
        val before = model.library.remote.value.liked
        networkReturns()
        settle()
        assertNotSame(before, model.library.remote.value.liked)
    }
}
