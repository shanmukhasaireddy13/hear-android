package io.github.grapedjuice.ytmrs.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.grapedjuice.ytmrs.innertube.Thumb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/** How far down an album's or playlist's page its title starts: the cover has the room over it. */
internal val COVER_ROOM = 304.dp

/** How tall the cover is there, and the blurred copy behind it. */
private val COVER_HEIGHT = 360.dp
private val MIST_HEIGHT = 420.dp

/** How the cover at the top of its page fades, as plain numbers. */
internal object CoverFade {
    /** How far the cover has gone once the page is [scrolled] this many dp, 0 to 1. */
    fun travel(scrolled: Float): Float = (scrolled / 300f).coerceIn(0f, 1f)

    /** How much of the cover shows by then: all of it at first, and nothing before it is under the page's title. */
    fun left(scrolled: Float): Float = 1f - ((travel(scrolled) - 0.2f) / 0.65f).coerceIn(0f, 1f)

    /** How much of the blurred copy shows [down] this far (0 at its top, 1 at its end). */
    fun mist(down: Float): Float = 0.8f * (1f - ((down - 0.6f) / 0.4f).coerceIn(0f, 1f))

    /**
     * What the status bar, [bar] dp tall, has under it on a page [width] dp wide that is scrolled [scrolled] dp: the part
     * of its cover ([top]) that is there by then, darkened by [dim], and through it as far as it has faded the gray
     * [beneath]. With [still] the cover only goes with the page.
     */
    fun under(top: CoverTop, width: Float, bar: Float, scrolled: Float, still: Boolean, dim: Float, beneath: Float): BarEnds {
        val grown = if (still) 1f else 1f + GROWS * travel(scrolled)
        val from = (if (still) scrolled else scrolled * (1f - STAYS)) / grown
        val to = from + bar / grown
        val height = COVER_HEIGHT.value
        val solid = left(scrolled) * (1f - (((from + to) / 2f / height - MELTS) / (MELTED - MELTS)).coerceIn(0f, 1f))
        fun seen(gray: Float) = beneath + (gray * (1f - dim) - beneath) * solid
        fun seen(end: BarEnd) = BarEnd(seen(end.darkest), seen(end.lightest))
        return top.ends(width, height, from, to).let { BarEnds(seen(it.left), seen(it.right)) }
    }

    /** How the blurred copy looks over a [page] that gray, for a cover with that much [light]: about, as a gray's channel. */
    fun beneath(light: Float, page: Float, lightPage: Boolean): Float {
        val copy = if (lightPage) maxOf(1f - (1f - light) * 0.4f, CoverBlur.LIGHT_LEAST) else minOf(light, MIST_MOST)
        return page + (CoverBlur.encoded(copy) - page) * mist(0f)
    }

    /** How much the cover grows on its way, how much of the page's way it stays behind, and from where to where down it melts away. */
    const val GROWS = 0.22f
    const val STAYS = 0.2f
    const val MELTS = 0.42f
    const val MELTED = 0.84f

    /** How far below the status bar the last of the shade for its icons is, in dp, and in how many straight pieces it goes. */
    const val SHADE_BELOW = 64f
    private const val SHADE_PIECES = 8

    /**
     * How much there is of that shade from the top of the screen (0) to its end (1), under a status bar [bar] dp tall: whole
     * behind the bar, then gone so slowly that it has no edge.
     */
    fun shade(bar: Float): Array<Pair<Float, Float>> = Array(SHADE_PIECES + 2) { i ->
        val t = (i - 1).coerceAtLeast(0) / SHADE_PIECES.toFloat()
        val from = if (i == 0) 0f else bar / (bar + SHADE_BELOW)
        Pair(from + (1f - from) * t, 1f - t * t * (3f - 2f * t))
    }
}

/**
 * A cover's blurred copy, made once: [soft] is stretched over its place and fades out toward its
 * end by itself, so drawing it costs no layer. [bright] is how bright the cover is, 0 to 1.
 */
internal class CoverMist(val soft: ImageBitmap, val bright: Float)

/** The blurred copy keeps the cover's own light, as far as the title over it allows. */
private val MistLook = CoverLook(warp = 0f, saturation = 1.2f, level = 1f)

/** The most light (relative luminance) the copy has on a dark page. */
private const val MIST_MOST = 0.2f

/** [bitmap]'s middle square as the blurred copy, for a [light] page or a dark one; with [dimBright] a bright cover's is darker. */
internal fun coverMist(bitmap: Bitmap, light: Boolean, dimBright: Boolean): CoverMist? {
    val side = CoverBlur.SIDE
    val px = middlePixels(bitmap)
    val colors = Palette.fromPixels(px) ?: return null
    val look = if (dimBright && !light) MistLook.copy(level = 1f - Palette.dimFor(colors.brightness)) else MistLook
    val out = CoverBlur.grade(CoverBlur.soften(px, colors.accent), look, colors.brightness, if (light) CoverBlur.LIGHT_LEAST else MIST_MOST, light)
    for (i in out.indices) {
        val alpha = (CoverFade.mist((i / side + 0.5f) / side) * 255f).roundToInt()
        out[i] = (out[i] and 0xFFFFFF) or (alpha shl 24)
    }
    return CoverMist(Bitmap.createBitmap(out, side, side, Bitmap.Config.ARGB_8888).asImageBitmap(), colors.brightness)
}

/** The blurred copy of the cover at [url]: null until it is made, and with covers hidden. */
@Composable
private fun rememberMist(url: String?): CoverMist? {
    val context = LocalContext.current
    val hidden = LocalHideCovers.current
    val from = url.takeUnless { hidden }
    val light = Ytm.light
    val dimBright = LocalSpec.current.dimBright
    var mist by remember(from, light, dimBright) { mutableStateOf<CoverMist?>(null) }
    LaunchedEffect(from, light, dimBright) {
        if (from == null) return@LaunchedEffect
        val bitmap = smallCover(context, from) ?: return@LaunchedEffect
        mist = withContext(Dispatchers.Default) { coverMist(bitmap, light, dimBright) }
    }
    return mist
}

/** What the status bar has under it on a page with a [CoverHead], once the cover is measured ([top]); [blurred] when a blurred copy of it lies behind. */
@Composable
internal fun rememberBehindBar(top: CoverTop?, blurred: Boolean): BehindBar? {
    val light = Ytm.light
    val page = Ytm.theme.to.bgTop
    val still = LocalMotion.current.still
    val width = windowWidth().value
    val bar = statusTop().value
    val dim = if (blurred && LocalSpec.current.dimBright && !light) Palette.dimFor(top?.bright ?: 0f) else 0f
    return remember(top, blurred, light, page, still, width, bar, dim) {
        if (top == null) return@remember null
        val gray = CoverBlur.encoded(CoverLight.of(page).all)
        val beneath = if (blurred) CoverFade.beneath(top.light, gray, light) else gray
        BehindBar { scrolled -> CoverFade.under(top, width, bar, scrolled, still, dim, beneath) }
    }
}

/**
 * The shade over a cover from the top of the node on, where a status bar [bar] tall is: white under [dark] icons and
 * black under white ones, [strong] at its strongest.
 */
internal fun DrawScope.drawBarShade(bar: Dp, dark: Boolean, strong: Float) {
    if (strong <= 0f) return
    val ink = if (dark) Color.White else Color.Black
    val stops = CoverFade.shade(bar.value)
    val height = (bar + CoverFade.SHADE_BELOW.dp).toPx()
    drawRect(
        Brush.verticalGradient(*Array(stops.size) { i -> stops[i].first to ink.copy(alpha = stops[i].second * strong) }, startY = 0f, endY = height),
        size = Size(size.width, height),
    )
}

/**
 * The cover at the top of an album's or playlist's page: edge to edge from the top of the screen,
 * melting into a blurred copy of itself ([blurFrom]) and with it into the page. It is left behind
 * a little, grows and fades out as [list] scrolls, and grows with a [pull] at the top. [art] is drawn in the place of [thumbs], when
 * there is any. [shade] is what the status bar's icons need under them.
 */
@Composable
internal fun CoverHead(thumbs: List<Thumb>, art: (@Composable (Modifier) -> Unit)?, blurFrom: String?, list: LazyListState, pull: TopPull, shade: BarShade?, modifier: Modifier = Modifier) {
    val theme = Ytm.theme
    val motion = LocalMotion.current
    val mist = rememberMist(blurFrom)
    val shown by animateFloatAsState(if (mist != null) 1f else 0f, motion.fadeTween(300, ColorEase), label = "mist")
    val dim = if (LocalSpec.current.dimBright && !Ytm.light) Palette.dimFor(mist?.bright ?: 0f) else 0f
    val dimmed by animateFloatAsState(dim, motion.fadeTween(300, ColorEase), label = "coverDim")
    val bar = statusTop()
    val shaded by animateFloatAsState(shade?.strength ?: 0f, motion.fadeTween(300, ColorEase), label = "barShade")
    Box(modifier.growsWith(pull, COVER_HEIGHT).clipToBounds()) {
        Box(
            Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(MIST_HEIGHT).drawBehind {
                if (mist != null) drawImage(mist.soft, dstSize = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt()), alpha = shown)
            },
        )
        Box(
            Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(COVER_HEIGHT)
                .graphicsLayer {
                    val y = list.headerScroll().coerceAtMost(3000f)
                    if (!motion.still) {
                        val s = 1f + CoverFade.GROWS * CoverFade.travel(y / density)
                        translationY = y * CoverFade.STAYS
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0.5f, 0f)
                    }
                    alpha = CoverFade.left(y / density)
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    if (dimmed > 0f) drawRect(Color.Black, alpha = dimmed)
                    drawRect(Brush.verticalGradient(CoverFade.MELTS to Color.Black, CoverFade.MELTED to Color.Transparent), blendMode = BlendMode.DstIn)
                },
        ) {
            if (art != null) {
                art(Modifier.fillMaxSize())
            } else {
                // The row's and the card's small covers under the large one (already loaded), so it
                // never shows empty: the upper layers stay clear until their own image is decoded.
                CoverPx(thumbs, 256, Modifier.fillMaxSize(), RectangleShape)
                CoverPx(thumbs, 544, Modifier.fillMaxSize(), RectangleShape, overlay = true)
                CoverPx(thumbs, 1200, Modifier.fillMaxSize(), RectangleShape, overlay = true)
            }
        }
        // Over both: under the clock what its icons need, and under the title the page's color.
        Box(
            Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(MIST_HEIGHT).drawBehind {
                val y = -list.headerScroll().coerceAtMost(3000f)
                drawBarShade(bar, shade?.dark == true, shaded)
                drawPageVeil(theme, 0.5f to 0f, 0.78f to 0.7f, 1f to 0f, y = y)
            },
        )
    }
}
