package io.github.grapedjuice.ytmrs.screens

import androidx.compose.material3.Text
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Parse
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import io.github.grapedjuice.ytmrs.innertube.Spelling
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.ContentFilter
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.RISE
import io.github.grapedjuice.ytmrs.ui.SearchFilter
import io.github.grapedjuice.ytmrs.ui.rememberCascade
import io.github.grapedjuice.ytmrs.ui.resultItems
import io.github.grapedjuice.ytmrs.ui.withoutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Tall enough for every shelf to be composed. */
private const val TALL = "w411dp-h3200dp-420dpi"

/** The list a search shows. Everything but the words searched is made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class SearchResultsTest : OfflineScreens() {
    private val club = Link("The Lantern Club", "UC7")
    private val nothing = "Nothing found"
    private val searched = mutableListOf<String>()
    private val shownAll = mutableListOf<SearchFilter>()

    private fun song(title: String, explicit: Boolean = false) = Track(title, title, listOf(club), duration = 200, thumbs = art(title), explicit = explicit)

    private fun card(title: String, target: Target, kind: ItemKind, detail: String, links: List<Link> = emptyList()) =
        Card(title, "", art(title), target, round = target is Target.Artist, links = links, kind = kind, detail = detail)

    private fun songCard(t: Track) = card(t.title, Target.Song(t), ItemKind.Song, "Song • The Lantern Club • 3:20", t.artists)

    private fun found(
        songs: List<Track> = emptyList(), lead: Card? = null, spelling: Spelling? = null, scope: SearchScope = SearchScope.Everywhere,
    ) = SearchResults("new jeans", songs, emptyList(), emptyList(), emptyList(), emptyList(), spelling = spelling, lead = lead, scope = scope)

    private fun everything(scope: SearchScope = SearchScope.Everywhere) = SearchResults(
        query = "new jeans",
        songs = listOf(song("Blue Kettle"), song("Tin Roof")),
        albums = listOf(card("Kitchen Songs", Target.Album("MPRE9"), ItemKind.Album, "Album • The Lantern Club • 2023")),
        artists = listOf(card("Paper Boats", Target.Artist("UC8"), ItemKind.Artist, "3K monthly audience")),
        playlists = listOf(card("Rainy Window", Target.Playlist("PL1"), ItemKind.Playlist, "Sam Example")),
        videos = listOf(song("Long Way Down").copy(video = true)),
        podcasts = listOf(card("Tea and Tides", Target.Playlist("MPSPPL9"), ItemKind.Podcast, "Sam Example")),
        episodes = listOf(Track("tide", "Low Tide Talk", listOf(Link("Tea and Tides", "MPSPPL9")), duration = 1800, thumbs = art("tide"))),
        lead = card("NewJeans", Target.Artist("UC1"), ItemKind.Artist, "Artist • 12M monthly audience"),
        community = listOf(card("Study Hall", Target.Playlist("PL2"), ItemKind.Playlist, "Alex Example")),
        scope = scope,
    )

    private fun results(r: SearchResults, style: LookStyle = LookStyle.Aeri) {
        app(downloads = false)
        show(style) {
            val ui = LocalUi.current
            val cascade = rememberCascade(r, RISE)
            Page { resultItems(r, null, ui, cascade, { searched += it }, { shownAll += it }) { Text(nothing) } }
        }
    }

    private val source get() = services.queueSettings.source.value

    // ------------------------------------------------------------------ the top result and the order

    private fun theTopResultAndTheOrder(style: LookStyle) {
        results(everything(), style)
        screen.onNodeWithText("ARTIST")
            .assert(hasText("NewJeans"))
            .assert(hasText("12M monthly audience"))
            .assert(!hasText("The Lantern Club", substring = true))
        inOrder("Songs", "Artists", "Albums", "Videos", "Playlists", "Community playlists", "Podcasts", "Episodes")
        picture("search_results_${style.id}")
    }

    @Test
    @Config(qualifiers = TALL)
    fun anArtistLeadsAeri() = theTopResultAndTheOrder(LookStyle.Aeri)

    @Test
    @Config(qualifiers = TALL)
    fun anArtistLeadsMaterial() = theTopResultAndTheOrder(LookStyle.Material)

    @Test
    @Config(qualifiers = TALL)
    fun anArtistLeadsGlass() = theTopResultAndTheOrder(LookStyle.Glass)

    /** From YouTube Music's own answer to "new jeans" to what is on the screen. */
    @Test
    fun newJeansLeadsWithTheArtist() {
        val answer = File("../innertube/src/test/resources/fixtures/search_lead.json").readText()
        val lead = Parse.lead(InnerTube.json.parseToJsonElement(answer))
        results(found(songs = listOf(song("Blue Kettle")), lead = lead.top).copy(albums = lead.albums, playlists = lead.playlists))
        screen.onNodeWithText("ARTIST")
            .assert(hasText("NewJeans"))
            .assert(hasText("69M monthly audience"))
        inOrder("NewJeans", "Songs")
        picture("search_new_jeans")
    }

    @Test
    fun aSongAsTopResultIsInSongsTooAndATapStartsIt() {
        val t = song("Blue Kettle")
        results(found(songs = listOf(t, song("Tin Roof")), lead = songCard(t)))
        screen.onNodeWithText("SONG")
            .assert(hasText("The Lantern Club • 3:20"))
            .assert(!hasText("Song", substring = true))
        screen.onAllNodesWithText("Blue Kettle").assertCountEquals(2)
        screen.onNodeWithText("SONG").performClick()
        settle()
        assertEquals(PlaySource(SourceKind.Radio, "Blue Kettle"), source)
    }

    @Test
    @Config(qualifiers = TALL)
    fun anEpisodePlaysFromItsShowWithNoRadio() {
        results(everything())
        screen.onNodeWithText("Low Tide Talk").performClick()
        settle()
        assertEquals(PlaySource(SourceKind.Playlist, "Tea and Tides", "MPSPPL9"), source)
    }

    // ------------------------------------------------------------------ how many songs

    private val nine = List(9) { song("Kettle ${it + 1}") }

    @Test
    @Config(qualifiers = TALL)
    fun aSearchOfEverywhereListsSixSongs() {
        results(found(songs = nine))
        screen.onNodeWithText("Kettle 6").assertExists()
        screen.onNodeWithText("Kettle 7").assertDoesNotExist()
        screen.onNodeWithContentDescription(showAll("Songs")).assertExists()
    }

    @Test
    @Config(qualifiers = TALL)
    fun aSearchOfTheLibraryListsEverySong() {
        results(found(songs = nine, scope = SearchScope.Library))
        screen.onNodeWithText("Kettle 9").assertExists()
        screen.onAllNodesWithContentDescription("Show all", substring = true).assertCountEquals(0)
    }

    // ------------------------------------------------------------------ the spelling line

    @Test
    fun saysWhichWordsTheResultsAreFor() {
        results(found(songs = listOf(song("Blue Kettle")), spelling = Spelling.ShowingFor("NewJeans")))
        screen.onNodeWithText("Showing results for “NewJeans”").assertIsDisplayed().assertHasNoClickAction()
    }

    @Test
    fun wordsThatMayHaveBeenMeantAreSearchedByATap() {
        results(found(songs = listOf(song("Blue Kettle")), spelling = Spelling.DidYouMean("NewJeans")))
        screen.onNodeWithText("Did you mean “NewJeans”?").assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
        settle()
        assertEquals(listOf("NewJeans"), searched)
    }

    // ------------------------------------------------------------------ Show all

    private fun showAll(heading: String) = string(R.string.show_all_of).format(heading)

    @Test
    @Config(qualifiers = TALL)
    fun showAllOpensTheHeadingsKind() {
        results(everything())
        val headings = listOf("Songs", "Artists", "Albums", "Videos", "Playlists", "Community playlists", "Podcasts", "Episodes")
        for (heading in headings) {
            screen.onNodeWithContentDescription(showAll(heading)).assertHeightIsAtLeast(48.dp).performClick()
            settle()
        }
        assertEquals(
            listOf(
                SearchFilter.Songs, SearchFilter.Artists, SearchFilter.Albums, SearchFilter.Videos,
                SearchFilter.Playlists, SearchFilter.Playlists, SearchFilter.Podcasts, SearchFilter.Episodes,
            ),
            shownAll,
        )
    }

    // ------------------------------------------------------------------ what the settings leave out

    @Test
    fun aHiddenTopResultMakesWayForTheNextSong() {
        val rude = song("Rude Kettle", explicit = true)
        results(ContentFilter(explicit = true).search(found(songs = listOf(rude, song("Tin Roof")), lead = songCard(rude))))
        screen.onNodeWithText("SONG").assert(hasText("Tin Roof"))
        assertTrue(!there("Rude Kettle"))
    }

    private fun onlyNone() {
        screen.onNodeWithText(nothing).assertExists()
        assertTrue(!there("Songs") && !there("SONG"))
        screen.onAllNodesWithText("Did you mean", substring = true).assertCountEquals(0)
    }

    @Test
    fun nothingFoundShowsOnlyThat() {
        results(found(spelling = Spelling.DidYouMean("NewJeans")))
        onlyNone()
    }

    @Test
    fun everythingLeftOutShowsOnlyThat() {
        val rude = song("Rude Kettle", explicit = true)
        results(ContentFilter(explicit = true).search(found(songs = listOf(rude), lead = songCard(rude), spelling = Spelling.DidYouMean("NewJeans"))))
        onlyNone()
    }

    // ------------------------------------------------------------------ large text

    private fun headingsInLargeText(style: LookStyle) {
        results(everything().copy(spelling = Spelling.DidYouMean("NewJeans")), style)
        picture("search_results_font2_${style.id}")
        // The button is whole, with room between it and its heading.
        for (heading in listOf("Songs", "Community playlists")) {
            val button = screen.onNodeWithContentDescription(showAll(heading)).getUnclippedBoundsInRoot()
            assertTrue("$heading runs into its button", screen.onNodeWithText(heading).getUnclippedBoundsInRoot().right + 8.dp <= button.left)
            assertTrue("The button of $heading ends off the screen", button.right <= 320.dp)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h3200dp-xhdpi", fontScale = 2f)
    fun headingsInLargeTextAeri() = headingsInLargeText(LookStyle.Aeri)

    @Test
    @Config(qualifiers = "w320dp-h3200dp-xhdpi", fontScale = 2f)
    fun headingsInLargeTextMaterial() = headingsInLargeText(LookStyle.Material)

    @Test
    @Config(qualifiers = "w320dp-h3200dp-xhdpi", fontScale = 2f)
    fun headingsInLargeTextGlass() = headingsInLargeText(LookStyle.Glass)

    @Test
    @Config(qualifiers = SMALL, fontScale = 2f)
    fun theTopResultGrowsWithLargeText() {
        val title = "A Very Long Name For A Song That Surely Does Not Fit On One Line"
        results(found(lead = songCard(song(title))))
        picture("search_top_result_font2")
        screen.onNodeWithText(title, useUnmergedTree = true).assertIsDisplayed()
        val detail = screen.onNodeWithText("The Lantern Club • 3:20", useUnmergedTree = true)
        detail.assertIsDisplayed()
        val card = screen.onAllNodesWithText(title).onFirst().getUnclippedBoundsInRoot()
        val chip = screen.onNodeWithText("SONG", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("The chip is above the card", chip.top >= card.top)
        assertTrue("The detail is below the card", detail.getUnclippedBoundsInRoot().bottom <= card.bottom)
    }
}

/** The line under the top result's title, with the kind its chip says left off. */
class WithoutKindTest {
    private val artist = Link("Artist", "UC1")

    private fun of(detail: String, kind: ItemKind, word: String = kind.name, links: List<Link> = emptyList(), target: Target = Target.Album("MPRE1")) =
        withoutKind(Card("x", "", emptyList(), target, round = false, links = links, kind = kind, detail = detail), word)

    @Test
    fun theKindGoes() {
        assertEquals("Artist • 3:05", of("Song • Artist • 3:05", ItemKind.Song))
        assertEquals("Artist • 3M views", of("Video • Artist • 3M views", ItemKind.Video))
        assertEquals("Artist • 2023", of("Album • Artist • 2023", ItemKind.Album))
        assertEquals("Someone • 50 songs", of("Playlist • Someone • 50 songs", ItemKind.Playlist))
        assertEquals("Jan 1 • Show", of("Episode • Jan 1 • Show", ItemKind.Episode))
        assertEquals("12M monthly audience", of("Artist • 12M monthly audience", ItemKind.Artist))
        assertEquals("", of("Artist", ItemKind.Artist))
        // In the app's language, or YouTube's English.
        assertEquals("Artist • 2023", of("EP • Artist • 2023", ItemKind.Ep, word = "Mini"))
    }

    @Test
    fun aKindInAnotherLanguageIsKnownByTheArtistAfterIt() {
        val track = Track("t", "x", listOf(Link("Künstler")))
        assertEquals("Künstler", of("Titel • Künstler", ItemKind.Song, target = Target.Song(track)))
        assertEquals("Artist • 2023", of("Álbum • Artist • 2023", ItemKind.Album, links = listOf(artist)))
    }

    @Test
    fun namesStay() {
        assertEquals("NewJeans", of("NewJeans", ItemKind.Album))
        assertEquals("Someone • 50 songs", of("Someone • 50 songs", ItemKind.Playlist))
        assertEquals("Someone • 50 songs", of("Someone • 50 songs", ItemKind.Playlist, links = listOf(Link("Someone"))))
        assertEquals("Artist • 2023", of("Artist • 2023", ItemKind.Album, links = listOf(artist)))
        // An episode's date is not a kind, though its show comes after it.
        val episode = Target.Song(Track("e", "x", listOf(Link("Tea and Tides", "MPSPPL9"))))
        assertEquals("Aug 19 • Tea and Tides", of("Aug 19 • Tea and Tides", ItemKind.Episode, target = episode))
        assertEquals("Aug 19 • Tea and Tides", of("Episode • Aug 19 • Tea and Tides", ItemKind.Episode, target = episode))
    }
}
