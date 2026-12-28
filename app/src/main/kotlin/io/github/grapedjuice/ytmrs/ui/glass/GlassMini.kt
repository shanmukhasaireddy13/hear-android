package io.github.grapedjuice.ytmrs.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import kotlin.math.ceil
import kotlin.math.floor

/** The mini player's glass has turned into a solid color once Now Playing is this far open. */
internal const val GLASS_GONE = 0.16f

/** How solid it is on the way there. */
internal fun glassFilled(open: Float): Float = (open / GLASS_GONE).coerceIn(0f, 1f)

/**
 * The mini player's glass, under all of the player: it goes along with the player's one shape as that
 * begins to open, and fills with the solid color the shape has from [GLASS_GONE] on, so that the one
 * turns into the other without a jump. Its shadow is the dock's ([io.github.grapedjuice.ytmrs.ui.MiniBar]).
 */
@Composable
internal fun GlassMini(ui: Ui, geo: PlayerGeometry) {
    val theme = Ytm.theme
    val shown by remember(ui, geo) { derivedStateOf { geo.ready && (ui.np.value < GLASS_GONE || ui.npFade.value < 1f) } }
    // Now Playing fading out in place (Reduce motion) uncovers it at rest.
    val open = remember(ui) { { if (ui.npFade.value < 1f) 0f else ui.np.value } }
    val shape = remember(open, geo, geo.barCorner) { RoundedCornerShape(FrameCorner { geo.frame(open()).corner }) }
    Box(
        Modifier
            .layout { m, c ->
                if (!shown) {
                    layout(0, 0) {}
                } else {
                    val f = geo.frame(open())
                    val left = floor(f.left).toInt()
                    val top = floor(f.top).toInt()
                    val p = m.measure(Constraints.fixed((ceil(f.right).toInt() - left).coerceAtLeast(0), (ceil(f.bottom).toInt() - top).coerceAtLeast(0)))
                    // As large as the screen: a smaller one would begin at the right in a language that runs from there.
                    layout(c.maxWidth, c.maxHeight) { p.place(left, top) }
                }
            }
            .glass(shape, shadow = false, light = { 1f - glassFilled(open()) }) { it.miniBg }
            .drawBehind {
                val a = glassFilled(open())
                if (a > 0f) drawRect(theme.color { it.miniBg }.compositeOver(theme.color { it.bg }), alpha = a)
            },
    )
}

/** As round as the player's shape is at the moment. */
private class FrameCorner(private val px: () -> Float) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float = px()
}
