package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.settings.CoversGroup
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The switches for animated covers, in Settings › Theme. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class AnimatedCoversTest {
    @get:Rule
    val screen = createComposeRule()

    private val saved get() = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("look", Context.MODE_PRIVATE)

    @Before
    fun nothingPicked() {
        saved.edit().clear().commit()
    }

    @After
    fun reset() {
        saved.edit().clear().commit()
        uiFont = null
    }

    private fun covers(style: LookStyle = LookStyle.Aeri) {
        val prefs = savedLook(style)
        screen.show(style, prefs) {
            Page {
                item { Spacer(Modifier.height(24.dp)) }
                item { CoversGroup(prefs) }
            }
        }
    }

    private fun row(title: String) = screen.onNodeWithText(title)

    /** What is picked is written off the main thread. */
    private fun waitForSaved(animated: Boolean, wifi: Boolean) = screen.waitUntil(5_000) {
        saved.getBoolean("animated_covers", !animated) == animated && saved.getBoolean("animated_covers_wifi", !wifi) == wifi
    }

    @Test
    fun offUntilPicked() {
        covers()
        row("Animated covers").assertIsDisplayed().assertIsEnabled().assertIsOff()
        row("Only on Wi-Fi").assertDoesNotExist()
    }

    @Test
    fun turnedOnItKeepsToWifiAndBothAreSaved() {
        covers()
        row("Animated covers").performClick().assertIsOn()
        row("Only on Wi-Fi").assertIsDisplayed().assertIsOn()
        waitForSaved(animated = true, wifi = true)
        row("Only on Wi-Fi").performClick().assertIsOff()
        waitForSaved(animated = true, wifi = false)
        val look = savedLook().look.value!!
        assertEquals(true to false, look.animatedCovers to look.clipsOnWifi)
    }

    @Test
    fun turnedOffTheWifiRowGoes() {
        saved.edit().putBoolean("animated_covers", true).commit()
        covers()
        row("Only on Wi-Fi").assertIsDisplayed()
        row("Animated covers").performClick().assertIsOff()
        row("Only on Wi-Fi").assertDoesNotExist()
        waitForSaved(animated = false, wifi = true)
    }

    @Test
    fun hiddenCoversDoNotMoveAndShownAgainTheyDoAsBefore() {
        saved.edit().putBoolean("animated_covers", true).putBoolean("animated_covers_wifi", false).commit()
        covers()
        row("Hide covers").performClick().assertIsOn()
        row("Animated covers").assertIsNotEnabled().assertIsOff()
        row("There is nothing to move while covers are hidden.").assertIsDisplayed()
        row("Only on Wi-Fi").assertDoesNotExist()
        row("Hide covers").performClick().assertIsOff()
        row("Animated covers").assertIsEnabled().assertIsOn()
        row("There is nothing to move while covers are hidden.").assertDoesNotExist()
        row("Only on Wi-Fi").assertIsOff()
    }

    // ------------------------------------------------------------------ pictures

    private fun picture(name: String, style: LookStyle = LookStyle.Aeri) {
        saved.edit().putBoolean("animated_covers", true).commit()
        covers(style)
        // With large text it is below the edge.
        row("Only on Wi-Fi").performScrollTo()
        screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun onAeri() = picture("animated_covers_aeri")

    @Test
    fun onMaterial() = picture("animated_covers_material", LookStyle.Material)

    @Test
    fun onGlass() = picture("animated_covers_glass", LookStyle.Glass)

    @Test
    @Config(fontScale = 2f)
    fun onLargeText() = picture("animated_covers_font2")

    @Test
    @Config(qualifiers = SMALL)
    fun onSmallScreen() = picture("animated_covers_320dp")
}
