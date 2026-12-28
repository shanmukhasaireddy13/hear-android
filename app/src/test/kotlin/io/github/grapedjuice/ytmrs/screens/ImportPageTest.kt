package io.github.grapedjuice.ytmrs.screens

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import io.github.grapedjuice.ytmrs.player.transfer.ImportError
import io.github.grapedjuice.ytmrs.player.transfer.ImportProblem
import io.github.grapedjuice.ytmrs.player.transfer.ImportState
import io.github.grapedjuice.ytmrs.player.transfer.ImportStep
import io.github.grapedjuice.ytmrs.player.transfer.ImportTo
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.player.transfer.SpotifySignIn
import io.github.grapedjuice.ytmrs.ui.transfer.ReadingStep
import io.github.grapedjuice.ytmrs.ui.transfer.Start
import io.github.grapedjuice.ytmrs.ui.transfer.choosing
import io.github.grapedjuice.ytmrs.ui.transfer.picking
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class ImportPageTest {
    @get:Rule
    val screen = createComposeRule()

    /** What was tapped, in order. */
    private val taps = mutableListOf<String>()

    @After
    fun reset() {
        uiFont = null
    }

    // ------------------------------------------------------------------ where from

    private fun start(spotify: SpotifySignIn.State, problem: ImportProblem? = null, code: String? = null) = screen.show {
        ImportScreen {
            item {
                Start(spotify, problem, { taps += "sign in" }, { taps += "file" }, { taps += "yours" }, { taps += "link" }, { taps += "sign out" }, code = code)
            }
        }
    }

    @Test
    fun signedOutOfSpotifyItOffersToSignIn() {
        start(SpotifySignIn.State.SignedOut)
        screen.onNodeWithText("Your Spotify playlists").assertDoesNotExist()
        screen.onNodeWithText("Sign out of Spotify").assertDoesNotExist()
        screen.onNodeWithText("Sign in to Spotify").performClick()
        screen.onNodeWithText("Paste a Spotify link").performClick()
        screen.onNodeWithText("Choose a file").performClick()
        assertEquals(listOf("sign in", "link", "file"), taps)
    }

    @Test
    fun signedInToSpotifyItOffersTheOwnPlaylists() {
        start(SpotifySignIn.State.SignedIn)
        screen.onNodeWithText("Sign in to Spotify").assertDoesNotExist()
        screen.onNodeWithText("Your Spotify playlists").performClick()
        screen.onNodeWithText("Sign out of Spotify").performClick()
        assertEquals(listOf("yours", "sign out"), taps)
    }

    @Test
    fun anEndedSignInAsksForANewOneThoughTheOldOneIsKept() {
        start(SpotifySignIn.State.SignedIn, ImportProblem.SpotifySignedOut)
        screen.onNodeWithText("Spotify signed you out. Sign in again to go on.").assertIsDisplayed()
        screen.onNodeWithText("Your Spotify playlists").assertDoesNotExist()
        screen.onNodeWithText("Sign in to Spotify").performClick()
        assertEquals(listOf("sign in"), taps)
    }

    @Test
    fun aSourceWithoutSongsIsSaidAtTheStart() {
        start(SpotifySignIn.State.SignedOut, ImportProblem.NoSongs)
        screen.onNodeWithText("There are no songs in that list.").assertIsDisplayed()
        screen.onNodeWithText("Choose a file").assertIsDisplayed()
    }

    @Test
    fun aRefusedSpotifyReadIsSaidWithItsCode() {
        start(SpotifySignIn.State.SignedIn, ImportProblem.SpotifyRefused, "client 400")
        screen.onNodeWithText("Spotify isn't answering as it should for now. Try again in a while. (client 400)").assertIsDisplayed()
    }

    @Test
    fun aRefusedSpotifyReadWithoutACodeIsOnlyTheMessage() {
        start(SpotifySignIn.State.SignedIn, ImportProblem.SpotifyRefused)
        screen.onNodeWithText("Spotify isn't answering as it should for now. Try again in a while.").assertIsDisplayed()
    }

    // ------------------------------------------------------------------ which playlists

    private fun pickFrom(importer: Importer) {
        screen.show {
            val s = importer.collected()
            ImportScreen { picking(importer, s) { taps += "sign in" } }
        }
        screen.runOnIdle { importer.readLibrary() }
    }

    @Test
    fun continueWaitsForATick() {
        val importer = importer(FakeSpotify(playlists(3)))
        pickFrom(importer)
        screen.onNodeWithText("Signed in to Spotify as Sam Example").assertIsDisplayed()
        screen.onNodeWithText("Continue").assertIsNotEnabled()
        screen.onNodeWithText("Rainy Window").assertIsOff().performClick().assertIsOn()
        screen.onNodeWithText("Continue").assertIsEnabled()
        screen.onNodeWithText("Rainy Window").performClick().assertIsOff()
        screen.onNodeWithText("Continue").assertIsNotEnabled()
        screen.onNodeWithText("Rainy Window").performClick()
        screen.onNodeWithText("Continue").performClick()
        screen.runOnIdle {
            assertEquals(ImportStep.Reading, importer.state.value.step)
            assertEquals(1, importer.state.value.total)
        }
    }

    @Test
    fun selectAllTicksEveryOneAndTurnsIntoSelectNone() {
        val importer = importer(FakeSpotify(playlists(3)))
        pickFrom(importer)
        screen.onNodeWithText("Select all").performClick()
        screen.onNodeWithText("Morning Commute").assertIsOn()
        screen.onNodeWithText("Rainy Window").assertIsOn()
        screen.onNodeWithText("Kitchen Dancing").assertIsOn()
        screen.onNodeWithText("Continue").assertIsEnabled()
        screen.onNodeWithText("Select none").performClick()
        screen.onNodeWithText("Morning Commute").assertIsOff()
        screen.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun aFewPlaylistsHaveTheButtonsOnceAtTheEnd() {
        pickFrom(importer(FakeSpotify(playlists(8))))
        screen.onNode(hasScrollAction()).performScrollToNode(hasText("Cancel"))
        screen.onAllNodesWithText("Cancel").assertCountEquals(1)
    }

    @Test
    fun moreThanEightHaveTheButtonsBeforeTheListToo() {
        val importer = importer(FakeSpotify(playlists(12)))
        pickFrom(importer)
        // Without scrolling to the end.
        screen.onNodeWithText("Continue").assertIsDisplayed().assertIsNotEnabled()
        screen.onNodeWithText("Cancel").performClick()
        screen.runOnIdle { assertEquals(ImportStep.None, importer.state.value.step) }
    }

    @Test
    fun anAccountWithoutPlaylists() {
        val importer = importer(FakeSpotify(emptyList()))
        pickFrom(importer)
        screen.onNodeWithText("There are no playlists on this Spotify account.").assertIsDisplayed()
        screen.onNodeWithText("Select all").assertDoesNotExist()
        screen.onNodeWithText("Continue").assertIsNotEnabled()
        screen.onNodeWithText("Cancel").performClick()
        screen.runOnIdle { assertEquals(ImportStep.None, importer.state.value.step) }
    }

    @Test
    fun aSignInThatEndsWhileReadingAsksForANewOne() {
        val importer = importer(FakeSpotify(playlists(3)) { throw ImportError(ImportProblem.SpotifySignedOut) })
        pickFrom(importer)
        screen.onNodeWithText("Morning Commute").performClick()
        screen.onNodeWithText("Continue").performClick()
        screen.onNodeWithText("Spotify signed you out. Sign in again to go on.").assertIsDisplayed()
        // The tick is kept.
        screen.onNodeWithText("Morning Commute").assertIsOn()
        screen.onNode(hasScrollAction()).performScrollToNode(hasText("Cancel"))
        screen.onNodeWithText("Continue").assertDoesNotExist()
        screen.onAllNodesWithText("Sign in again")[0].performClick()
        assertEquals(listOf("sign in"), taps)
    }

    @Test
    fun playlistsWithoutSongsAreSaidOverThePicks() {
        val importer = importer(FakeSpotify(playlists(3)) { songs(0) })
        pickFrom(importer)
        screen.onNodeWithText("Morning Commute").performClick()
        screen.onNodeWithText("Continue").performClick()
        screen.onNodeWithText("There are no songs in that list.").assertIsDisplayed()
        screen.onNodeWithText("Morning Commute").assertIsOn()
    }

    // ------------------------------------------------------------------ reading

    @Test
    fun readingSpotifySaysHowFarItIs() {
        screen.show { ImportScreen { item { ReadingStep(ImportState(ImportStep.Reading, running = true, done = 2, total = 5)) { taps += "cancel" } } } }
        screen.onNodeWithText("Reading your Spotify playlists", substring = true).assertIsDisplayed()
        screen.onNodeWithText("2 of 5", substring = true).assertIsDisplayed()
        screen.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), taps)
    }

    @Test
    fun readingWithoutACountShowsThatItLoads() {
        screen.show { ImportScreen { item { ReadingStep(ImportState(ImportStep.Reading, running = true)) {} } } }
        screen.onNodeWithText("Reading the playlists…").assertIsDisplayed()
        screen.onNodeWithContentDescription("Loading").assertIsDisplayed()
    }

    // ------------------------------------------------------------------ what and where to

    private fun chooseIn(importer: Importer, signedIn: Boolean) {
        screen.show {
            val s = importer.collected()
            ImportScreen { choosing(importer, s, signedIn) }
        }
        screen.runOnIdle { importer.readLink("made-up link") }
    }

    @Test
    fun signedOutTheyGoOnThePhoneAndNothingChosenFindsNothing() {
        chooseIn(importer(), signedIn = false)
        screen.onNodeWithText("Save to", ignoreCase = true).assertDoesNotExist()
        screen.onNodeWithText("You're not signed in to YouTube Music, so the playlists are saved on this phone.").assertIsDisplayed()
        screen.onNodeWithText("Find the songs").assertIsEnabled()
        screen.onNodeWithText("Morning Commute").assertIsOn().performClick().assertIsOff()
        screen.onNodeWithText("Rainy Window").performClick()
        screen.onNodeWithText("Find the songs").assertIsNotEnabled()
    }

    @Test
    fun signedInThereIsAChoiceOfWhereTo() {
        val importer = importer(account = "made-up")
        chooseIn(importer, signedIn = true)
        screen.onNodeWithText("Only in this app").performClick()
        screen.runOnIdle { assertEquals(ImportTo.Phone, importer.state.value.to) }
        screen.onNodeWithText("Private playlists on your account").performClick()
        screen.runOnIdle { assertEquals(ImportTo.Account, importer.state.value.to) }
    }
}
