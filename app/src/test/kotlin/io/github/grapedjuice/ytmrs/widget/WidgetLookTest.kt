package io.github.grapedjuice.ytmrs.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetLookTest {
    @Test
    fun oneRowIsTheStripAndTwoTheCard() {
        // A 4 x 1 and a 4 x 2 on a phone 411 dp wide, whichever of the two was picked.
        assertEquals(WidgetLook(card = false, like = false, next = true), WidgetLook.of(364, 84, cardByDefault = true))
        assertEquals(WidgetLook(card = true, like = true, next = true), WidgetLook.of(364, 188, cardByDefault = false))
    }

    @Test
    fun aNarrowOneDropsButtonsBeforeTheTitle() {
        assertEquals(WidgetLook(card = false, like = false, next = false), WidgetLook.of(180, 84, cardByDefault = false))
        assertEquals(WidgetLook(card = true, like = false, next = true), WidgetLook.of(180, 188, cardByDefault = true))
    }

    @Test
    fun wordsThatDoNotFitAreLeftOutAndNotCutOff() {
        assertFalse(WidgetLook.of(364, 118, cardByDefault = true).album)
        assertTrue(WidgetLook.of(364, 124, cardByDefault = true).album)
        assertTrue(WidgetLook.of(364, 188, cardByDefault = true, font = 2f).album)
        val large = WidgetLook.of(364, 130, cardByDefault = true, font = 1.3f)
        assertTrue(large.card)
        assertFalse(large.album)
        assertFalse(WidgetLook.of(364, 130, cardByDefault = true, font = 2f).card)
    }

    @Test
    fun aLauncherThatSaysNoSizeGetsTheKindPicked() {
        assertTrue(WidgetLook.of(0, 0, cardByDefault = true).card)
        val strip = WidgetLook.of(0, 0, cardByDefault = false)
        assertFalse(strip.card)
        assertTrue(strip.next)
    }
}
