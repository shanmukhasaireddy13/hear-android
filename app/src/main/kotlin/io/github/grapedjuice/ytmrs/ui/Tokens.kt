package io.github.grapedjuice.ytmrs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.ui.glass.glassTokens
import io.github.grapedjuice.ytmrs.ui.material.MaterialPress
import io.github.grapedjuice.ytmrs.ui.material.materialOnPage
import io.github.grapedjuice.ytmrs.ui.material.materialTokens
import io.github.grapedjuice.ytmrs.ui.material.materialType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Every color the app draws with. Each one is derived from a single hue: the playing
 * song's cover, or a fixed red when nothing is playing or the cover has no color. The look in
 * use ([ThemeSpec]) says whether the pages are dark or light, and can fix some of them.
 */
@Immutable
data class Tokens(
    val bg: Color,
    /** The top of the background behind the pages, which fades down into [bg] ([PageFade]); [bg] itself where there is no fade. */
    val bgTop: Color,
    val surface: Color,
    val surface2: Color,
    val menu: Color,
    val search: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val accent: Color,
    /** Text and icons in the accent: as light (on a light page as dark) as reading them takes. What is filled with the accent keeps [accent]. */
    val accentText: Color,
    val onAccent: Color,
    val accentSoft: Color,
    val navBg: Color,
    val navSel: Color,
    val navSelFg: Color,
    val navFgDim: Color,
    val miniBg: Color,
    val line: Color,
    val line2: Color,
    val ov2: Color,
    val fade: Color,
    val chipBg: Color,
    val chipSelBg: Color,
    val chipSelFg: Color,
    val placeholder: Color,
    /** Now Playing's backdrop: a vertical gradient from [npTop] through [npMid] to [npLow]. */
    val npTop: Color,
    val npMid: Color,
    val npLow: Color,
    /** Now Playing's soft lights, at their strength; clear when there are none. */
    val npLight1: Color,
    val npLight2: Color,
    val npLight3: Color,
    /** The lights that drift behind every page, at their strength; clear when there are none. */
    val tint1: Color,
    val tint2: Color,
    val tint3: Color,
    /** Over Now Playing's backdrop so its text reads: the edges, then top, middle and bottom. */
    val npEdge: Color,
    val npShade1: Color,
    val npShade2: Color,
    val npShade3: Color,
    /** Now Playing's text, quieter text, the seek bar's track, round buttons, and text on [npText]. */
    val npText: Color,
    val npDim: Color,
    val npTrack: Color,
    val npChip: Color,
    val onNpText: Color,
    /** Sung lyrics, and the glow around them. */
    val lit: Color,
    val litGlow: Color,
    /** Over what is held down. */
    val press: Color,
    /** Something went wrong, as text. */
    val error: Color,
    val toastBg: Color,
    val toastText: Color,
    /** The accent on something dark whatever the page is: a toast, a picture's shade. */
    val accentOnDark: Color,
    /** How strong shadows are, against the design's: on a light page the same black weighs more. */
    val shadow: Float,
    /** Dark text on a light page: the phone's status icons have to be dark too. */
    val light: Boolean,
    /** The Material colors all of these were made from, for Material's own components; null in the other looks. */
    val scheme: ColorScheme? = null,
)

/**
 * The colors a cover gives: [seed] tints the surfaces, [accent] is its brightest strong color.
 * A black and white cover is [neutral]: gray surfaces and a near-white accent, not the red.
 * [brightness] is how bright all of it is, 0 to 1.
 */
data class CoverColors(val seed: Color, val accent: Color, val neutral: Boolean = false, val brightness: Float = 0f)

object Palette {
    val base = Color(0xFF0C0A0E)
    val fallbackAccent = Color(0xFFFF3048)

    /**
     * How light (relative luminance) the cover's color is at the top of dark pages and of Now Playing.
     * It is the same for every cover, so none of them tints the background more than another does.
     */
    private const val PAGE_TOP = 0.022
    private const val PLAYER_TOP = 0.05

    /** How strong the accent is at the top of the pages, for [BackdropKind.Accent]. */
    private const val WASH = 0.18f

    /** How dark Now Playing is over the blurred cover, so far [down] the screen (0 to 1). */
    internal fun coverShade(down: Float): Color = Color.Black.copy(alpha = 0.18f + 0.24f * down)

    /** The tokens for one color (a mood's), used as both seed and accent. */
    fun tokensFor(color: Color, spec: ThemeSpec = ThemeSpec()): Tokens = tokens(CoverColors(color, color), spec)

    /** The tokens for a cover's colors, or the untinted ones when [cover] is null, in the look [spec]. */
    fun tokens(cover: CoverColors?, spec: ThemeSpec = ThemeSpec()): Tokens = when (spec.style) {
        LookStyle.Aeri -> designTokens(cover, spec)
        LookStyle.Material -> materialTokens(cover, spec)
        LookStyle.Glass -> glassTokens(designTokens(cover, spec), spec)
    }

    /** The design's own tokens, in the shades and shapes [spec] asks for but whatever look it is of. */
    internal fun designTokens(cover: CoverColors?, spec: ThemeSpec): Tokens =
        if (spec.tone == Tone.Light) lightTokens(cover, spec) else darkTokens(cover, spec)

    private fun darkTokens(cover: CoverColors?, spec: ThemeSpec): Tokens {
        var t: Base
        val rawAccent: Color
        val seed: Color
        if (cover == null) {
            t = Base(
                bg = base, surface = Color.White.copy(alpha = 0.07f), surface2 = Color.White.copy(alpha = 0.12f),
                menu = Color(0xFF26222A), search = Color(0xFF26222A),
                text = Color(0xFFF2F0F5), dim = Color(0xFFB2ACBA), faint = Color(0xFF827C8C),
            )
            rawAccent = spec.accent ?: fallbackAccent
            seed = if (spec.accent == null) Color(0xFF8A2433) else dimmed(spec.accent)
        } else {
            t = if (cover.neutral) gray(cover.seed) else tint(cover.seed)
            rawAccent = cover.accent
            seed = cover.seed
        }
        if (spec.tone == Tone.Black) t = black
        val pageKind = backdrop(spec.pages, cover)
        val playerKind = backdrop(spec.player, cover)
        // "Dim bright covers": less of the cover's light, and more shade over Now Playing's.
        val less = if (spec.dimBright && cover != null) dimFor(cover.brightness) else 0f
        var a = liftLuma(spec.accent ?: rawAccent, 90.0)
        // Pure black stays black from top to bottom.
        val top = when {
            spec.tone == Tone.Black -> t.bg
            pageKind == BackdropKind.Fade -> topOf(cover, t.bg, PAGE_TOP, less)
            pageKind == BackdropKind.Accent -> washed(a, t.bg)
            else -> t.bg
        }
        // Over the blurred cover or a fade, text has a lighter ground than the page color: that, with a raised box on it.
        if (pageKind == BackdropKind.Cover && spec.tone != Tone.Black) {
            val on = t.surface.compositeOver(CoverBlur.gray(CoverBlur.PAGE_MOST))
            t = t.readOn(on)
            a = lighten(a, on, 4.5)
        } else if (top != t.bg) {
            t = t.readOn(t.surface.compositeOver(top))
        }
        val navBase = mix(t.menu, t.bg, 0.3f)
        // Pure black has no lights behind the pages.
        val lit = pageKind == BackdropKind.Lights && spec.tone != Tone.Black
        val third = if (cover?.neutral == true) hslColor(0f, 0f, 0.3f) else hslColor(hsl(seed).first + 26f, 0.58f, 0.44f)
        fun page(c: Color, strength: Float) = c.copy(alpha = if (lit) strength * (1f - less) else 0f)
        fun shade(alpha: Float) = Color.Black.copy(alpha = if (less == 0f) alpha else 1f - (1f - alpha) * (1f - less))
        // Behind Now Playing: the cover's color going evenly down into the page's, or one flat color. Only the lights need a shade.
        val npTop = when (playerKind) {
            BackdropKind.Fade -> topOf(cover, t.bg, PLAYER_TOP, less)
            BackdropKind.Lights -> mix(seed, Color(0xFF1A0F0C), 0.45f)
            BackdropKind.Accent -> deep(mix(t.bg, a, 0.25f))
            BackdropKind.Plain, BackdropKind.Cover -> t.bg
        }
        val npLow = if (playerKind == BackdropKind.Fade || playerKind == BackdropKind.Lights) t.bg else npTop
        fun player(c: Color, strength: Float) = c.copy(alpha = if (playerKind == BackdropKind.Lights) strength else 0f)
        // How dark Now Playing is over its lights ([design]), or over the blurred cover, so far [down] the screen.
        fun over(design: Float, down: Float) = when (playerKind) {
            BackdropKind.Lights -> shade(design)
            BackdropKind.Cover -> coverShade(down)
            else -> Color.Transparent
        }
        return Tokens(
            bg = t.bg, bgTop = top, surface = t.surface, surface2 = t.surface2, menu = t.menu, search = t.search,
            text = t.text, dim = t.dim, faint = t.faint,
            accent = a, accentText = a, onAccent = onColor(a), accentSoft = a.copy(alpha = 0.2f),
            // Solid: nothing here blurs what is behind it, so rows would read through.
            navBg = navBase, navSel = a, navSelFg = onColor(a), navFgDim = t.dim,
            miniBg = mix(t.menu, a, 0.1f),
            line = Color.White.copy(alpha = 0.08f), line2 = Color.White.copy(alpha = 0.16f), ov2 = Color.White.copy(alpha = 0.14f),
            fade = t.bg.copy(alpha = 0.97f),
            chipBg = t.surface, chipSelBg = t.text, chipSelFg = t.bg,
            placeholder = t.surface2.compositeOver(t.bg),
            npTop = npTop, npMid = if (playerKind == BackdropKind.Lights) mix(seed, t.bg, 0.8f) else mix(npTop, npLow, 0.5f), npLow = npLow,
            npLight1 = player(seed, 0.7f), npLight2 = player(rawAccent, 0.7f), npLight3 = player(third, 0.7f),
            tint1 = page(seed, 0.5f), tint2 = page(rawAccent, 0.5f * 0.85f), tint3 = page(third, 0.5f * 0.6f),
            npEdge = player(Color.Black, 0.42f),
            npShade1 = over(0.24f, 0f), npShade2 = over(0.2f, 0.4f), npShade3 = over(0.56f, 1f),
            npText = Color.White, npDim = Color.White.copy(alpha = 0.78f), npTrack = Color.White.copy(alpha = 0.2f),
            npChip = Color.White.copy(alpha = 0.13f), onNpText = Color(0xFF141218),
            lit = Color.White, litGlow = Color.White.copy(alpha = 0.5f),
            press = Color.White.copy(alpha = 0.08f),
            error = fallbackAccent,
            toastBg = Color(0xFF2B2731), toastText = Color(0xFFF2F0F5), accentOnDark = a,
            shadow = 1f, light = false,
        ).let { all ->
            val blurred = CoverBlur.gray(CoverBlur.PAGE_MOST).takeIf { pageKind == BackdropKind.Cover && spec.tone != Tone.Black }
            all.copy(accentText = lighten(a, behindText(all, blurred).maxBy { lum(it) }, 4.5))
        }
    }

    /**
     * [own], the colors of a page with a cover (or a color) of its own, on the background every page has:
     * [app]'s, in the look [spec]. The page keeps its accent and its text, which is made to read there where it doesn't.
     */
    fun onPage(own: Tokens, app: Tokens, spec: ThemeSpec): Tokens = when (spec.style) {
        LookStyle.Aeri -> designOnPage(own, app, spec)
        LookStyle.Material -> materialOnPage(own, app, spec)
        LookStyle.Glass -> glassTokens(designOnPage(own, app, spec), spec)
    }

    /** [onPage] as the design has it. */
    internal fun designOnPage(own: Tokens, app: Tokens, spec: ThemeSpec): Tokens {
        val t = own.copy(
            bg = app.bg, bgTop = app.bgTop, fade = app.fade, placeholder = own.surface2.compositeOver(app.bg),
            tint1 = app.tint1, tint2 = app.tint2, tint3 = app.tint3,
        )
        fun read(c: Color, on: Color, min: Double) = if (t.light) darken(c, on, min) else lighten(c, on, min)
        val blurred = CoverBlur.gray(if (t.light) CoverBlur.LIGHT_LEAST else CoverBlur.PAGE_MOST).takeIf { spec.pages == BackdropKind.Cover && spec.tone != Tone.Black }
        val on = (if (t.light) t.surface2 else t.surface).compositeOver(blurred ?: t.bgTop)
        val behind = behindText(t, blurred)
        return t.copy(
            text = read(t.text, on, 7.0), dim = read(t.dim, on, 5.5), faint = read(t.faint, on, 4.5),
            accentText = read(t.accentText, if (t.light) behind.minBy { lum(it) } else behind.maxBy { lum(it) }, 4.5),
        )
    }

    /**
     * What small text can have behind it with [t]: the page at its top or where each of its lights is
     * strongest (or its [blurred] cover), a sheet or the mini player, with a box on it; or the soft
     * accent of a row that is picked.
     */
    private fun behindText(t: Tokens, blurred: Color?): List<Color> {
        val page = blurred ?: t.bgTop
        val lit = listOf(t.tint1, t.tint2, t.tint3).map { it.compositeOver(page) }
        // The box that is further from the page's own shade.
        val box = if (t.light) t.surface2 else t.surface
        return (lit + page + t.menu + t.miniBg).map { box.compositeOver(it) } + listOf(page, t.menu).map { t.accentSoft.compositeOver(it) }
    }

    /**
     * Light pages: a pastel of the cover's hue with dark text in it. The design's own shades, but
     * for text and the accent, which are darkened until they read on the darkest spot a page has
     * (where the cover's lights are strongest).
     */
    private fun lightTokens(cover: CoverColors?, spec: ThemeSpec): Tokens {
        val raw = spec.accent ?: cover?.accent ?: fallbackAccent
        val gray = cover?.neutral == true
        val seed = cover?.seed ?: dimmed(raw)
        val (h, s0) = hsl(seed)
        val s = if (gray) 0f else s0.coerceIn(0.22f, 0.62f)
        fun shade(sat: Float, l: Float) = hslColor(h, if (gray) 0f else sat, l)
        val bg = if (cover == null) Color(0xFFF6F4F8) else shade(s * 0.8f, 0.935f)
        val menu = if (cover == null) Color(0xFFFCFBFD) else shade(s * 0.6f, 0.975f)
        val text = if (cover == null) Color(0xFF16141A) else shade(0.35f, 0.1f)
        val lights = listOf(shade(0.8f, 0.83f), hslColor(h + 30f, if (gray) 0f else 0.75f, 0.85f), hslColor(h - 25f, if (gray) 0f else 0.7f, 0.87f))
        val pageKind = backdrop(spec.pages, cover)
        val playerKind = backdrop(spec.player, cover)
        val lit = pageKind == BackdropKind.Lights
        fun page(c: Color, strength: Float) = c.copy(alpha = if (lit) strength else 0f)
        val surface2 = text.copy(alpha = 0.08f)
        val top = when (pageKind) {
            BackdropKind.Fade -> if (cover == null) Color(0xFFE8E4ED) else shade(s, 0.88f)
            BackdropKind.Accent -> raw.copy(alpha = WASH).compositeOver(bg)
            else -> bg
        }
        val blurred = CoverBlur.gray(CoverBlur.LIGHT_LEAST)
        // The darkest a page gets under text: its top or a drifting light, and a raised box on it.
        val dark = surface2.compositeOver(if (pageKind == BackdropKind.Cover) blurred else page(lights[0], 0.6f).compositeOver(top))
        // Behind Now Playing: a pastel of the cover's color going evenly up into the page's, or one flat color. Only the lights need paling.
        val pastel = mix(seed, Color.White, 0.55f)
        val npTop = when (playerKind) {
            BackdropKind.Fade -> mix(pastel, Color.White, 0.45f)
            BackdropKind.Lights -> pastel
            BackdropKind.Accent -> mix(bg, raw, 0.12f)
            BackdropKind.Plain, BackdropKind.Cover -> bg
        }
        val npLow = if (playerKind == BackdropKind.Accent) npTop else bg
        fun player(c: Color, strength: Float) = c.copy(alpha = if (playerKind == BackdropKind.Lights) strength else 0f)
        val npShade = player(Color.White, 0.45f)
        val npDark = if (playerKind == BackdropKind.Cover) blurred else npShade.compositeOver(player(lights[0], 0.7f).compositeOver(npTop))
        val a = darken(darken(raw, dark, 4.5), npDark, 4.5)
        // The mini player has the accent in it, whose hue can be another than the cover's: with a raised box, it can be darker still.
        val miniBg = mix(Color.White, a, 0.08f)
        val mini = surface2.compositeOver(miniBg)
        fun read(c: Color, min: Double) = darken(darken(c, dark, min), mini, min)
        val dim = read(if (cover == null) Color(0xFF56525E) else shade(0.2f, 0.32f), 5.5)
        val faint = read(if (cover == null) Color(0xFF6E6876) else shade(0.12f, 0.4f), 4.5)
        val ink = Color(0xFF16141A)
        return Tokens(
            bg = bg, bgTop = top, surface = Color.White.copy(alpha = 0.6f), surface2 = surface2, menu = menu, search = menu,
            text = text, dim = dim, faint = faint,
            accent = a, accentText = a, onAccent = onColor(a), accentSoft = a.copy(alpha = 0.16f),
            navBg = Color.White, navSel = a, navSelFg = onColor(a), navFgDim = dim,
            miniBg = miniBg,
            line = Color.Black.copy(alpha = 0.09f), line2 = Color.Black.copy(alpha = 0.16f), ov2 = Color.Black.copy(alpha = 0.16f),
            fade = bg.copy(alpha = 0.97f),
            chipBg = Color.White.copy(alpha = 0.6f), chipSelBg = text, chipSelFg = bg,
            placeholder = surface2.compositeOver(bg),
            npTop = npTop, npMid = mix(npTop, npLow, if (playerKind == BackdropKind.Lights) 0.72f else 0.5f), npLow = npLow,
            npLight1 = player(lights[0], 0.7f), npLight2 = player(lights[1], 0.7f), npLight3 = player(lights[2], 0.7f),
            tint1 = page(lights[0], 0.6f), tint2 = page(lights[1], 0.6f * 0.85f), tint3 = page(lights[2], 0.6f * 0.6f),
            npEdge = Color.Transparent,
            npShade1 = npShade, npShade2 = player(Color.White, 0.55f), npShade3 = player(Color.White, 0.75f),
            npText = ink, npDim = ink.copy(alpha = 0.76f), npTrack = ink.copy(alpha = 0.16f), npChip = ink.copy(alpha = 0.08f),
            onNpText = Color.White,
            lit = ink, litGlow = Color.Transparent,
            press = Color.Black.copy(alpha = 0.06f),
            error = read(fallbackAccent, 4.5),
            toastBg = Color(0xFF2B2731), toastText = Color(0xFFF2F0F5), accentOnDark = lighten(raw, Color(0xFF2B2731), 5.0),
            shadow = 0.45f, light = true,
        ).let { all -> all.copy(accentText = darken(a, behindText(all, blurred.takeIf { pageKind == BackdropKind.Cover }).minBy { lum(it) }, 4.5)) }
    }

    /** What is drawn for [kind]: with no cover to blur, the design's fade. */
    private fun backdrop(kind: BackdropKind, cover: CoverColors?): BackdropKind =
        if (kind == BackdropKind.Cover && cover == null) BackdropKind.Fade else kind

    /**
     * The top of a dark background that fades down into [bg]: the cover's hue, as light as [light] says
     * whatever the cover is, or [less] of that. With no cover it is [bg]'s own hue, and where [bg] is as
     * light already there is no fade.
     */
    private fun topOf(cover: CoverColors?, bg: Color, light: Double, less: Float): Color {
        val from = lum(bg)
        if (from >= light) return bg
        val (h, s0) = hsl(cover?.seed ?: bg)
        val s = if (cover == null) s0 else if (cover.neutral) 0f else s0.coerceIn(0.22f, 0.62f) * 0.85f
        val want = from + (light - from) * (1f - less)
        var low = 0f
        var high = 1f
        repeat(16) {
            val l = (low + high) / 2
            if (lum(hslColor(h, s, l)) < want) low = l else high = l
        }
        return hslColor(h, s, low)
    }

    private class Base(
        val bg: Color, val surface: Color, val surface2: Color, val menu: Color, val search: Color,
        val text: Color, val dim: Color, val faint: Color,
    ) {
        /** With its quieter text light enough for [on]. */
        fun readOn(on: Color): Base =
            Base(bg, surface, surface2, menu, search, text = lighten(text, on, 7.0), dim = lighten(dim, on, 5.5), faint = lighten(faint, on, 4.5))
    }

    private val black = Base(
        bg = Color.Black, surface = Color.White.copy(alpha = 0.075f), surface2 = Color.White.copy(alpha = 0.12f),
        menu = Color(0xFF121014), search = Color(0xFF16141A),
        text = Color(0xFFF4F1F5), dim = Color(0xFFB2ACBA), faint = Color(0xFF8A8494),
    )

    /** How much darker "Dim bright covers" makes a cover this [bright]: a dark one not at all, a white one by 60%. */
    internal fun dimFor(bright: Float): Float = 0.6f * ((bright - 0.4f) / 0.6f).coerceIn(0f, 1f)

    /** The top of a dark page the accent [a] comes in from: [WASH] strong, or less where that would be too light for the text there. */
    private fun washed(a: Color, bg: Color): Color {
        var s = WASH
        while (s > 0f && lum(a.copy(alpha = s).compositeOver(bg)) > 0.06) s = max(0f, s - 0.02f)
        return a.copy(alpha = s).compositeOver(bg)
    }

    /** [c] for a dark surface, as dark as white text needs. */
    private fun deep(c: Color): Color {
        val (h, s, l) = hsl(c)
        return if (l <= 0.2f) c else hslColor(h, s, 0.2f)
    }

    /** A darker, duller version of [c], as the backdrop's red has beside it. */
    private fun dimmed(c: Color): Color = hsl(c).let { (h, s, _) -> hslColor(h, s * 0.6f, 0.34f) }

    /** A dark set of surfaces in the seed's hue. */
    private fun tint(seed: Color): Base {
        val (h, s0) = hsl(seed)
        val s = s0.coerceIn(0.22f, 0.62f)
        val light = hslColor(h, 0.45f, 0.72f)
        return Base(
            bg = hslColor(h, s * 0.55f, 0.085f),
            surface = light.copy(alpha = 0.085f),
            surface2 = light.copy(alpha = 0.15f),
            menu = hslColor(h, s * 0.42f, 0.145f),
            search = hslColor(h, s * 0.42f, 0.16f),
            text = hslColor(h, 0.4f, 0.965f),
            dim = hslColor(h, 0.18f, 0.77f),
            faint = hslColor(h, 0.12f, 0.62f),
        )
    }

    /** The surfaces of [tint] with no hue, for a black and white cover. */
    private fun gray(seed: Color): Base {
        fun g(l: Float) = hslColor(0f, 0f, l)
        val light = g(0.74f)
        return Base(
            bg = g(0.075f),
            surface = light.copy(alpha = 0.085f),
            surface2 = light.copy(alpha = 0.15f),
            menu = g(0.14f),
            search = g(0.155f),
            text = g(0.965f),
            dim = g(0.76f),
            faint = g(0.6f),
        )
    }

    // Color math, on sRGB 0..1 channels.

    fun hsl(c: Color): Triple<Float, Float, Float> {
        val r = c.red; val g = c.green; val b = c.blue
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        val l = (mx + mn) / 2
        if (mx == mn) return Triple(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2 - mx - mn) else d / (mx + mn)
        var h = when (mx) {
            r -> (g - b) / d + (if (g < b) 6 else 0)
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        }
        h *= 60f
        return Triple(h, s, l)
    }

    fun hslColor(h: Float, s: Float, l: Float): Color {
        val hh = (((h % 360) + 360) % 360) / 360f
        fun f(n: Int): Float {
            val k = (n + hh * 12) % 12
            val a = s * min(l, 1 - l)
            return l - a * max(-1f, min(k - 3, min(9 - k, 1f)))
        }
        return Color(f(0).coerceIn(0f, 1f), f(8).coerceIn(0f, 1f), f(4).coerceIn(0f, 1f))
    }

    private fun luma(c: Color) = (0.299 * c.red + 0.587 * c.green + 0.114 * c.blue) * 255

    private fun lum(c: Color): Double {
        fun ch(v: Float) = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    fun contrast(a: Color, b: Color): Double {
        val x = lum(a); val y = lum(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }

    fun mix(a: Color, b: Color, t: Float) = Color(
        a.red + (b.red - a.red) * t,
        a.green + (b.green - a.green) * t,
        a.blue + (b.blue - a.blue) * t,
    )

    /** Lightens [c] in its own hue until it reads on a dark background. */
    private fun liftLuma(c: Color, minLuma: Double): Color {
        val (h, s, l0) = hsl(c)
        var l = l0
        var out = c
        var i = 0
        while (luma(out) < minLuma && i < 60) {
            l = min(1f, l + 0.015f)
            out = hslColor(h, s, l)
            i++
        }
        return out
    }

    /** Darkens [c] in its own hue until it reads on [on], a light color, at [min] to 1. */
    private fun darken(c: Color, on: Color, min: Double): Color {
        val (h, s0, l0) = hsl(c)
        var s = s0
        var l = l0
        var out = c
        while (contrast(out, on) < min && l > 0f) {
            l = max(0f, l - 0.012f)
            s = min(1f, s * 1.01f)
            out = hslColor(h, s, l)
        }
        return out
    }

    /** Lightens [c] in its own hue until it reads on [on], a dark color, at [min] to 1. */
    private fun lighten(c: Color, on: Color, min: Double): Color {
        val (h, s, l0) = hsl(c)
        var l = l0
        var out = c
        while (contrast(out, on) < min && l < 1f) {
            l = min(1f, l + 0.012f)
            out = hslColor(h, s, l)
        }
        return out
    }

    /** [c] as light (on [light] pages as dark), in its own hue, as reading it on every one of [grounds] takes, at [min] to 1. */
    internal fun readable(c: Color, grounds: List<Color>, min: Double, light: Boolean): Color =
        if (light) darken(c, grounds.minBy { lum(it) }, min) else lighten(c, grounds.maxBy { lum(it) }, min)

    /** White or the dark base, whichever reads better on [a]. */
    fun onColor(a: Color): Color = if (contrast(a, Color.White) >= contrast(a, base)) Color.White else base

    private fun Color.compositeOver(under: Color): Color {
        val al = alpha
        return Color(red * al + under.red * (1 - al), green * al + under.green * (1 - al), blue * al + under.blue * (1 - al))
    }

    /** The colors of a cover from its pixels (ARGB ints); a neutral set when it is close to gray. */
    fun fromPixels(pixels: IntArray): CoverColors? {
        val buckets = 24
        val weight = FloatArray(buckets)
        val sums = Array(buckets) { FloatArray(3) }
        val best = arrayOfNulls<Color>(buckets)
        val bestScore = FloatArray(buckets)
        var total = 0f
        var bright = 0.0
        for (p in pixels) {
            val c = Color(p)
            bright += luma(c) / 255
            val (h, s, l) = hsl(c)
            // Strong, mid-light colors count most; near black, near white and gray barely.
            val w = s * (1 - abs(2 * l - 1))
            total += 1f
            if (w < 0.08f) continue
            val i = ((h / 360f * buckets).toInt()).coerceIn(0, buckets - 1)
            weight[i] += w
            sums[i][0] += c.red * w; sums[i][1] += c.green * w; sums[i][2] += c.blue * w
            val score = s * l
            if (score > bestScore[i]) { bestScore[i] = score; best[i] = c }
        }
        // Neighboring buckets are one color, so score each with its neighbors.
        val score = FloatArray(buckets) { weight[it] + 0.5f * (weight[(it + 1) % buckets] + weight[(it + buckets - 1) % buckets]) }
        if (total == 0f) return null
        val top = score.indices.maxByOrNull { score[it] } ?: return null
        // Close to gray all over (a black and white photo): a colorless theme, so the page
        // looks like its picture and not like the app's red.
        val brightness = (bright / total).toFloat()
        if (weight[top] / total < 0.02f) return CoverColors(Color(0xFF4A4A4E), Color(0xFFECEAEE), neutral = true, brightness = brightness)
        fun avg(i: Int) = Color(sums[i][0] / weight[i], sums[i][1] / weight[i], sums[i][2] / weight[i])
        val seed = avg(top)
        val accent = best[top] ?: seed
        return CoverColors(seed, accent, brightness = brightness)
    }
}

/** Every token eased from [a] to [b]: at 0 it is [a], at 1 it is [b]. */
fun lerpTokens(a: Tokens, b: Tokens, t: Float): Tokens {
    if (t <= 0f) return a
    if (t >= 1f) return b
    fun c(x: Color, y: Color) = lerp(x, y, t)
    return Tokens(
        bg = c(a.bg, b.bg), bgTop = c(a.bgTop, b.bgTop), surface = c(a.surface, b.surface), surface2 = c(a.surface2, b.surface2), menu = c(a.menu, b.menu),
        search = c(a.search, b.search), text = c(a.text, b.text), dim = c(a.dim, b.dim), faint = c(a.faint, b.faint),
        accent = c(a.accent, b.accent), accentText = c(a.accentText, b.accentText), onAccent = c(a.onAccent, b.onAccent), accentSoft = c(a.accentSoft, b.accentSoft),
        navBg = c(a.navBg, b.navBg), navSel = c(a.navSel, b.navSel), navSelFg = c(a.navSelFg, b.navSelFg), navFgDim = c(a.navFgDim, b.navFgDim),
        miniBg = c(a.miniBg, b.miniBg), line = c(a.line, b.line), line2 = c(a.line2, b.line2), ov2 = c(a.ov2, b.ov2), fade = c(a.fade, b.fade),
        chipBg = c(a.chipBg, b.chipBg), chipSelBg = c(a.chipSelBg, b.chipSelBg), chipSelFg = c(a.chipSelFg, b.chipSelFg),
        placeholder = c(a.placeholder, b.placeholder),
        npTop = c(a.npTop, b.npTop), npMid = c(a.npMid, b.npMid), npLow = c(a.npLow, b.npLow),
        npLight1 = c(a.npLight1, b.npLight1), npLight2 = c(a.npLight2, b.npLight2), npLight3 = c(a.npLight3, b.npLight3),
        tint1 = c(a.tint1, b.tint1), tint2 = c(a.tint2, b.tint2), tint3 = c(a.tint3, b.tint3),
        npEdge = c(a.npEdge, b.npEdge), npShade1 = c(a.npShade1, b.npShade1), npShade2 = c(a.npShade2, b.npShade2), npShade3 = c(a.npShade3, b.npShade3),
        npText = c(a.npText, b.npText), npDim = c(a.npDim, b.npDim), npTrack = c(a.npTrack, b.npTrack), npChip = c(a.npChip, b.npChip),
        onNpText = c(a.onNpText, b.onNpText), lit = c(a.lit, b.lit), litGlow = c(a.litGlow, b.litGlow), press = c(a.press, b.press), error = c(a.error, b.error),
        toastBg = c(a.toastBg, b.toastBg), toastText = c(a.toastText, b.toastText), accentOnDark = c(a.accentOnDark, b.accentOnDark),
        shadow = b.shadow, light = b.light, scheme = b.scheme,
    )
}

/**
 * The tokens while a cover change eases them: [from] to [to] over [progress] (0 to 1).
 * Composition reads the target ([to]) and never the progress, so the tree recomposes once
 * per cover; what draws large areas reads [color] in its draw lambda, which follows the
 * progress frame by frame without recomposing.
 */
@Stable
class Theme(val from: Tokens, val to: Tokens, private val progress: Animatable<Float, AnimationVector1D> = Animatable(1f)) {
    /** Eases from [from] to [to] over 1.1 s (scaled by [motion]). */
    suspend fun run(motion: Motion) {
        progress.animateTo(1f, motion.fadeTween(1100, ColorEase))
    }

    /** The eased value of one token; read it while drawing. */
    fun color(pick: (Tokens) -> Color): Color {
        val a = pick(from)
        val b = pick(to)
        // One the change leaves alone doesn't read the progress, so nothing follows it frame by frame.
        if (a == b) return b
        val t = progress.value
        return if (t >= 1f) b else lerp(a, b, t)
    }

    /** The same easing with both ends put through [change]. */
    internal fun through(change: (Tokens) -> Tokens): Theme = Theme(change(from), change(to), progress)

    /** All tokens as they are drawn right now. */
    fun now(): Tokens = lerpTokens(from, to, progress.value)
}

private val untinted = Palette.tokens(null)

val LocalTheme = compositionLocalOf { Theme(untinted, untinted) }

/** The tokens of the current composition, read as `Ytm.text` and so on. */
object Ytm {
    val theme: Theme @Composable @ReadOnlyComposable get() = LocalTheme.current
    private val t: Tokens @Composable @ReadOnlyComposable get() = LocalTheme.current.to
    val bg @Composable @ReadOnlyComposable get() = t.bg
    val surface @Composable @ReadOnlyComposable get() = t.surface
    val surface2 @Composable @ReadOnlyComposable get() = t.surface2
    val search @Composable @ReadOnlyComposable get() = t.search
    val text @Composable @ReadOnlyComposable get() = t.text
    val dim @Composable @ReadOnlyComposable get() = t.dim
    val faint @Composable @ReadOnlyComposable get() = t.faint
    // The accent eases with the rest of the cover's colors (read as it moves) rather than jumping.
    val accent @Composable @ReadOnlyComposable get() = LocalTheme.current.color { it.accent }
    val accentText @Composable @ReadOnlyComposable get() = LocalTheme.current.color { it.accentText }
    val onAccent @Composable @ReadOnlyComposable get() = LocalTheme.current.color { it.onAccent }
    val accentSoft @Composable @ReadOnlyComposable get() = LocalTheme.current.color { it.accentSoft }
    val navSel @Composable @ReadOnlyComposable get() = t.navSel
    val navSelFg @Composable @ReadOnlyComposable get() = t.navSelFg
    val navFgDim @Composable @ReadOnlyComposable get() = t.navFgDim
    val line @Composable @ReadOnlyComposable get() = t.line
    val placeholder @Composable @ReadOnlyComposable get() = t.placeholder
    val menu @Composable @ReadOnlyComposable get() = t.menu
    val line2 @Composable @ReadOnlyComposable get() = t.line2
    val ov2 @Composable @ReadOnlyComposable get() = t.ov2
    val chipBg @Composable @ReadOnlyComposable get() = t.chipBg
    val chipSelBg @Composable @ReadOnlyComposable get() = t.chipSelBg
    val chipSelFg @Composable @ReadOnlyComposable get() = t.chipSelFg
    val npText @Composable @ReadOnlyComposable get() = t.npText
    val npDim @Composable @ReadOnlyComposable get() = t.npDim
    val npTrack @Composable @ReadOnlyComposable get() = t.npTrack
    val npChip @Composable @ReadOnlyComposable get() = t.npChip
    val onNpText @Composable @ReadOnlyComposable get() = t.onNpText
    val lit @Composable @ReadOnlyComposable get() = t.lit
    val litGlow @Composable @ReadOnlyComposable get() = t.litGlow
    val error @Composable @ReadOnlyComposable get() = t.error
    val toastBg @Composable @ReadOnlyComposable get() = t.toastBg
    val toastText @Composable @ReadOnlyComposable get() = t.toastText
    val accentOnDark @Composable @ReadOnlyComposable get() = LocalTheme.current.color { it.accentOnDark }

    /** Dark text on a light page. */
    val light: Boolean @Composable @ReadOnlyComposable get() = t.light

    /** How round things are: `Ytm.corners.thumb(12)` is the design's 12, as the look in use has it. */
    val corners: Corners @Composable @ReadOnlyComposable get() = LocalSpec.current.corners

    /** A shadow's color, [alpha] strong in the design. */
    @Composable @ReadOnlyComposable
    fun shadow(alpha: Float): Color = Color.Black.copy(alpha = alpha * t.shadow)
    /**
     * The floating buttons' and the title pill's fill. Nothing here blurs what is behind it, so
     * this is the design's no-blur fallback: the menu color, solid, so rows under it can't show through.
     */
    val glass @Composable @ReadOnlyComposable get() = t.menu
}

/** Fills the node with one token, eased in the draw phase as the cover changes. */
fun Modifier.tokenBackground(theme: Theme, shape: Shape = RectangleShape, pick: (Tokens) -> Color): Modifier =
    if (shape == RectangleShape) {
        drawBehind { drawRect(theme.color(pick)) }
    } else {
        drawBehind { drawOutline(shape.createOutline(size, layoutDirection, this), theme.color(pick)) }
    }

/** Text with no added letter spacing (Material's body style adds 0.5), as the mockup's type has none. */
private fun plainType(font: FontFamily?) = Typography().let { t ->
    t.copy(bodyLarge = t.bodyLarge.copy(letterSpacing = 0.sp, fontFamily = font ?: t.bodyLarge.fontFamily))
}

/**
 * Provides [target]'s tokens, easing to them over 1.1 s when the cover changes. Material
 * components still read a color scheme, so it is filled from the same tokens; nothing
 * comes from Material's own palette, unless the tokens were made from one ([Tokens.scheme]).
 */
@Composable
fun YtmTheme(target: Tokens, content: @Composable () -> Unit) {
    val last = remember { arrayOfNulls<Theme>(1) }
    val theme = remember(target) {
        val prev = last[0]
        // From dark to light (or back) at once: halfway there no text could be read. [LookVeil] softens it.
        if (prev == null || prev.to.light != target.light) {
            Theme(target, target)
        } else {
            // Start from what is on screen now, mid-change or not, without making this a read.
            val from = Snapshot.withoutReadObservation { prev.now() }
            Theme(from, target, Animatable(0f))
        }.also { last[0] = it }
    }
    val motion = LocalMotion.current
    LaunchedEffect(theme) { theme.run(motion) }
    val t = theme.to
    val scheme = remember(t) {
        t.scheme ?: (if (t.light) lightColorScheme() else darkColorScheme()).copy(
            primary = t.accent, onPrimary = t.onAccent,
            secondary = t.accent, onSecondary = t.onAccent,
            background = t.bg, onBackground = t.text,
            surface = t.bg, onSurface = t.text, onSurfaceVariant = t.dim,
            surfaceContainer = t.menu, surfaceTint = Color.Transparent,
            outline = t.line2, outlineVariant = t.line,
        )
    }
    val font = uiFont
    val material = t.scheme != null
    val type = remember(font, material) { if (material) materialType(font) else plainType(font) }
    CompositionLocalProvider(LocalTheme provides theme) {
        MaterialTheme(colorScheme = scheme, typography = type) {
            // MaterialTheme sets its ripple as the press feedback; every press here gets the
            // design's own wash instead (see Press.kt), but in the look that is Material's.
            CompositionLocalProvider(
                LocalIndication provides (if (material) MaterialPress else PressOverlay),
                LocalContentColor provides (if (material) t.text else LocalContentColor.current),
                content = content,
            )
        }
    }
}
