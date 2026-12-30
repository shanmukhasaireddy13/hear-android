package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import io.github.grapedjuice.ytmrs.innertube.Suggestion
import io.github.grapedjuice.ytmrs.ui.FilterChips
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.NoMatchPart
import io.github.grapedjuice.ytmrs.ui.SearchFilter
import io.github.grapedjuice.ytmrs.ui.SearchTabsRow
import io.github.grapedjuice.ytmrs.ui.SuggestionRow
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where a search looks, its suggestions, and what it says when it found nothing. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class SearchTabsScreenTest {
    @get:Rule
    val screen = createComposeRule()

    /** What was called, in order. */
    private val calls = mutableListOf<String>()

    @After
    fun reset() {
        uiFont = null
    }

    private fun picture(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    // ------------------------------------------------------------------ the tabs

    private fun tabs(style: LookStyle, name: String = "search_tabs_${style.id}") {
        var tab by mutableStateOf(SearchScope.Everywhere)
        screen.show(style) {
            Page {
                item { Spacer(Modifier.height(48.dp)) }
                item {
                    SearchTabsRow(tab) {
                        calls += it.name
                        tab = it
                    }
                }
                item { FilterChips(SearchFilter.All, podcasts = false) { calls += "chip ${it.name}" } }
            }
        }
        screen.onNodeWithText("YT Music").assertIsSelected()
        screen.onNodeWithText("Library").assertIsNotSelected().performClick()
        screen.onNodeWithText("Library").assertIsSelected()
        screen.onNodeWithText("YT Music").assertIsNotSelected()
        // Tapped just above what is drawn of it, at the top of its row, and just below, at the bottom of its own box:
        // still the tab, not the chip under it.
        screen.onNodeWithText("Uploads").assertHeightIsAtLeast(48.dp).performTouchInput { click(Offset(centerX, 1f)) }
        screen.onNodeWithText("Uploads").assertIsSelected()
        screen.onNodeWithText("YT Music").assertHeightIsAtLeast(48.dp).performTouchInput { click(Offset(centerX, height - 2f)) }
        screen.onNodeWithText("YT Music").assertIsSelected()
        screen.onNodeWithText("Library").assertHeightIsAtLeast(48.dp)
        assertEquals(listOf("Library", "Uploads", "Everywhere"), calls)
        picture(name)
    }

    @Test
    fun tabsAeri() = tabs(LookStyle.Aeri)

    @Test
    fun tabsMaterial() = tabs(LookStyle.Material)

    @Test
    fun tabsGlass() = tabs(LookStyle.Glass)

    @Test
    @Config(qualifiers = SMALL, fontScale = 2f)
    fun tabsInLargeText() {
        tabs(LookStyle.Aeri, "search_tabs_font2")
        // The chips under the tabs are as tall as they are, with their words whole.
        val (tab, chip) = listOf("Library", "Songs").map { screen.onNodeWithText(it, useUnmergedTree = true).getUnclippedBoundsInRoot() }
        assertEquals(tab.bottom - tab.top, chip.bottom - chip.top)
    }

    // ------------------------------------------------------------------ the suggestions

    private fun rows(style: LookStyle = LookStyle.Aeri, vararg terms: Suggestion) = screen.show(style) {
        Page {
            item { Spacer(Modifier.height(48.dp)) }
            for (t in terms) item { SuggestionRow(t, "tid", { calls += "search $it" }, { calls += "fill $it" }, { calls += "remove ${it.forget}" }) }
        }
    }

    @Test
    fun aPastSearchCanBeRemoved() {
        rows(terms = arrayOf(Suggestion("tide tables", "token")))
        screen.onNodeWithContentDescription("Remove “tide tables” from your search history").performClick()
        screen.onNodeWithContentDescription("Use this suggestion").performClick()
        screen.onNodeWithText("tide tables").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("remove token", "fill tide tables", "search tide tables"), calls)
    }

    @Test
    fun aSearchTermHasNothingToRemove() {
        rows(terms = arrayOf(Suggestion("tide tables")))
        screen.onNodeWithContentDescription("Remove “tide tables” from your search history").assertDoesNotExist()
        screen.onNodeWithContentDescription("Use this suggestion").performClick()
        screen.onNodeWithText("tide tables").performClick()
        assertEquals(listOf("fill tide tables", "search tide tables"), calls)
    }

    private fun suggestions(style: LookStyle, name: String = "search_suggestions_${style.id}") {
        rows(
            style, Suggestion("tide tables", "token"), Suggestion("Tidal pools"), Suggestion("low tide"),
            Suggestion("tides of a very long name that goes on and on past the end of the line", "token2"),
        )
        picture(name)
    }

    @Test
    fun suggestionsAeri() = suggestions(LookStyle.Aeri)

    @Test
    fun suggestionsMaterial() = suggestions(LookStyle.Material)

    @Test
    fun suggestionsGlass() = suggestions(LookStyle.Glass)

    @Test
    @Config(qualifiers = SMALL, fontScale = 2f)
    fun suggestionsInLargeText() = suggestions(LookStyle.Aeri, "search_suggestions_font2")

    // ------------------------------------------------------------------ nothing found

    private fun nothing(scope: SearchScope, filter: SearchFilter = SearchFilter.All, right: String? = null) = screen.show {
        NoMatchPart("tidr", scope, filter, right, { calls += "search $it" }, { calls += "chip ${it.name}" }, { calls += "tab ${it.name}" }, { calls += "library" })
    }

    @Test
    fun nothingOnYtMusic() {
        nothing(SearchScope.Everywhere, SearchFilter.Playlists, right = "tide")
        screen.onNodeWithText("No results for “tidr”").assertIsDisplayed()
        screen.onNodeWithText("tide").performClick()
        screen.onNodeWithText("Everything").performClick()
        screen.onNodeWithText("Videos").performClick()
        screen.onNodeWithText("Playlists").assertDoesNotExist()
        screen.onNodeWithText("Uploads").assertDoesNotExist()
        screen.onNodeWithText("Your library").performClick()
        assertEquals(listOf("search tide", "chip All", "chip Videos", "library"), calls)
    }

    @Test
    fun nothingInTheLibrary() {
        nothing(SearchScope.Library, right = "tide")
        screen.onNodeWithText("No results for “tidr” in your library").assertIsDisplayed()
        screen.onNodeWithText("tide").performClick()
        screen.onNodeWithText("YT Music").performClick()
        screen.onNodeWithText("Uploads").performClick()
        for (other in listOf("Library", "Your library", "Everything", "Videos", "Playlists")) screen.onNodeWithText(other).assertDoesNotExist()
        assertEquals(listOf("search tide", "tab Everywhere", "tab Uploads"), calls)
    }

    @Test
    fun nothingInTheUploads() {
        nothing(SearchScope.Uploads)
        screen.onNodeWithText("No results for “tidr” in your uploads").assertIsDisplayed()
        screen.onNodeWithText("Did you mean").assertDoesNotExist()
        picture("search_none_in_uploads")
        screen.onNodeWithText("YT Music").performClick()
        screen.onNodeWithText("Library").performClick()
        for (other in listOf("Uploads", "Your library", "Videos", "Playlists")) screen.onNodeWithText(other).assertDoesNotExist()
        assertEquals(listOf("tab Everywhere", "tab Library"), calls)
    }
}
