package io.github.grapedjuice.ytmrs.widget

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetColorsTest {
    @Test
    fun wordsReadOnTheBrightestCover() {
        for (c in listOf(Color.White, Color.Yellow, Color(0xFFF09628), Color(0xFF78BEF0), Color(0xFFFF96C8))) {
            assertTrue("$c", WidgetColors.contrast(WidgetColors.readable(c)) >= 4.5)
        }
    }

    @Test
    fun aDarkCoverKeepsItsColor() {
        for (c in listOf(Color.Black, Color(0xFF4A4A4E), Color(0xFF8A2433), Color(0xFF26222A))) assertEquals(c, WidgetColors.readable(c))
    }
}
