package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.BackdropKind
import io.github.grapedjuice.ytmrs.ui.Corners
import io.github.grapedjuice.ytmrs.ui.Look
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.ThemeSpec
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Tone

/**
 * What the Liquid Glass look is by itself in [tone]; [io.github.grapedjuice.ytmrs.ui.specOf] puts the choices in [look] on top.
 * The blurred cover is behind the pages and Now Playing, so that glass has something to show, and the
 * bars are round at their ends.
 */
@Suppress("UNUSED_PARAMETER")
internal fun glassSpec(look: Look, tone: Tone): ThemeSpec = ThemeSpec(
    style = LookStyle.Glass,
    tone = tone,
    corners = Corners(card = 1.1f, panel = 1.15f, sheet = 1.25f, bar = 1.25f),
    pages = BackdropKind.Cover,
    player = BackdropKind.Cover,
)

/** How solid a toast is: it lies over anything, and has to be read at once. */
internal const val TOAST = 0.72f

/**
 * How much the page fades behind the dock, so far down from where that begins. The bars' glass is there to
 * show the page (at the normal text size the mini player's from 28 to 88, the tab bar's from 96 to 152), so it
 * only gets quieter under them. [low] is the tab bar's lower edge, further down where large text makes the mini
 * player taller. Below the lower bar the page is gone within 8: nothing can be read under it or behind the
 * phone's home bar. [dropped] is how far the mini player has gone down into the tab bar's place, 0 to 1, and
 * the fade with it: what is below the bars then begins that much higher in it. Text can be read through a lot
 * of it, so the page is nearly gone in the gap between the bars, comes back some behind the tab bar, and is
 * gone at that one's lower edge; how much of each depends on whether the page is [light].
 */
internal fun dockVeil(dropped: Float, light: Boolean, low: Dp = 152.dp): List<Pair<Dp, Float>> {
    val mini = low - 64.dp
    val edge = low - 64.dp * dropped
    val bars = if (light) {
        listOf(0.dp to 0f, 48.dp to 0.42f, mini - 16.dp to 0.66f, mini - 2.dp to 0.95f, mini + 8.dp to 0.95f, mini + 30.dp to 0.86f, low to 0.86f)
    } else {
        listOf(0.dp to 0f, 48.dp to 0.4f, mini - 16.dp to 0.6f, mini - 2.dp to 0.96f, mini + 8.dp to 0.96f, mini + 30.dp to 0.8f, low to 0.8f)
    }
    return bars.goneUnder(edge)
}

/**
 * [dockVeil] for the one tall bar there is while songs are being picked, whose lower edge is at [low]. It has no
 * gap to hide the page in, so the page only gets quieter all the way down behind it, and is gone at that edge.
 */
internal fun pickVeil(light: Boolean, low: Dp = 152.dp): List<Pair<Dp, Float>> {
    val bar = if (light) {
        listOf(0.dp to 0f, 48.dp to 0.42f, low - 80.dp to 0.66f, low to 0.86f)
    } else {
        listOf(0.dp to 0f, 48.dp to 0.4f, low - 80.dp to 0.6f, low to 0.8f)
    }
    return bar.goneUnder(low)
}

/** This fade, with the page gone under a bar that ends at [edge]: the stronger of the two all the way down. */
private fun List<Pair<Dp, Float>>.goneUnder(edge: Dp): List<Pair<Dp, Float>> {
    val under = listOf(edge - 14.dp to 0f, edge - 2.dp to 0.97f, edge to 0.98f, edge + 6.dp to 1f)
    return (this + under).map { it.first }.distinct().sorted().map { at -> at to maxOf(strengthAt(at), under.strengthAt(at)) }
}

/** How strong a fade with these stops is [at] so far down. */
internal fun List<Pair<Dp, Float>>.strengthAt(at: Dp): Float {
    val next = indexOfFirst { it.first >= at }
    if (next < 0) return last().second
    if (next == 0) return first().second
    val (from, a) = this[next - 1]
    val (to, b) = this[next]
    return a + (b - a) * ((at - from) / (to - from))
}

/** How much the page fades under the status bar: only as much as the clock takes. */
internal const val TOP_VEIL = 0.6f

/** How strong the accent is in the drop on the selected tab, at most. */
private const val DROP = 0.34f

/**
 * The design's tokens [base] as the Liquid Glass look has them. The colors of the surfaces stay solid (how
 * much of one lies on a piece of glass is [GlassKind.tint]), but what is written on them has glass behind it
 * now, and is made to read there ([GlassInk]). A page with a cover of its own passes through here twice: the
 * second time changes nothing.
 */
@Suppress("UNUSED_PARAMETER")
internal fun glassTokens(base: Tokens, spec: ThemeSpec): Tokens {
    val light = base.light
    val bars = listOf(base.navBg, base.miniBg, base.menu).map { GlassInk.worst(it, GlassKind.Bar.tint) }
    val sheets = listOf(base.menu, base.search, base.miniBg).map { GlassInk.worst(it, GlassKind.Sheet.tint) }
    // A toast is light on light pages, as all other glass there is.
    val toastBg = if (light) base.menu else base.toastBg
    val toast = listOf(GlassInk.worst(toastBg, TOAST))
    // Its button is in the accent for text there; on a dark one it has a color of its own.
    val small = if (light) sheets + toast else sheets
    val text = Palette.readable(base.text, bars, 7.0, light)
    // As much accent on the selected tab as its name still reads on.
    var drop = DROP
    while (drop > 0.1f && bars.any { Palette.contrast(text, base.accent.copy(alpha = drop).compositeOver(it)) < 4.5 }) drop -= 0.02f
    return base.copy(
        text = text,
        dim = Palette.readable(base.dim, bars + sheets, 4.5, light),
        faint = Palette.readable(base.faint, sheets, 4.5, light),
        // On bars it is only in icons.
        accentText = Palette.readable(Palette.readable(base.accentText, small, 4.5, light), bars, 3.0, light),
        error = Palette.readable(base.error, sheets, 4.5, light),
        navSel = base.accent.copy(alpha = drop), navSelFg = text,
        navFgDim = Palette.readable(base.navFgDim, bars, 4.5, light),
        toastBg = toastBg,
        toastText = Palette.readable(if (light) text else base.toastText, toast, 7.0, light),
        accentOnDark = if (light) base.accentOnDark else Palette.readable(base.accentOnDark, toast, 4.5, false),
    )
}
