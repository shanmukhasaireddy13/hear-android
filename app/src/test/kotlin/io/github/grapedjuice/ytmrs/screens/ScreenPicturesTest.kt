package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.player.transfer.ImportProblem
import io.github.grapedjuice.ytmrs.player.transfer.ImportState
import io.github.grapedjuice.ytmrs.player.transfer.ImportStep
import io.github.grapedjuice.ytmrs.player.transfer.SpotifySignIn
import io.github.grapedjuice.ytmrs.ui.ArrivingNote
import io.github.grapedjuice.ytmrs.ui.FailedHead
import io.github.grapedjuice.ytmrs.ui.FailedRow
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.UploadingCard
import io.github.grapedjuice.ytmrs.ui.transfer.ReadingStep
import io.github.grapedjuice.ytmrs.ui.transfer.Start
import io.github.grapedjuice.ytmrs.ui.transfer.picking
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Pictures of the import page and the upload rows. `recordRoborazziDebug` writes them to
 * app/build/outputs/roborazzi, `verifyRoborazziDebug` fails when one has changed; a plain test run
 * only draws them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class ScreenPicturesTest {
    @get:Rule
    val screen = createComposeRule()

    @After
    fun reset() {
        uiFont = null
    }

    private fun picture(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    // ------------------------------------------------------------------ uploads

    private fun uploading(name: String, style: LookStyle = LookStyle.Aeri) {
        val uploads = mutableStateOf(sending)
        screen.show(style) {
            Page {
                item { Spacer(Modifier.height(24.dp)) }
                item { UploadingCard(uploads, {}, {}) }
            }
        }
        picture(name)
    }

    @Test
    fun uploadingAeri() = uploading("uploading_aeri")

    @Test
    fun uploadingMaterial() = uploading("uploading_material", LookStyle.Material)

    @Test
    fun uploadingGlass() = uploading("uploading_glass", LookStyle.Glass)

    @Test
    @Config(fontScale = 2f)
    fun uploadingLargeText() = uploading("uploading_font2")

    @Test
    @Config(qualifiers = SMALL)
    fun uploadingSmallScreen() = uploading("uploading_320dp")

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun uploadingLandscape() = uploading("uploading_landscape")

    @Test
    fun failedUploads() {
        screen.show {
            Page {
                item { Spacer(Modifier.height(24.dp)) }
                item { FailedHead {} }
                item { FailedRow(failed(1, "Slow Ferry.mp3", UploadProblem.Offline), {}, {}) }
                item { FailedRow(failed(2, "A Very Long Name For A Song That Surely Does Not Fit On One Line.flac", UploadProblem.TooLarge), {}, {}) }
                item { FailedRow(failed(3, "Teapot Weather.ogg", UploadProblem.NotAllowed), {}, {}) }
            }
        }
        picture("upload_failed_aeri")
    }

    @Test
    fun processingUploads() {
        screen.show {
            Page {
                item { Spacer(Modifier.height(24.dp)) }
                item { ArrivingNote(3, {}, {}) }
            }
        }
        picture("upload_processing_aeri")
    }

    // ------------------------------------------------------------------ import

    private fun start(name: String, spotify: SpotifySignIn.State, problem: ImportProblem? = null) {
        screen.show { ImportScreen { item { Start(spotify, problem, {}, {}, {}, {}, {}) } } }
        picture(name)
    }

    @Test
    fun startSignedOut() = start("import_start_signed_out_aeri", SpotifySignIn.State.SignedOut)

    @Test
    fun startSignedIn() = start("import_start_signed_in_aeri", SpotifySignIn.State.SignedIn)

    @Test
    fun startExpired() = start("import_start_expired_aeri", SpotifySignIn.State.SignedIn, ImportProblem.SpotifySignedOut)

    @Test
    fun startNoSongs() = start("import_start_no_songs_aeri", SpotifySignIn.State.SignedOut, ImportProblem.NoSongs)

    private fun picker(name: String, style: LookStyle = LookStyle.Aeri, count: Int = 4, ticked: List<String> = listOf("list-1")) {
        val importer = importer(FakeSpotify(playlists(count)))
        screen.show(style) {
            val s = importer.collected()
            ImportScreen { picking(importer, s) {} }
        }
        screen.runOnIdle {
            importer.readLibrary()
            ticked.forEach { importer.pick(it) }
        }
        picture(name)
    }

    @Test
    fun pickerAeri() = picker("import_picker_aeri")

    @Test
    fun pickerNothingTicked() = picker("import_picker_nothing_ticked_aeri", ticked = emptyList())

    @Test
    fun pickerMany() = picker("import_picker_12_aeri", count = 12)

    @Test
    fun pickerEmpty() = picker("import_picker_empty_aeri", count = 0, ticked = emptyList())

    @Test
    fun pickerMaterial() = picker("import_picker_material", LookStyle.Material)

    @Test
    fun pickerGlass() = picker("import_picker_glass", LookStyle.Glass)

    @Test
    @Config(fontScale = 2f)
    fun pickerLargeText() = picker("import_picker_font2")

    @Test
    @Config(qualifiers = SMALL)
    fun pickerSmallScreen() = picker("import_picker_320dp")

    @Test
    @Config(qualifiers = LANDSCAPE)
    fun pickerLandscape() = picker("import_picker_landscape")

    private fun reading(name: String, s: ImportState) {
        screen.show { ImportScreen { item { ReadingStep(s) {} } } }
        picture(name)
    }

    @Test
    fun readingCounted() = reading("import_reading_2_of_5_aeri", ImportState(ImportStep.Reading, running = true, done = 2, total = 5))

    @Test
    fun readingUncounted() = reading("import_reading_aeri", ImportState(ImportStep.Reading, running = true))
}
