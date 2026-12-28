package io.github.grapedjuice.ytmrs.ui.material

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Material's tonal button. What stands on it has the color `chipSelFg`. */
@Composable
internal fun Modifier.materialTonal(shape: Shape, press: InteractionSource): Modifier =
    clip(shape).background(Ytm.chipSelBg).indication(press, LocalIndication.current)

/** Material's ring for something that takes a moment, inside a button; it stands still with Reduce motion. */
@Composable
internal fun MaterialRing(color: Color, size: Dp, stroke: Dp, modifier: Modifier) {
    if (LocalMotion.current.still) {
        CircularProgressIndicator(progress = { 0.25f }, modifier = modifier.size(size), color = color, strokeWidth = stroke, trackColor = Color.Transparent)
    } else {
        CircularProgressIndicator(modifier = modifier.size(size), color = color, strokeWidth = stroke, trackColor = Color.Transparent)
    }
}

/**
 * Material's mark for a pull at a list's top. It changes shape as far as the list is [pulled], from 0 to 1,
 * and goes on by itself while the list is loaded again ([busy]).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MaterialPull(busy: Boolean, pulled: () -> Float, modifier: Modifier) {
    if (busy && !LocalMotion.current.still) ContainedLoadingIndicator(modifier) else ContainedLoadingIndicator(pulled, modifier)
}
