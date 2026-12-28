package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.ui.glass.glassChip
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.material.materialChip
import io.github.grapedjuice.ytmrs.ui.material.materialTonal

/*
 * The parts pages are made of, as each look draws them. What is only another color or corner comes from
 * the look's tokens; here is what is drawn another way.
 */

/** How heavy a heading, a button's word or a row's title is: [own] in the design, medium in Material You. */
@Composable
@ReadOnlyComposable
internal fun lookWeight(own: FontWeight): FontWeight = if (LocalSpec.current.style == LookStyle.Material) FontWeight.Medium else own

/** How tight a heading is set: [own] in the design, not at all in Material You. */
@Composable
@ReadOnlyComposable
internal fun lookSpacing(own: TextUnit): TextUnit = if (LocalSpec.current.style == LookStyle.Material) 0.sp else own

/** A chip's drawn box with its [press]; [own] is the design's. */
@Composable
internal fun Modifier.chipBox(on: Boolean, press: InteractionSource, own: Modifier): Modifier = when (LocalSpec.current.style) {
    LookStyle.Aeri -> then(own)
    LookStyle.Material -> materialChip(on, press)
    LookStyle.Glass -> glassChip(on, press)
}

/** The check in front of a chip that is on, in the look that has one. */
@Composable
internal fun ChipCheck(on: Boolean) {
    if (on && LocalSpec.current.style == LookStyle.Material) Icon(Icons.Check, contentDescription = null, tint = Ytm.chipSelFg, modifier = Modifier.size(16.dp))
}

/** The drawn box of a button in the accent, with its [press]. */
@Composable
internal fun Modifier.accentBox(shape: Shape, press: InteractionSource): Modifier =
    if (LocalSpec.current.style == LookStyle.Glass) {
        glassPane(shape, press) { it.accent }
    } else {
        clip(shape).background(Ytm.accent).indication(press, LocalIndication.current)
    }

/** The drawn circle of a button in a page's head, with its [press]: nothing in the design, tonal in Material You, a clear pane in Liquid Glass. */
@Composable
internal fun Modifier.headBox(press: InteractionSource): Modifier = when (LocalSpec.current.style) {
    LookStyle.Aeri -> clip(CircleShape).indication(press, LocalIndication.current)
    LookStyle.Material -> padding(2.dp).materialTonal(CircleShape, press)
    LookStyle.Glass -> padding(2.dp).glassPane(CircleShape, press) { it.surface2 }
}

/**
 * How a song's row says that it is [picked]: the whole row in the design, a rounded box in the other two.
 * In Material You the song that plays ([lit]) stands on a fainter one.
 */
@Composable
internal fun Modifier.rowMark(picked: Boolean, lit: Boolean): Modifier {
    val color = Ytm.accentSoft
    val style = LocalSpec.current.style
    if (style == LookStyle.Aeri) return if (picked) background(color) else this
    val share = if (picked) 1f else if (lit && style == LookStyle.Material) 0.5f else return this
    return drawBehind {
        val side = 6.dp.toPx()
        val gap = 1.dp.toPx()
        drawRoundRect(color.copy(alpha = color.alpha * share), Offset(side, gap), Size(size.width - 2 * side, size.height - 2 * gap), CornerRadius(16.dp.toPx()))
    }
}
