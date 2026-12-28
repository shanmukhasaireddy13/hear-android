package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Ytm

/** The rows of a menu's group: each its own surface, nearly square where they meet; the group rounds its outer corners. */
internal val MenuRowShape = RoundedCornerShape(4.dp)

/** The room between them. */
internal val MenuRowGap = 2.dp

/** A box whose corners go from [rest] to [held] under a finger. */
@Composable
internal fun morphing(press: InteractionSource, rest: Dp, held: Dp): RoundedCornerShape {
    val down by press.collectIsPressedAsState()
    val corner by animateDpAsState(if (down) held else rest, LocalMotion.current.moveTween(180), label = "corner")
    return RoundedCornerShape(corner)
}

/** Material's filled button, or its tonal one: round ends that close a little under a finger. */
@Composable
internal fun Modifier.materialAction(filled: Boolean, press: InteractionSource, enabled: Boolean): Modifier =
    clip(morphing(press, rest = 24.dp, held = 10.dp))
        .background(if (!enabled) Ytm.text.copy(alpha = 0.12f) else if (filled) Ytm.accent else Ytm.chipSelBg)
        .indication(press, LocalIndication.current)

/** Material's filter chip: an outline, and tonal without one while it is [on]. */
@Composable
internal fun Modifier.materialChip(on: Boolean, press: InteractionSource): Modifier {
    val shape = MaterialTheme.shapes.small
    return clip(shape)
        .then(if (on) Modifier.background(Ytm.chipSelBg) else Modifier.border(1.dp, Ytm.line2, shape))
        .indication(press, LocalIndication.current)
}

/** Like and Dislike: tonal while [on], and then squarer too. */
@Composable
internal fun Modifier.materialToggle(on: Boolean, press: InteractionSource): Modifier =
    clip(morphing(press, rest = if (on) 14.dp else 24.dp, held = 10.dp)).background(if (on) Ytm.chipSelBg else Ytm.surface)
        .indication(press, LocalIndication.current)
