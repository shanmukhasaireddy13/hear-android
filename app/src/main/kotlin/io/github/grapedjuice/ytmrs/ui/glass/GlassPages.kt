package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.kyant.backdrop.Backdrop

/** The color of glass over a cover: dark whatever the mode is, as the words beside it are white. */
private val OVER_COVER = Color(0xFF1B1B1F)

/**
 * A round button of glass over a cover, with a white icon. The cover is kept in [cover] ([glassSource]);
 * the button stands beside what is kept, never in it.
 */
@Composable
internal fun Modifier.coverGlass(cover: Backdrop?, press: InteractionSource? = null): Modifier =
    glass(CircleShape, GlassKind.Button, source = cover, press = press) { OVER_COVER }

/** A chip in a page: a clear pane, and a solid one once it is [on]. */
@Composable
internal fun Modifier.glassChip(on: Boolean, press: InteractionSource): Modifier =
    glassPane(CircleShape, press) { if (on) it.chipSelBg else it.chipBg }

/** What floats over a page's list, beside it and never in it: the search field, the mark for a pull. */
@Composable
internal fun Modifier.floatingGlass(shape: CornerBasedShape): Modifier = glass(shape, source = glassOverPage())
