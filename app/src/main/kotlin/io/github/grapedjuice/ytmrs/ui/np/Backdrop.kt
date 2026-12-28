package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.ui.BlurredCover
import io.github.grapedjuice.ytmrs.ui.CoverBackdrop
import io.github.grapedjuice.ytmrs.ui.LocalCoverArt
import io.github.grapedjuice.ytmrs.ui.Theme
import io.github.grapedjuice.ytmrs.ui.rememberDriftClock

/**
 * Now Playing's backdrop, as big as [modifier] makes it: a dark version of the cover's color (on a light
 * page a pastel of it) at the top, going evenly down into the pages' own. It is drawn in one go from the
 * eased tokens, so it can change its size every frame, and standing still it costs none.
 *
 * Another look can have one flat color here, the cover blurred, or the cover's lights. Those last two
 * move only while [moving] (a song plays and this can be seen), and not in Lite or with Reduce motion.
 */
@Composable
fun NowPlayingBackdrop(theme: Theme, moving: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().clipToBounds().drawBehind {
        drawRect(Brush.verticalGradient(0f to theme.color { it.npTop }, 0.5f to theme.color { it.npMid }, 1f to theme.color { it.npLow }))
    }) {
        if (theme.to.npLight1.alpha > 0f || theme.from.npLight1.alpha > 0f) NpLights(theme, moving)
        // Or the blurred cover, when that is the look.
        CoverBackdrop(LocalCoverArt.current.player, moving)
        // What either of them needs over it for the text to read.
        Box(Modifier.fillMaxSize().drawBehind {
            val edge = theme.color { it.npEdge }
            if (edge.alpha > 0f) {
                // A vignette around 50% / 38%.
                val c = Offset(size.width / 2f, size.height * 0.38f)
                scale(1.3f * size.width / (0.9f * size.height), 1f, pivot = c) {
                    drawCircle(
                        Brush.radialGradient(0.4f to edge.copy(alpha = 0f), 1f to edge, center = c, radius = 0.9f * size.height),
                        radius = 2f * size.height, center = c,
                    )
                }
            }
            val top = theme.color { it.npShade1 }
            val middle = theme.color { it.npShade2 }
            val low = theme.color { it.npShade3 }
            if (top.alpha + middle.alpha + low.alpha > 0f) drawRect(Brush.verticalGradient(0f to top, 0.4f to middle, 1f to low))
        })
    }
}

/**
 * The color of [NowPlayingBackdrop] along its top and along its bottom, whatever the look has there, for
 * what grows into it or out of it. Read while drawing, both ease as the cover changes.
 */
@Stable
internal class PlayerEdges(private val theme: Theme, private val art: BlurredCover?) {
    val top: Color get() = theme.color { it.npShade1 }.compositeOver(art?.top ?: theme.color { it.npTop })
    val bottom: Color get() = theme.color { it.npShade3 }.compositeOver(art?.bottom ?: theme.color { it.npLow })
}

@Composable
internal fun rememberPlayerEdges(theme: Theme): PlayerEdges {
    val art = LocalCoverArt.current.player?.takeIf { it.light == theme.to.light }
    return remember(theme, art) { PlayerEdges(theme, art) }
}

/**
 * Four soft lights in the cover's colors. They drift as the design's do (23 / 29 / 26 / 31 s, there and
 * back), each drawn once into its own layer that only moves, at 15 steps a second.
 */
@Composable
private fun NpLights(theme: Theme, moving: Boolean) {
    val clock = rememberDriftClock(moving && theme.to.npLight1.alpha > 0f)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val k = maxWidth.value / 390f
        // Where the design puts them (in a 390-wide frame, centers and radii), scaled to this screen.
        val w = maxWidth.value / k
        val h = maxHeight.value / k
        NpLight(20f, 100f, 280f, k, NpDrift.D1, clock) { theme.color { it.npLight1 } }
        NpLight(w - 20f, 400f, 280f, k, NpDrift.D2, clock) { theme.color { it.npLight2 } }
        NpLight(100f, h - 40f, 280f, k, NpDrift.D3, clock) { theme.color { it.npLight3 } }
        NpLight(230f, 510f, 210f, k, NpDrift.D4, clock) { theme.color { it.npLight1 } }
    }
}

/** The design's d1-d4 keyframes: offsets (design px), scale and turn at each, over [periodS] seconds. */
private enum class NpDrift(val periodS: Float, val dx: FloatArray, val dy: FloatArray, val s: FloatArray, val rot: FloatArray) {
    D1(23f, floatArrayOf(0f, 120f, 40f), floatArrayOf(0f, 90f, 220f), floatArrayOf(1f, 1.25f, 0.9f), floatArrayOf(0f, 0f, 0f)),
    D2(29f, floatArrayOf(0f, -140f, -60f), floatArrayOf(0f, 120f, -80f), floatArrayOf(1.1f, 0.85f, 1.2f), floatArrayOf(0f, 0f, 0f)),
    D3(26f, floatArrayOf(0f, 160f, 220f), floatArrayOf(0f, -120f, -20f), floatArrayOf(0.9f, 1.2f, 1f), floatArrayOf(0f, 0f, 0f)),
    D4(31f, floatArrayOf(0f, -60f), floatArrayOf(0f, -200f), floatArrayOf(1f, 1.3f), floatArrayOf(0f, 90f)),
}

private val NpEase = androidx.compose.animation.core.CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

/** One light: centered at [cx], [cy] with radius [r] (design px, times [k]), drifting by [d]. */
@Composable
private fun BoxScope.NpLight(cx: Float, cy: Float, r: Float, k: Float, d: NpDrift, clock: () -> Float, color: () -> Color) {
    Box(
        Modifier.align(Alignment.TopStart).offset((cx - r).times(k).dp, (cy - r).times(k).dp).requiredSize((2 * r * k).dp)
            .graphicsLayer {
                // There and back: 0 to 1 over one period, then 1 to 0 over the next, eased between keyframes.
                val cycle = (clock() / d.periodS) % 2f
                val u = if (cycle > 1f) 2f - cycle else cycle
                val n = d.dx.size - 1
                val seg = (u * n).coerceAtMost(n - 0.0001f)
                val a = seg.toInt()
                val e = NpEase.transform(seg - a)
                fun lerp(v: FloatArray) = v[a] + (v[a + 1] - v[a]) * e
                translationX = lerp(d.dx) * k * density
                translationY = lerp(d.dy) * k * density
                val sc = lerp(d.s)
                scaleX = sc
                scaleY = sc
                rotationZ = lerp(d.rot)
            }
            .drawBehind {
                val c = color()
                val rr = size.minDimension / 2
                drawCircle(Brush.radialGradient(0f to c, 1f to c.copy(alpha = 0f), center = center, radius = rr), radius = rr)
            },
    )
}
