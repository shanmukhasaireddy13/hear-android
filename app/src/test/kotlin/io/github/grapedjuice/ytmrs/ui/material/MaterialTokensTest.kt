package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.hct.Hct
import io.github.grapedjuice.ytmrs.ui.AccentChoice
import io.github.grapedjuice.ytmrs.ui.BackdropKind
import io.github.grapedjuice.ytmrs.ui.CoverBlur
import io.github.grapedjuice.ytmrs.ui.CoverColors
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookBackground
import io.github.grapedjuice.ytmrs.ui.LookMode
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.ThemeSpec
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Tone
import io.github.grapedjuice.ytmrs.ui.specOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The colors of the Material You look: made from the right thing, in Material's tones, and all of them can be read. */
class MaterialTokensTest {
    private val covers: List<CoverColors?> = buildList {
        add(null)
        add(CoverColors(Color(0xFF4A4A4E), Color(0xFFECEAEE), neutral = true))
        for (h in 0 until 360 step 30) for (l in listOf(0.2f, 0.75f)) add(CoverColors(Palette.hslColor(h.toFloat(), 0.6f, l), Palette.hslColor(h + 20f, 0.9f, 0.6f)))
    }

    private fun spec(mode: LookMode, accent: AccentChoice? = null, background: LookBackground = LookBackground.Theme): ThemeSpec =
        specOf(Look(mode = mode, style = LookStyle.Material, accent = accent, background = background), systemDark = true)

    private fun ThemeSpec.onWallpaper() = copy(wallpaper = if (tone == Tone.Light) lightColorScheme() else darkColorScheme())

    private val modes = listOf(LookMode.Light, LookMode.Dark, LookMode.Black)

    private fun reads(what: String, text: Color, on: Color, min: Double = 4.5) {
        val c = Palette.contrast(text.compositeOver(on), on)
        assertTrue("$what: $c to 1, $text on $on", c >= min - 0.02)
    }

    private fun readable(t: Tokens, spec: ThemeSpec, cover: CoverColors?) {
        val blurs = cover != null
        val pages = if (blurs && spec.pages == BackdropKind.Cover && spec.tone != Tone.Black) {
            listOf(CoverBlur.gray(if (t.light) CoverBlur.LIGHT_LEAST else CoverBlur.PAGE_MOST))
        } else {
            listOf(t.bg, t.bgTop) + listOf(t.tint1, t.tint2, t.tint3).map { it.compositeOver(t.bgTop) }
        }
        for (on in pages + listOf(t.surface, t.menu, t.miniBg, t.navBg)) {
            reads("text", t.text, on, 7.0)
            reads("dim", t.dim, on)
            reads("faint", t.faint, on)
            reads("accent text", t.accentText, on)
            reads("error", t.error, on)
        }
        for (on in listOf(t.surface2, t.accentSoft)) {
            reads("text", t.text, on, 7.0)
            reads("dim", t.dim, on)
            reads("accent text", t.accentText, on)
        }
        reads("on accent", t.onAccent, t.accent)
        reads("chosen chip", t.chipSelFg, t.chipSelBg)
        reads("tab", t.navFgDim, t.navBg)
        reads("chosen tab", t.navSelFg, t.navSel)
        reads("toast", t.toastText, t.toastBg)
        reads("undo", t.accentOnDark, t.toastBg)
        reads("np button", t.npText, t.npChip)
        val np = if (blurs && spec.player == BackdropKind.Cover) {
            listOf(CoverBlur.gray(if (t.light) CoverBlur.LIGHT_LEAST else CoverBlur.PLAYER_MOST))
        } else {
            listOf(t.npTop, t.npMid, t.npLow) + listOf(t.npLight1, t.npLight2, t.npLight3).map { it.compositeOver(t.npTop) }
        }
        for (on in np) {
            reads("np text", t.npText, on, 7.0)
            reads("np dim", t.npDim, on)
            reads("lyrics", t.lit, on, 7.0)
        }
    }

    @Test
    fun everythingCanBeRead() {
        for (mode in modes) for (background in LookBackground.entries) for (cover in covers) {
            val fixed = listOf(AccentChoice.Fixed(0xFF3048), AccentChoice.Fixed(0xFFB347), AccentChoice.Fixed(0x000000), AccentChoice.Fixed(0xFFFFFF))
            for (accent in fixed + AccentChoice.Cover) {
                val spec = spec(mode, accent, background)
                readable(Palette.tokens(cover, spec), spec, cover)
            }
            val spec = spec(mode, background = background).onWallpaper()
            readable(Palette.tokens(cover, spec), spec, cover)
        }
    }

    /** The line of a slider that is off stands out from the box or the sheet it is on, on a light page. */
    @Test
    fun aSliderThatIsOffIsSeen() {
        for (cover in covers) {
            val t = Palette.tokens(cover, spec(LookMode.Light))
            for (on in listOf(t.surface, t.menu)) reads("a line", t.text.copy(alpha = OFF_TRACK * SLIDER_OFF), on, 1.2)
        }
    }

    /** One color gives Material's own tones of its hue: 40 and 80 for what is filled, 98 and 6 for the page. */
    @Test
    fun aSeedGivesMaterialsTones() {
        fun hct(c: Color) = Hct.fromInt(c.toArgb())
        for (rgb in listOf(0xFF4FA8FF.toInt(), 0xFF3FD49A.toInt(), 0xFF9B6BFF.toInt())) {
            val seed = Color(rgb)
            for (light in listOf(true, false)) {
                val s = seedScheme(seed, light)
                assertEquals(if (light) 40.0 else 80.0, hct(s.primary).tone, 1.0)
                assertEquals(if (light) 98.0 else 6.0, hct(s.surface).tone, 1.0)
                val off = abs(hct(s.primary).hue - hct(seed).hue)
                assertTrue("hue off by $off", minOf(off, 360 - off) < 8.0)
            }
        }
        // Hardly any color for a cover without one.
        assertTrue(hct(seedScheme(Color(0xFFECEAEE), light = false, gray = true).primary).chroma < 20.0)
        // Asked for again, it is the same one.
        assertSame(seedScheme(Color.Red, light = true), seedScheme(Color.Red, light = true))
    }

    @Test
    fun blackIsBlack() {
        for (cover in covers) for (spec in listOf(spec(LookMode.Black, AccentChoice.Cover), spec(LookMode.Black).onWallpaper())) {
            val t = Palette.tokens(cover, spec)
            for (c in listOf(t.bg, t.bgTop, t.npTop, t.npMid, t.npLow)) assertEquals(Color.Black, c)
            // What stands on it is near black, and still apart from it.
            for (c in listOf(t.surface, t.menu, t.navBg, t.miniBg)) {
                assertNotEquals(Color.Black, c)
                assertTrue("$c", Palette.contrast(c, Color.Black) < 1.3)
            }
        }
    }

    @Test
    fun theWallpaperWinsOverTheCover() {
        for (mode in modes) {
            val spec = spec(mode).onWallpaper()
            val none = Palette.tokens(null, spec)
            val app = Palette.tokens(covers[5], spec)
            assertEquals(none.accent, app.accent)
            assertEquals(none.bg, app.bg)
            // A page with a cover of its own keeps the wallpaper's colors too.
            assertSame(app, Palette.onPage(Palette.tokens(covers[9], spec), app, spec))
        }
        // Without one (an older phone), or with the album art picked, the cover's.
        assertNotEquals(Palette.tokens(null, spec(LookMode.Dark)).accent, Palette.tokens(covers[12], spec(LookMode.Dark)).accent)
    }

    @Test
    fun aPageOfItsOwnHasItsCoversColorsOnTheAppsBackground() {
        for (mode in modes) for (background in LookBackground.entries) {
            val spec = spec(mode, AccentChoice.Cover, background)
            val app = Palette.tokens(covers[4], spec)
            for (cover in covers.filterNotNull()) {
                val own = Palette.tokens(cover, spec)
                val page = Palette.onPage(own, app, spec)
                assertEquals(app.bg, page.bg)
                assertEquals(app.bgTop, page.bgTop)
                assertEquals(own.accent, page.accent)
                assertSame(own.scheme, page.scheme)
                readable(page, spec, cover)
            }
        }
    }

    @Test
    fun thePagesAreFlatUnlessPicked() {
        for (mode in modes) for (cover in covers) {
            val t = Palette.tokens(cover, spec(mode, AccentChoice.Cover))
            assertEquals(t.bg, t.bgTop)
            assertEquals(t.npTop, t.npLow)
            assertEquals(0f, t.tint1.alpha + t.npLight1.alpha + t.npShade1.alpha, 0f)
        }
        val fade = Palette.tokens(covers[4], spec(LookMode.Dark, AccentChoice.Cover, LookBackground.Fade))
        assertNotEquals(fade.bg, fade.bgTop)
        assertEquals(fade.bg, fade.npLow)
    }
}
