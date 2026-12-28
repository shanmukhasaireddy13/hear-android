package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.github.grapedjuice.ytmrs.ui.AccentChoice
import io.github.grapedjuice.ytmrs.ui.BackdropKind
import io.github.grapedjuice.ytmrs.ui.CoverColors
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookBackground
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.ThemeSpec
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.specOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colors of the Liquid Glass look: text on glass reads whatever is under the glass. */
class GlassTokensTest {
    private val covers: List<CoverColors?> = buildList {
        add(null)
        add(CoverColors(Color(0xFF4A4A4E), Color(0xFFECEAEE), neutral = true))
        for (h in 0 until 360 step 30) for (l in listOf(0.2f, 0.5f, 0.8f)) add(CoverColors(Palette.hslColor(h.toFloat(), 0.6f, l), Palette.hslColor(h + 20f, 0.9f, 0.6f)))
    }
    private val accents = listOf(null, AccentChoice.Fixed(0xFF3048), AccentChoice.Fixed(0xFFFFFF), AccentChoice.Fixed(0x000000), AccentChoice.Fixed(0x4FA8FF))

    private fun spec(mode: LookMode, accent: AccentChoice? = null, background: LookBackground = LookBackground.Theme): ThemeSpec =
        specOf(Look(mode = mode, style = LookStyle.Glass, accent = accent, background = background), systemDark = true)

    private fun each(check: (Tokens, ThemeSpec) -> Unit) {
        for (mode in listOf(LookMode.Light, LookMode.Dark, LookMode.Black)) for (accent in accents) for (cover in covers) {
            val s = spec(mode, accent)
            check(Palette.tokens(cover, s), s)
        }
    }

    /** What glass of the color [tint] looks like over a page of the color [under]: held back, then tinted, as it is drawn. */
    private fun over(under: Color, tint: Color, strength: Float): Color {
        val limit = GlassInk.limit(tint)
        fun held(a: Float, b: Float) = if (GlassInk.dark(tint)) minOf(a, b) else maxOf(a, b)
        return tint.copy(alpha = strength).compositeOver(Color(held(under.red, limit.red), held(under.green, limit.green), held(under.blue, limit.blue)))
    }

    private val pages = listOf(Color.White, Color.Black, Color(0xFF808080), Color.Red, Color.Yellow, Color.Cyan, Color.Blue)

    private fun reads(what: String, text: Color, tint: Color, strength: Float, min: Double) {
        for (page in pages) {
            val on = over(page, tint, strength)
            val c = Palette.contrast(text, on)
            assertTrue("$what over $page: $c to 1, $text on $on", c >= min - 0.03)
        }
    }

    @Test
    fun textOnBarsReads() = each { t, _ ->
        for (tint in listOf(t.navBg, t.miniBg, t.menu)) {
            reads("text", t.text, tint, GlassKind.Bar.tint, 4.5)
            reads("dim", t.dim, tint, GlassKind.Bar.tint, 4.5)
            reads("an accent icon", t.accentText, tint, GlassKind.Bar.tint, 3.0)
            // Round buttons are clearer: they carry an icon, or a title in the main text color.
            reads("text on a button", t.text, tint, GlassKind.Button.tint, 4.5)
        }
        reads("a tab", t.navFgDim, t.navBg, GlassKind.Bar.tint, 4.5)
    }

    @Test
    fun theSelectedTabReadsOnItsDrop() = each { t, _ ->
        val on = t.navSel.compositeOver(GlassInk.worst(t.navBg, GlassKind.Bar.tint))
        val c = Palette.contrast(t.navSelFg, on)
        assertTrue("$c to 1, ${t.navSelFg} on $on", c >= 4.5 || t.navSel.alpha <= 0.11f)
        assertTrue("$c to 1, ${t.navSelFg} on $on", c >= 3.5)
    }

    @Test
    fun textOnSheetsReads() = each { t, _ ->
        for (tint in listOf(t.menu, t.search)) {
            reads("text", t.text, tint, GlassKind.Sheet.tint, 7.0)
            reads("dim", t.dim, tint, GlassKind.Sheet.tint, 4.5)
            reads("faint", t.faint, tint, GlassKind.Sheet.tint, 4.5)
            reads("accent text", t.accentText, tint, GlassKind.Sheet.tint, 4.5)
            reads("an error", t.error, tint, GlassKind.Sheet.tint, 4.5)
        }
    }

    @Test
    fun aToastReads() = each { t, _ ->
        reads("a toast", t.toastText, t.toastBg, TOAST, 7.0)
        reads("its button", if (t.light) t.accentText else t.accentOnDark, t.toastBg, TOAST, 4.5)
        assertEquals("a toast is as light as the pages", !t.light, GlassInk.dark(t.toastBg))
    }

    /** A button filled with the accent: what is on it reads nearly as well as on the plain accent. */
    @Test
    fun accentGlassReads() = each { t, _ ->
        reads("on the accent", t.onAccent, t.accent, FILLED, 3.5)
    }

    /** A switch that is on tells its thumb from its track, however pale the accent is. */
    @Test
    fun theThumbOfASwitchIsSeen() {
        each { t, _ ->
            val c = Palette.contrast(thumbOn(t.accent), t.accent)
            assertTrue("$c to 1 on ${t.accent}", c >= THUMB_LEAST)
        }
        assertEquals(Color.White, thumbOn(Palette.fallbackAccent))
        assertEquals(Palette.base, thumbOn(Color(0xFFECEAEE)))
    }

    /** A page with a cover of its own has its colors made for glass twice. */
    @Test
    fun aSecondTimeChangesNothing() = each { t, s ->
        assertEquals(t, glassTokens(t, s))
        assertEquals(t.navBg.alpha, 1f, 0f)
        assertEquals(t.miniBg.alpha, 1f, 0f)
    }

    @Test
    fun theCoverIsBehindItUnlessSomethingElseIsPicked() {
        assertEquals(BackdropKind.Cover, spec(LookMode.Dark).pages)
        assertEquals(BackdropKind.Cover, spec(LookMode.Dark).player)
        val picked = LookBackground.entries.first { it.kind != null && it.kind != BackdropKind.Cover }
        assertEquals(picked.kind, spec(LookMode.Dark, background = picked).pages)
    }
}
