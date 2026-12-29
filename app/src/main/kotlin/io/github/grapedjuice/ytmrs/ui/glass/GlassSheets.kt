package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipRect
import io.github.grapedjuice.ytmrs.ui.LocalTheme
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Ytm

/** How strong a tall sheet is: nearly frosted, for a long list on it. */
internal const val TALL_SHEET = 0.9f

/** What a sheet is made of in the Liquid Glass look. */
@Composable
internal fun Modifier.glassSheet(shape: CornerBasedShape, tall: Boolean, clear: () -> Float = { 1f }): Modifier =
    glass(shape, GlassKind.Sheet, strength = if (tall) TALL_SHEET else GlassKind.Sheet.tint, clear = clear)

/** What is on a sheet of glass: in colors that read there, and with nothing for glass to show, as there is never glass on glass. */
@Composable
internal fun OnGlassSheet(content: @Composable () -> Unit) {
    val theme = Ytm.theme
    val own = remember(theme) { theme.through(::sheetTokens) }
    CompositionLocalProvider(LocalTheme provides own, LocalGlass provides null, LocalGlassBehind provides null, content = content)
}

/** The colors [t] for a sheet of glass, where text has the glass itself behind it, or a box or a field that lies on it. */
internal fun sheetTokens(t: Tokens): Tokens {
    val bare = GlassInk.worst(t.menu, GlassKind.Sheet.tint)
    val box = t.surface.compositeOver(bare)
    val plain = listOf(bare, box)
    val fields = plain + listOf(t.surface2.compositeOver(bare), t.surface.compositeOver(box))
    val lit = (plain + t.surface2.compositeOver(bare)).map { t.accentSoft.compositeOver(it) }
    return t.copy(
        text = Palette.readable(t.text, fields + lit, 4.5, t.light),
        dim = Palette.readable(t.dim, fields, 4.5, t.light),
        faint = Palette.readable(t.faint, fields, 4.5, t.light),
        accentText = Palette.readable(t.accentText, plain, 4.5, t.light),
        error = Palette.readable(t.error, plain, 4.5, t.light),
    )
}

/** Draws only what a row that has gone [x] to the side leaves free, so that the row needs nothing solid behind it to hide the rest. */
internal fun Modifier.besideRow(x: () -> Float): Modifier = drawWithContent {
    val at = x()
    clipRect(left = if (at < 0f) size.width + at else 0f, right = if (at < 0f) size.width else at) { this@drawWithContent.drawContent() }
}
