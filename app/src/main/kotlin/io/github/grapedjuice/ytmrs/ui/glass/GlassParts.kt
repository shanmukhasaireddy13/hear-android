package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.Tokens
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Whether the look is Liquid Glass, for a part that is drawn another way in it. */
@Composable
@ReadOnlyComposable
internal fun isGlass(): Boolean = LocalSpec.current.style == LookStyle.Glass

/** How strong the accent is on glass filled with it, a Play button: what stands on it has to read whatever is under it. */
internal const val FILLED = 0.92f

/** The solid color of Now Playing's glass: its background with the look's own chip on it. */
internal fun playerTint(t: Tokens): Color = t.npChip.compositeOver(t.npMid)

/**
 * A button of glass over Now Playing's background. It gives way under a finger and springs back; with
 * Reduce motion, where it stays as it is, the press shows on it as in the other looks.
 */
@Composable
internal fun Modifier.playerGlass(
    shape: CornerBasedShape,
    press: InteractionSource? = null,
    strength: Float = GlassKind.Player.tint,
    tint: (Tokens) -> Color = ::playerTint,
): Modifier = glass(shape, GlassKind.Player, strength = strength, press = press, tint = tint).pressShown(press)

/**
 * What a button, a chip or a field is that goes along with a page or lies on a sheet: a clear pane in
 * [fill] with a fine light along its edge. There is nothing under it but the smooth background, or the
 * sheet's own glass, so it keeps no picture of that and costs next to nothing in a long list. It gives
 * way under a finger as [glass] does, and cuts its content to [shape].
 */
@Composable
internal fun Modifier.glassPane(shape: Shape, press: InteractionSource? = null, fill: (Tokens) -> Color): Modifier {
    val theme = Ytm.theme
    val edge = if (Ytm.light) listOf(Color.White.copy(alpha = 0.9f), Ytm.line, Ytm.line2) else PANE_EDGE
    val sink = if (press == null) null else pressLayer(press)
    return this.then(if (sink == null) Modifier else Modifier.graphicsLayer(sink))
        .clip(shape)
        .drawBehind { drawRect(theme.color(fill)) }
        .border(1.dp, Brush.linearGradient(edge), shape)
        .pressShown(press)
}

/** The light on a pane's edge: strongest where it comes from, at the top left. */
private val PANE_EDGE = listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.18f))

/** The press as the other looks show it, where glass stays still. */
@Composable
private fun Modifier.pressShown(press: InteractionSource?): Modifier =
    if (press != null && LocalMotion.current.still) indication(press, LocalIndication.current) else this
