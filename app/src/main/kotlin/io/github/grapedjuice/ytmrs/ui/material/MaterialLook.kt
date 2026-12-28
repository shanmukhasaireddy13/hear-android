package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import io.github.grapedjuice.ytmrs.ui.BackdropKind
import io.github.grapedjuice.ytmrs.ui.Corners
import io.github.grapedjuice.ytmrs.ui.CoverBlur
import io.github.grapedjuice.ytmrs.ui.CoverColors
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.ThemeSpec
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Tone

/**
 * What the Material You look is by itself in [tone]; [io.github.grapedjuice.ytmrs.ui.specOf] puts the choices in [look] on top.
 * Material's corners: 16 on a card, 28 on the big cover, a sheet and the bars, 8 on a small cover, 20 on a box. The pages and
 * Now Playing are flat surfaces.
 */
@Suppress("UNUSED_PARAMETER")
internal fun materialSpec(look: Look, tone: Tone): ThemeSpec = ThemeSpec(
    style = LookStyle.Material,
    corners = Corners(card = 0.8f, cover = 28f / 24f, thumb = 8f / 12f, panel = 20f / 24f, sheet = 1f, bar = 28f / 24f, button = 1f),
    pages = BackdropKind.Plain,
    player = BackdropKind.Plain,
)

/** The scheme everything is made from: the wallpaper's; else around the one accent, the [cover]'s, or with neither the app's red. */
internal fun materialScheme(cover: CoverColors?, spec: ThemeSpec): ColorScheme {
    val scheme = spec.wallpaper ?: seedScheme(
        spec.accent ?: cover?.accent ?: Palette.fallbackAccent, spec.tone == Tone.Light, gray = spec.accent == null && cover?.neutral == true,
    )
    return if (spec.tone == Tone.Black) scheme.onBlack() else scheme
}

/** Every color of the app in the Material You look, for a playing [cover] or none: Material's roles, each where the design has a color for that. */
internal fun materialTokens(cover: CoverColors?, spec: ThemeSpec): Tokens {
    val s = materialScheme(cover, spec)
    val light = spec.tone == Tone.Light
    val black = spec.tone == Tone.Black
    // With no cover to blur there is the fade, as in the design.
    fun kind(k: BackdropKind) = if (k == BackdropKind.Cover && cover == null) BackdropKind.Fade else k
    val pages = kind(spec.pages)
    val player = kind(spec.player)
    val none = Color.Transparent
    // Never more than half of a container's color: text that reads on the container reads on that.
    val tinted = Palette.mix(s.surface, s.primaryContainer, 0.5f)
    val top = if (!black && (pages == BackdropKind.Fade || pages == BackdropKind.Accent)) tinted else s.surface
    fun page(c: Color, much: Float) = if (pages == BackdropKind.Lights && !black) c.copy(alpha = much) else c.copy(alpha = 0f)
    fun np(c: Color, much: Float) = if (player == BackdropKind.Lights) c.copy(alpha = much) else c.copy(alpha = 0f)
    val still = if (black) s.surface else s.surfaceContainer
    val npTop = if (player == BackdropKind.Fade || player == BackdropKind.Accent) tinted else still
    val npLow = if (player == BackdropKind.Accent) npTop else if (player == BackdropKind.Fade) s.surface else still
    // Darker over the blurred cover, as in the design.
    fun over(down: Float) = if (player == BackdropKind.Cover && !light) Palette.coverShade(down) else none
    val t = Tokens(
        bg = s.surface, bgTop = top, surface = s.surfaceContainerHigh, surface2 = s.surfaceContainerHighest,
        menu = s.surfaceContainerLow, search = s.surfaceContainerHigh,
        text = s.onSurface, dim = s.onSurfaceVariant, faint = s.outline,
        accent = s.primary, accentText = s.primary, onAccent = s.onPrimary, accentSoft = s.secondaryContainer,
        navBg = s.surfaceContainer, navSel = s.secondaryContainer, navSelFg = s.onSecondaryContainer, navFgDim = s.onSurfaceVariant,
        miniBg = s.surfaceContainerHigh,
        line = s.outlineVariant.copy(alpha = 0.6f), line2 = s.outlineVariant, ov2 = s.onSurface.copy(alpha = 0.14f),
        fade = s.surface.copy(alpha = 0.97f),
        chipBg = s.surfaceContainerHigh, chipSelBg = s.secondaryContainer, chipSelFg = s.onSecondaryContainer,
        placeholder = s.surfaceContainerHighest,
        npTop = npTop, npMid = Palette.mix(npTop, npLow, 0.5f), npLow = npLow,
        npLight1 = np(s.primaryContainer, 0.7f), npLight2 = np(s.tertiaryContainer, 0.7f), npLight3 = np(s.secondaryContainer, 0.7f),
        tint1 = page(s.primaryContainer, 0.6f), tint2 = page(s.tertiaryContainer, 0.5f), tint3 = page(s.secondaryContainer, 0.4f),
        npEdge = none, npShade1 = over(0f), npShade2 = over(0.4f), npShade3 = over(1f),
        npText = s.onSurface, npDim = s.onSurfaceVariant, npTrack = s.secondaryContainer, npChip = s.secondaryContainer, onNpText = s.surface,
        lit = s.onSurface, litGlow = if (light) none else s.primary.copy(alpha = 0.4f),
        press = s.onSurface.copy(alpha = 0.1f),
        error = s.error,
        // Dark in light mode too, so the accent on it is the one for dark things.
        toastBg = if (light) s.inverseSurface else s.surfaceContainerHighest, toastText = if (light) s.inverseOnSurface else s.onSurface,
        accentOnDark = if (light) s.inversePrimary else s.primary,
        shadow = 0.35f, light = light, scheme = s,
    )
    return t.read(spec, cover != null).readPlayer(player)
}

/**
 * [own], the colors of a page with a cover (or a color) of its own, on the background every page has: [app]'s.
 * In the wallpaper's colors, or one color for everything, such a page has the same as the rest of the app.
 */
internal fun materialOnPage(own: Tokens, app: Tokens, spec: ThemeSpec): Tokens {
    if (spec.wallpaper != null || spec.accent != null) return app
    return own.copy(
        bg = app.bg, bgTop = app.bgTop, fade = app.fade, tint1 = app.tint1, tint2 = app.tint2, tint3 = app.tint3,
    ).read(spec, blurs = true)
}

/**
 * With small text that reads wherever it stands. Material's pairs do by themselves; the phone's own
 * colors, a blurred cover ([blurs]: there may be one) and text on another role than its own can fall short.
 */
private fun Tokens.read(spec: ThemeSpec, blurs: Boolean): Tokens {
    val behind = if (blurs && spec.pages == BackdropKind.Cover && spec.tone != Tone.Black) {
        listOf(CoverBlur.gray(if (light) CoverBlur.LIGHT_LEAST else CoverBlur.PAGE_MOST))
    } else {
        listOf(bg, bgTop, tint1.compositeOver(bgTop), tint2.compositeOver(bgTop), tint3.compositeOver(bgTop))
    }
    val boxes = behind + listOf(surface, menu, miniBg, navBg)
    val all = boxes + listOf(surface2, accentSoft)
    return copy(
        text = Palette.readable(text, all, 7.0, light), dim = Palette.readable(dim, all, 4.5, light), faint = Palette.readable(faint, boxes, 4.5, light),
        accentText = Palette.readable(accentText, all, 4.5, light), error = Palette.readable(error, boxes, 4.5, light),
        navFgDim = Palette.readable(navFgDim, listOf(navBg), 4.5, light),
    )
}

/** The same for Now Playing, on its own backdrop. */
private fun Tokens.readPlayer(kind: BackdropKind): Tokens {
    val behind = if (kind == BackdropKind.Cover) {
        listOf(CoverBlur.gray(if (light) CoverBlur.LIGHT_LEAST else CoverBlur.PLAYER_MOST))
    } else {
        listOf(npTop, npLow) + listOf(npLight1, npLight2, npLight3).flatMap { listOf(it.compositeOver(npTop), it.compositeOver(npLow)) }
    }
    return copy(
        npText = Palette.readable(npText, behind, 7.0, light), npDim = Palette.readable(npDim, behind, 4.5, light), lit = Palette.readable(lit, behind, 7.0, light),
    )
}
