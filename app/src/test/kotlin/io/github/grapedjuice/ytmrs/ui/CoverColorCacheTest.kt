package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The covers' colors in memory, the last one on the disk, and whose colors the app starts in. */
class CoverColorCacheTest {
    private val blue = CoverColors(Color(0xFF2040A0), Color(0xFF4FA8FF), brightness = 0.5f)
    private val gray = CoverColors(Color(0xFF4A4A4E), Color(0xFFECEAEE), neutral = true, brightness = 1f / 3f)

    @Test
    fun aCoverHasItsOwnColorsAndNoOthers() {
        val cache = CoverColorCache(4)
        assertNull(cache["a"])
        cache["a"] = blue
        cache["b"] = gray
        assertEquals(blue, cache["a"])
        assertEquals(gray, cache["b"])
        assertNull(cache["c"])
    }

    @Test
    fun theOneLongestUnusedGoesFirst() {
        val cache = CoverColorCache(2)
        cache["a"] = blue
        cache["b"] = gray
        cache["a"]
        cache["c"] = blue
        assertNull(cache["b"])
        assertEquals(blue, cache["a"])
        assertEquals(blue, cache["c"])
    }

    @Test
    fun thePinnedCoverOutlastsTheOthers() {
        val cache = CoverColorCache(1)
        cache.pin(LastCover("a", blue))
        cache["b"] = gray
        assertEquals(blue, cache["a"])
        assertEquals(gray, cache["b"])
        cache.pin(LastCover("c", blue))
        assertNull(cache["a"])
        assertEquals(blue, cache["c"])
    }

    @Test
    fun theLastCoverIsReadAsItWasWritten() {
        for (colors in listOf(blue, gray)) {
            val kept = LastCover("https://lh3.googleusercontent.com/a b=w1200", colors)
            assertEquals(kept, LastCover.decode(kept.encode()))
        }
    }

    @Test
    fun brokenValuesAreLeftAlone() {
        val broken = listOf(
            null, "", "cover", "1 2 false 0.5", "1 2 false 0.5 ", "x 2 false 0.5 a", "1 x false 0.5 a", "1 2 yes 0.5 a",
            "1 2 false x a", "1 2 false NaN a", "1 2 false 2.0 a", "99999999999 2 false 0.5 a",
        )
        for (line in broken) assertNull(line, LastCover.decode(line))
    }

    @Test
    fun theColorsStartInThePlayingCoverOrTheSavedOne() {
        assertEquals("now", startCover(playing = "now", saved = "saved", hidden = false))
        assertEquals("saved", startCover(playing = null, saved = "saved", hidden = false))
        assertNull(startCover(playing = null, saved = "saved", hidden = true))
        assertNull(startCover(playing = null, saved = null, hidden = false))
    }
}
