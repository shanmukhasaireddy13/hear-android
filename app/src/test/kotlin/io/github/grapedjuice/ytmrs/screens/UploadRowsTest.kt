package io.github.grapedjuice.ytmrs.screens

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.ui.ArrivingNote
import io.github.grapedjuice.ytmrs.ui.FailedHead
import io.github.grapedjuice.ytmrs.ui.FailedRow
import io.github.grapedjuice.ytmrs.ui.DeletingCard
import io.github.grapedjuice.ytmrs.ui.Deletion
import io.github.grapedjuice.ytmrs.ui.UploadingCard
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
class UploadRowsTest {
    @get:Rule
    val screen = createComposeRule()

    private val cancelled = mutableListOf<Long>()
    private var all = 0
    private var retried = 0
    private var dismissed = 0

    @After
    fun reset() {
        uiFont = null
    }

    private fun sendingCard() {
        val uploads = mutableStateOf(sending)
        screen.show { Page { item { UploadingCard(uploads, { cancelled += it }, { all++ }) } } }
    }

    @Test
    fun theCardSaysWhereTheBatchIs() {
        sendingCard()
        screen.onNodeWithText("Uploading 2 of 7").assertIsDisplayed()
        screen.onNodeWithText("42%").assertIsDisplayed()
        screen.onNodeWithContentDescription("Upload progress").assertRangeInfoEquals(ProgressBarRangeInfo(0.42f, 0f..1f))
        screen.onNodeWithText("Nine Green Ladders.mp3").assertIsDisplayed()
        // Five have a row; the sixth on its way is only counted.
        screen.onNodeWithText("Slow Ferry.mp3").assertDoesNotExist()
        screen.onNodeWithText("and 1 more").assertIsDisplayed()
    }

    @Test
    fun deletingSaysHowFarItIsAndStops() {
        val deletion = Deletion(4)
        var stopped = 0
        screen.show { Page { item { DeletingCard(deletion) { stopped++ } } } }
        screen.onNodeWithText("Deleting 1 of 4").assertIsDisplayed()
        deletion.done.value = 2
        screen.onNodeWithText("Deleting 3 of 4").assertIsDisplayed()
        screen.onNodeWithContentDescription("Delete progress").assertRangeInfoEquals(ProgressBarRangeInfo(0.5f, 0f..1f))
        // The last one is over with a moment before the card goes.
        deletion.done.value = 4
        screen.onNodeWithText("Deleting 4 of 4").assertIsDisplayed()
        screen.onNodeWithText("Stop").performClick()
        assertEquals(1, stopped)
    }

    @Test
    fun aSongsCrossCancelsThatSong() {
        sendingCard()
        screen.onNodeWithContentDescription("Cancel uploading Paper Kite Parade.flac").performClick()
        assertEquals(listOf(3L), cancelled)
        assertEquals(0, all)
    }

    @Test
    fun cancelAllCancelsAll() {
        sendingCard()
        screen.onNodeWithText("Cancel all").performClick()
        assertEquals(1, all)
        assertEquals(emptyList<Long>(), cancelled)
    }

    private fun failedRow(problem: UploadProblem) = screen.show {
        Page { item { FailedRow(failed(1, "Slow Ferry.mp3", problem), { retried++ }, { dismissed++ }) } }
    }

    @Test
    fun aFailureThatCanEndBetterOffersTryAgain() {
        failedRow(UploadProblem.Offline)
        screen.onNodeWithText("No connection").assertIsDisplayed()
        screen.onNodeWithContentDescription("Try again to upload Slow Ferry.mp3").performClick()
        assertEquals(1, retried)
        assertEquals(0, dismissed)
        screen.onNodeWithContentDescription("Dismiss Slow Ferry.mp3").performClick()
        assertEquals(1, retried)
        assertEquals(1, dismissed)
    }

    @Test
    fun aFailureThatStaysOneHasNoTryAgain() {
        failedRow(UploadProblem.TooLarge)
        screen.onNodeWithText("Larger than 300 MB").assertIsDisplayed()
        screen.onNodeWithText("Try again").assertDoesNotExist()
        screen.onNodeWithContentDescription("Try again to upload Slow Ferry.mp3").assertDoesNotExist()
        screen.onNodeWithContentDescription("Dismiss Slow Ferry.mp3").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun clearOverTheFailedOnes() {
        var cleared = 0
        screen.show { Page { item { FailedHead { cleared++ } } } }
        screen.onNodeWithText("Not uploaded").assertIsDisplayed()
        screen.onNodeWithText("Clear").performClick()
        assertEquals(1, cleared)
    }

    @Test
    fun uploadedSongsThatAreStillProcessed() {
        var checked = 0
        screen.show { Page { item { ArrivingNote(3, { checked++ }, { dismissed++ }) } } }
        screen.onNodeWithText("3 songs uploaded. YouTube Music may take a few minutes to process them, then they show up here.").assertIsDisplayed()
        screen.onNodeWithText("Check again").performClick()
        assertEquals(1, checked)
        assertEquals(0, dismissed)
        screen.onNodeWithContentDescription("Dismiss").performClick()
        assertEquals(1, checked)
        assertEquals(1, dismissed)
    }
}
