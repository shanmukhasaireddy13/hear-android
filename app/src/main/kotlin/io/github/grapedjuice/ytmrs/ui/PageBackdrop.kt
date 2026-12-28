package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.pow

/**
 * The design's background in plain numbers: the base color, with a little of the playing cover's color
 * coming straight down from the top. It belongs to the screen and not to a page, so it is as tall and
 * as strong on every one of them.
 */
internal object PageFade {
    /** How far down the color reaches, in dp. */
    const val HEIGHT = 420f

    /** A gradient follows the curve in this many straight pieces: enough that none of them shows, and as many as a gradient may have that costs little. */
    const val PIECES = 8

    /** Where the pieces end, 0 at the top and 1 at [HEIGHT]: close together where the curve bends most, so that all of them are off it by as little. */
    private val bends = List(PIECES + 1) { i ->
        val u = i / PIECES.toFloat()
        val half = (1f - (1f - 2f * min(u, 1f - u)).pow(2f / 3f)) / 2f
        if (u <= 0.5f) half else 1f - half
    }

    /** How much of the color there is [y] dp down the screen: all of it at the top and none from [HEIGHT] on, leaving and arriving so slowly that neither end is a line. */
    fun at(y: Float): Float {
        val left = 1f - (y / HEIGHT).coerceIn(0f, 1f)
        return left * left * (3f - 2f * left)
    }

    /** The background [y] dp down the screen, for one that fades from [top] to [bg]. */
    fun color(top: Color, bg: Color, y: Float): Color = if (top == bg) bg else Palette.mix(bg, top, at(y))

    /** All of the fade: 0 is the top of the screen, 1 is [HEIGHT] down. */
    fun stops(top: Color, bg: Color): List<Pair<Float, Color>> = bends.map { it to color(top, bg, it * HEIGHT) }

    /**
     * A part of the background once more, over what is on it: [tall] dp of it from [y] dp down the screen,
     * as strong as [alphas] says at each share of the way (0 to 1). Where it is solid, what is under it is
     * gone and the background looks untouched.
     */
    fun veil(top: Color, bg: Color, y: Float, tall: Float, alphas: List<Pair<Float, Float>>): List<Pair<Float, Color>> = buildList {
        fun stop(share: Float, alpha: Float) = add(share to color(top, bg, y + share * tall).copy(alpha = alpha))
        for (i in 0 until alphas.lastIndex) {
            val (from, a) = alphas[i]
            val (to, b) = alphas[i + 1]
            stop(from, a)
            // It bends where the fade under it does; past the end of that there is one color.
            if (top != bg) for (bend in bends) {
                val share = (bend * HEIGHT - y) / tall
                if (share > from && share < to) stop(share, a + (b - a) * (share - from) / (to - from))
            }
        }
        stop(alphas.last().first, alphas.last().second)
    }

    /** How wide [picture] is: it is laid side by side over the screen. */
    const val PICTURE = 8

    /**
     * The fade as a picture, [PICTURE] pixels wide and [rows] tall, with [density] of them to a dp. A color between
     * two that the screen has is made of both, in turns from pixel to pixel, so that the one doesn't end in a line where
     * the next begins.
     */
    fun picture(top: Color, bg: Color, rows: Int, density: Float): IntArray {
        val px = IntArray(PICTURE * rows)
        for (y in 0 until rows) {
            val much = at((y + 0.5f) / density)
            fun part(from: Float, to: Float) = (to + (from - to) * much) * 255f
            val r = part(top.red, bg.red)
            val g = part(top.green, bg.green)
            val b = part(top.blue, bg.blue)
            for (x in 0 until PICTURE) {
                val up = turn(x, y)
                px[y * PICTURE + x] = 0xFF shl 24 or ((r + up).toInt() shl 16) or ((g + up).toInt() shl 8) or (b + up).toInt()
            }
        }
        return px
    }

    /** When it is the turn of the pixel at [x], [y] to have the higher of two colors, between 0 and 1: another for each of 8 by 8 pixels, and far from its neighbors'. */
    private fun turn(x: Int, y: Int): Float {
        var turn = 0
        for (bit in 0..2) {
            val across = x shr bit and 1
            val down = y shr bit and 1
            turn = turn shl 2 or (across xor down shl 1) or down
        }
        return (turn + 0.5f) / 64f
    }
}

/**
 * What is behind every page, whichever it is: the design's fade or one flat color, and in another look
 * the drifting lights or the blurred cover. It is drawn here and nowhere else. The pages have no
 * background of their own, so nothing about it changes when they scroll, slide or switch; only a
 * new cover changes it, eased. The fade costs no frames; the rest moves only while [moving].
 *
 * It is on the screen in every frame of whatever moves over it. So the fade is worked out once, as a
 * small picture, and under it is one flat color. Only while the colors ease is it a gradient.
 */
@Composable
internal fun PagesBackdrop(theme: Theme, moving: Boolean) {
    // A layer of its own, so what is drawn over it doesn't draw it again.
    Box(
        Modifier.fillMaxSize().graphicsLayer().drawWithCache {
            val top = theme.to.bgTop
            val bg = theme.to.bg
            val tall = ceil(PageFade.HEIGHT.dp.toPx()).toInt()
            val fade = if (top == bg) null else fadePaint(top, bg, tall, density)
            onDrawBehind {
                val nowTop = theme.color { it.bgTop }
                val nowBg = theme.color { it.bg }
                if (fade == null || nowTop != top || nowBg != bg) {
                    drawPageFade(nowTop, nowBg)
                } else {
                    val end = min(tall.toFloat(), size.height)
                    drawIntoCanvas { it.nativeCanvas.drawRect(0f, 0f, size.width, end, fade) }
                    if (end < size.height) drawRect(bg, topLeft = Offset(0f, end), size = Size(size.width, size.height - end))
                }
            }
        },
    )
    AmbientTint(theme, moving)
    CoverBackdrop(LocalCoverArt.current.pages, moving, over = if (theme.to.light) null else PageShade)
}

/** Lays [PageFade.picture] over the screen as it is, pixel by pixel. */
private fun fadePaint(top: Color, bg: Color, rows: Int, density: Float) = Paint().apply {
    val picture = Bitmap.createBitmap(PageFade.picture(top, bg, rows, density), PageFade.PICTURE, rows, Bitmap.Config.ARGB_8888)
    isFilterBitmap = false
    isDither = false
    shader = BitmapShader(picture, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
}

/** The fade from [top] to [bg] over all of the node, whose top is the screen's. [height] is how far down it reaches, in px. */
internal fun DrawScope.drawPageFade(top: Color, bg: Color, height: Float = PageFade.HEIGHT.dp.toPx()) {
    drawRect(bg)
    if (top != bg) drawRect(Brush.verticalGradient(*PageFade.stops(top, bg).toTypedArray(), startY = 0f, endY = height), size = Size(size.width, min(height, size.height)))
}

/**
 * Hides what scrolls by under the node in the page's own background: that is drawn once more, as strong as
 * [alphas] says from [from] px down the node (0) to [height] px further (1). [y] is how far down the
 * screen that begins, in px.
 */
internal fun DrawScope.drawPageVeil(theme: Theme, vararg alphas: Pair<Float, Float>, y: Float = 0f, from: Float = 0f, height: Float = size.height, alpha: Float = 1f) {
    val stops = PageFade.veil(theme.color { it.bgTop }, theme.color { it.bg }, y / density, height / density, alphas.asList())
    drawRect(
        Brush.verticalGradient(*stops.toTypedArray(), startY = from, endY = from + height),
        topLeft = Offset(0f, from), size = Size(size.width, height), alpha = alpha,
    )
}
