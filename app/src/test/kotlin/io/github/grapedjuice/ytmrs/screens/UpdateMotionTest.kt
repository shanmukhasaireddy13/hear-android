package io.github.grapedjuice.ytmrs.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LaterWindToSettingsHero
import io.github.grapedjuice.ytmrs.ui.UpdateSuccessHero
import java.io.File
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
class UpdateMotionTest {
    @get:Rule val screen = createComposeRule()

    private fun frame(name: String, advance: Long): android.graphics.Bitmap {
        screen.mainClock.advanceTimeBy(advance)
        val bitmap = screen.onRoot().captureToImage().asAndroidBitmap()
        val output = File("build/outputs/update-motion/$name.png")
        output.parentFile?.mkdirs()
        output.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return bitmap
    }

    @Test fun versionRollAndRestoredEar() {
        var finished = 0
        screen.mainClock.autoAdvance = false
        screen.setContent {
            Box(Modifier.size(340.dp).background(Color(0xFF0B0B0C))) {
                UpdateSuccessHero("0.0.3", "0.0.4") { finished++ }
            }
        }
        val before = frame("previous", 1200)
        val after = frame("installed", 1050)
        assertTrue(!before.sameAs(after))
        frame("restored", 2700)
        assertEquals(0, finished)
        screen.mainClock.advanceTimeBy(700)
        screen.runOnIdle { assertEquals(1, finished) }
    }

    @Test fun cableFinishesBeforeDismissal() {
        var finished = 0
        screen.mainClock.autoAdvance = false
        screen.setContent {
            Box(Modifier.size(340.dp).background(Color(0xFF0B0B0C))) {
                LaterWindToSettingsHero("0.0.4") { finished++ }
            }
        }
        val turning = frame("turning", 2450)
        val wound = frame("wound", 2400)
        assertTrue(!turning.sameAs(wound))
        assertEquals(0, finished)
        screen.mainClock.advanceTimeBy(700)
        screen.runOnIdle { assertEquals(1, finished) }
    }
}
