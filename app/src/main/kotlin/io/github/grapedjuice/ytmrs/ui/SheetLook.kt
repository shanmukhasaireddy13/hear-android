package io.github.grapedjuice.ytmrs.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.ui.glass.OnGlassSheet
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.glass.glassSheet
import io.github.grapedjuice.ytmrs.ui.material.materialAction
import io.github.grapedjuice.ytmrs.ui.material.materialChip
import io.github.grapedjuice.ytmrs.ui.material.materialField

/*
 * What sheets, and the buttons, chips and fields on them, are drawn as in the look in use. The Aeri look
 * has the design's; the other two have theirs in ui/material/MaterialSheets.kt and ui/glass/GlassSheets.kt.
 */

/** The widest a sheet gets on a large screen, but in the Aeri look. */
private val WIDEST = 640.dp

/** How far a sheet of glass stays from the screen's edges. */
private val AFLOAT = 8.dp

/** How dark what is under a sheet gets. Less for glass, which has to have something to show. */
@Composable
@ReadOnlyComposable
internal fun sheetScrim(): Float = when (LocalSpec.current.style) {
    LookStyle.Aeri -> 0.5f
    LookStyle.Material -> 0.32f
    LookStyle.Glass -> if (Ytm.light) 0.2f else 0.3f
}

/** Round at the top; a short sheet of glass floats, so it is round all around. */
@Composable
@ReadOnlyComposable
internal fun sheetShape(tall: Boolean): RoundedCornerShape {
    val top = Ytm.corners.sheet(28)
    return if (LocalSpec.current.style == LookStyle.Glass && !tall) RoundedCornerShape(top.topStart) else top
}

/** How wide a sheet is, and how far from the edges. */
@Composable
@ReadOnlyComposable
internal fun Modifier.sheetWidth(tall: Boolean): Modifier = when (LocalSpec.current.style) {
    LookStyle.Aeri -> fillMaxWidth()
    LookStyle.Material -> widthIn(max = WIDEST).fillMaxWidth()
    LookStyle.Glass -> widthIn(max = WIDEST).then(if (tall) Modifier else Modifier.padding(start = AFLOAT, end = AFLOAT, bottom = AFLOAT)).fillMaxWidth()
}

/** What a sheet is made of, with its shadow; it cuts its content to [shape]. [clear] is for glass ([glass]). */
@Composable
internal fun Modifier.sheetFace(shape: RoundedCornerShape, tall: Boolean, clear: () -> Float = { 1f }): Modifier = when (LocalSpec.current.style) {
    LookStyle.Aeri -> dropShadow(shape, Shadow(radius = 40.dp, color = Ytm.shadow(0.35f), offset = DpOffset(0.dp, (-10).dp)))
        .blockPointers().clip(shape).background(Ytm.menu)
    LookStyle.Material -> dropShadow(shape, Shadow(radius = 8.dp, color = Ytm.shadow(0.4f), offset = DpOffset(0.dp, (-1).dp)))
        .blockPointers().clip(shape).background(Ytm.menu)
    LookStyle.Glass -> blockPointers().glassSheet(shape, tall, clear)
}

/** The handle on top of a sheet, in the area that drags it. */
@Composable
internal fun SheetHandle(drag: Modifier) {
    val style = LocalSpec.current.style
    Box(drag.fillMaxWidth().height(if (style == LookStyle.Material) 32.dp else 26.dp), contentAlignment = Alignment.Center) {
        val color = when (style) {
            LookStyle.Aeri -> Ytm.faint.copy(alpha = 0.7f)
            LookStyle.Material -> Ytm.dim
            LookStyle.Glass -> Ytm.text.copy(alpha = 0.34f)
        }
        val wide = if (style == LookStyle.Material) 32.dp else 36.dp
        Box(Modifier.width(wide).height(4.dp).clip(RoundedCornerShape(2.dp)).background(color))
    }
}

/** What is on a sheet has the colors that read there: other ones only on glass. */
@Composable
internal fun SheetGround(content: @Composable () -> Unit) {
    if (LocalSpec.current.style == LookStyle.Glass) OnGlassSheet(content) else content()
}

/** Whether the content is in a box in the middle of the screen ([AskBox]) and not on a sheet. */
internal val LocalAskBox = staticCompositionLocalOf { false }

/** A question, or one thing to type, in the two looks that have a box in the middle of the screen for it. Back or a tap beside it closes it. */
@Composable
internal fun AskBox(open: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.(dragArea: Modifier) -> Unit) {
    val motion = LocalMotion.current
    val shown by animateFloatAsState(if (open) 1f else 0f, motion.fadeTween(220, ColorEase), label = "ask")
    if (!open && shown == 0f) return
    BackHandler(enabled = open, onBack = onDismiss)
    val material = LocalSpec.current.style == LookStyle.Material
    val shape = RoundedCornerShape(Ytm.corners.sheet(28).topStart)
    val scrim = sheetScrim()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = shown }.background(Color.Black.copy(alpha = scrim))
                .then(if (open) Modifier.clickable(interactionSource = null, indication = null, onClick = onDismiss) else Modifier),
        )
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(
                Modifier.widthIn(max = 420.dp).fillMaxWidth()
                    .graphicsLayer {
                        alpha = shown
                        if (!motion.still) {
                            val s = 0.94f + 0.06f * shown
                            scaleX = s
                            scaleY = s
                        }
                    }
                    .then(if (material) Modifier.blockPointers().clip(shape).background(Ytm.surface) else Modifier.sheetFace(shape, tall = false))
                    .verticalScroll(rememberScrollState()).padding(top = 22.dp),
            ) {
                SheetGround { CompositionLocalProvider(LocalAskBox provides true) { content(Modifier) } }
            }
        }
    }
}

/** A sheet's heading, [size] large in the design. */
@Composable
@ReadOnlyComposable
internal fun sheetHeading(size: Int, letterSpacing: Float = 0f): TextStyle =
    if (LocalSpec.current.style == LookStyle.Material) tight(maxOf(size, 22).sp, FontWeight.Normal)
    else if (letterSpacing == 0f) tight(size.sp, FontWeight.ExtraBold)
    else tight(size.sp, FontWeight.ExtraBold, letterSpacing = letterSpacing.em)

/** The words over a group on a sheet: small spaced capitals, and plain words in the Material You look. */
@Composable
internal fun SheetGroupTitle(text: String, modifier: Modifier = Modifier) {
    if (LocalSpec.current.style == LookStyle.Material) {
        Text(text, color = Ytm.accentText, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = modifier)
    } else {
        Text(text.uppercase(), color = Ytm.accentText, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.08.em, modifier = modifier)
    }
}

/**
 * A button on a sheet: in the accent when [filled], else quiet. It shows the press of [press], so the
 * clickable after it has no indication of its own. What is written on it is in [actionInk].
 */
@Composable
internal fun Modifier.sheetAction(shape: Shape, filled: Boolean, press: InteractionSource, enabled: Boolean = true): Modifier = when (LocalSpec.current.style) {
    // Not ready yet (a filled one): the plain button with its edge, so it is still seen.
    LookStyle.Aeri -> clip(shape).background(if (filled && enabled) Ytm.accent else Ytm.surface2)
        .then(if (filled && !enabled) Modifier.border(1.dp, Ytm.line2, shape) else Modifier)
        .indication(press, LocalIndication.current)
    LookStyle.Material -> materialAction(filled, press, enabled)
    LookStyle.Glass -> glassPane(shape, press) { if (filled && enabled) it.accent else it.surface2 }
}

@Composable
@ReadOnlyComposable
internal fun actionInk(filled: Boolean, enabled: Boolean = true): Color {
    val material = LocalSpec.current.style == LookStyle.Material
    return when {
        !enabled -> if (material) Ytm.text.copy(alpha = 0.38f) else Ytm.faint
        filled -> Ytm.onAccent
        else -> if (material) Ytm.chipSelFg else Ytm.text
    }
}

/** A chip on a sheet, [on] or not. It shows the press of [press], as [sheetAction] does. */
@Composable
internal fun Modifier.sheetChip(shape: Shape, on: Boolean, press: InteractionSource): Modifier = when (LocalSpec.current.style) {
    LookStyle.Aeri -> clip(shape).background(if (on) Ytm.chipSelBg else Ytm.surface2).indication(press, LocalIndication.current)
    LookStyle.Material -> materialChip(on, press)
    LookStyle.Glass -> glassPane(shape, press) { if (on) it.chipSelBg else it.surface2 }
}

/**
 * What a text field stands in, at least [high], its text [side] from the ends and [up] from the top and
 * bottom; [boxed] when it is in a group's box. For [typing] see [materialField].
 */
@Composable
internal fun Modifier.sheetField(shape: Shape, high: Dp, side: Dp, up: Dp = 0.dp, boxed: Boolean = false, typing: Boolean? = null): Modifier = when (LocalSpec.current.style) {
    LookStyle.Aeri -> heightIn(min = high).clip(shape).background(Ytm.surface2).padding(horizontal = side, vertical = up)
    LookStyle.Material -> materialField(typing).padding(vertical = up)
    LookStyle.Glass -> heightIn(min = high).glassPane(shape) { if (boxed) it.surface else it.surface2 }.padding(horizontal = side, vertical = up)
}

/** A row to pick on a sheet: the picked one lies on a tonal box in the Material You look. The row's own padding at its sides is [sheetRowPad]. */
@Composable
@ReadOnlyComposable
internal fun Modifier.sheetRow(on: Boolean): Modifier =
    if (LocalSpec.current.style != LookStyle.Material) this
    else padding(horizontal = 8.dp).clip(Ytm.corners.panel(16)).then(if (on) Modifier.background(Ytm.chipSelBg) else Modifier)

/** 20 from the sheet's edge to the row's content, whatever [sheetRow] took of it. */
@Composable
@ReadOnlyComposable
internal fun sheetRowPad(): Dp = if (LocalSpec.current.style == LookStyle.Material) 12.dp else 20.dp
