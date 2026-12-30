package io.github.grapedjuice.ytmrs.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.ui.settings.DownloadCounter
import io.github.grapedjuice.ytmrs.ui.uiFont
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class AboutCounterTest {
    @get:Rule
    val rule = createComposeRule()

    @After
    fun tidy() {
        uiFont = null
    }

    @Test
    fun theCountIsShownOnceItIsThere() {
        var downloads by mutableStateOf<Long?>(null)
        rule.show { DownloadCounter(downloads) }
        rule.onNodeWithText("Counting downloads…").assertIsDisplayed()

        downloads = 1
        rule.onNodeWithText("1 download and counting").assertIsDisplayed()

        downloads = 12_345
        rule.onNodeWithText("12,345 downloads and counting").assertIsDisplayed()
        rule.onNodeWithText("Aeri").assertIsDisplayed().captureRoboImage("build/outputs/roborazzi/about_counter.png")
    }
}
