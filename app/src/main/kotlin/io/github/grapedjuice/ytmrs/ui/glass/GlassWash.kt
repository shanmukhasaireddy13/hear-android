package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import com.kyant.backdrop.backdrops.LayerBackdrop
import io.github.grapedjuice.ytmrs.ui.Theme
import io.github.grapedjuice.ytmrs.ui.drawPageVeil

/**
 * Hides what scrolls by under a strip at the top of the screen in what is behind the page, as strong as
 * [alphas] says from its top (0) to its bottom (1), all of it by [alpha]. In the Liquid Glass look that is the
 * background as it stands there, the cover's colors and all; else, and where none is kept, the page's color.
 */
@Composable
internal fun Modifier.pageWash(theme: Theme, vararg alphas: Pair<Float, Float>, alpha: () -> Float): Modifier {
    val behind = LocalGlassBehind.current
        ?: return graphicsLayer { this.alpha = alpha() }.drawBehind { drawPageVeil(theme, *alphas) }
    return backgroundOver(behind, alpha) { alphas.asList() }
}

/**
 * The background kept in [behind] once more, over what is on it, as strong as [mask] says from the node's top (0)
 * to its bottom (1). [y] is how far down the screen the node is, in px. It is worked out in a layer as large as the
 * node, so that is to be a strip and not the page. It holds no glass, only the background, which has none in it.
 */
internal fun Modifier.backgroundOver(
    behind: LayerBackdrop,
    alpha: () -> Float = { 1f },
    y: DrawScope.() -> Float = { 0f },
    mask: DrawScope.() -> List<Pair<Float, Float>>,
): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
    this.alpha = alpha()
}.drawBehind {
    translate(top = -y()) { drawLayer(behind.graphicsLayer) }
    val stops = mask().map { (at, much) -> at to Color.Black.copy(alpha = much) }
    drawRect(Brush.verticalGradient(*stops.toTypedArray()), blendMode = BlendMode.DstIn)
}
