package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.github.grapedjuice.ytmrs.ui.AccentChoice
import io.github.grapedjuice.ytmrs.ui.CoverColors
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.specOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colors on a sheet of glass: they read on it, and on the boxes and fields that lie on it, whatever is under the sheet. */
class GlassSheetTest {
    private fun each(check: (Tokens) -> Unit) {
        val covers = listOf(null, CoverColors(Color(0xFF4A4A4E), Color(0xFFECEAEE), neutral = true)) +
            (0 until 360 step 30).map { CoverColors(Palette.hslColor(it.toFloat(), 0.6f, 0.5f), Palette.hslColor(it + 20f, 0.9f, 0.6f)) }
        for (mode in listOf(LookMode.Light, LookMode.Dark, LookMode.Black)) {
            for (accent in listOf(null, AccentChoice.Fixed(0xFFFFFF), AccentChoice.Fixed(0x000000), AccentChoice.Fixed(0x4FA8FF))) {
                val spec = specOf(Look(mode = mode, style = LookStyle.Glass, accent = accent), systemDark = true)
                for (cover in covers) check(Palette.tokens(cover, spec))
            }
        }
    }

    private fun reads(what: String, text: Color, on: Color) {
        val c = Palette.contrast(text, on)
        assertTrue("$what: $c to 1, $text on $on", c >= 4.47)
    }

    @Test
    fun textReadsOnASheetAndOnWhatLiesOnIt() = each { t ->
        val own = sheetTokens(t)
        for (strength in listOf(GlassKind.Sheet.tint, TALL_SHEET)) {
            val bare = GlassInk.worst(t.menu, strength)
            val box = t.surface.compositeOver(bare)
            val field = t.surface2.compositeOver(bare)
            for (on in listOf(bare, box, field, t.surface.compositeOver(box))) {
                reads("text", own.text, on)
                reads("dim", own.dim, on)
                reads("faint", own.faint, on)
            }
            for (on in listOf(bare, box)) {
                reads("accent text", own.accentText, on)
                reads("an error", own.error, on)
                reads("text on a lit row", own.text, t.accentSoft.compositeOver(on))
            }
        }
    }

    @Test
    fun onlyTheInkIsAnother() = each { t ->
        assertEquals(t, sheetTokens(t).copy(text = t.text, dim = t.dim, faint = t.faint, accentText = t.accentText, error = t.error))
    }

    @Test
    fun aTallSheetIsMoreSolid() = assertTrue(TALL_SHEET > GlassKind.Sheet.tint)
}
