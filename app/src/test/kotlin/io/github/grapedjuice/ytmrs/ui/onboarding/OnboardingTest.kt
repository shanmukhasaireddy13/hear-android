package io.github.grapedjuice.ytmrs.ui.onboarding

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.screens.PHONE
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Motion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class OnboardingTest {
    @get:Rule
    val screen = createComposeRule()

    @Test
    fun getStartedAdvancesToShowcaseAndTriggersActions() {
        val played = mutableListOf<String>()
        var imported = false
        var finished = false
        val sampleTrack = Track(
            id = "vid_blinding",
            title = "Blinding Lights",
            artists = listOf(Link("The Weeknd", null)),
        )

        screen.setContent {
            CompositionLocalProvider(LocalMotion provides Motion(dm = 0f, fm = 0f, reduce = true)) {
                OnboardingFlow(
                    playerState = PlayerState(),
                    resolveTrack = { song -> if (song.id == "blinding_lights") sampleTrack else null },
                    onPlayTrack = { played += it.id },
                    onTogglePlayPause = {},
                    onImportSpotify = { imported = true },
                    onDone = { finished = true },
                    onError = {},
                )
            }
        }

        // Page 1: Get started
        screen.onNodeWithText("Get started").assertIsDisplayed().performClick()

        // Page 2: Showcase
        screen.onNodeWithText("Hear it for yourself.").assertIsDisplayed()
        screen.onNodeWithText("Zero ads, ever").assertIsDisplayed()
        screen.onNodeWithText("Anywhere, anytime").assertIsDisplayed()

        // Play a fixed showcase song
        screen.onNodeWithText("Blinding Lights").performScrollTo().performClick()
        assertEquals(listOf("vid_blinding"), played)

        // Import from Spotify button
        screen.onNodeWithText("Import from Spotify").performClick()
        assertTrue(imported)

        // Start listening button
        screen.onNodeWithText("Start listening").performClick()
        assertTrue(finished)
    }

    @Test
    fun skipCompletesOnboardingFromFirstPage() {
        var skipped = false
        screen.setContent {
            CompositionLocalProvider(LocalMotion provides Motion(dm = 0f, fm = 0f, reduce = true)) {
                OnboardingFlow(
                    playerState = PlayerState(),
                    resolveTrack = { null },
                    onPlayTrack = {},
                    onTogglePlayPause = {},
                    onImportSpotify = {},
                    onDone = { skipped = true },
                    onError = {},
                )
            }
        }
        screen.onNodeWithText("Skip").assertIsDisplayed().performClick()
        assertTrue(skipped)
    }
}
