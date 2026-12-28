package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** What a page has under the status bar while it is at its top. */
sealed interface UnderBar {
    /** One cover, from side to side. */
    data class OneCover(val url: String) : UnderBar

    /** Four covers in a square: the upper two. */
    data class TwoCovers(val left: String, val right: String) : UnderBar

    /** A picture the app draws itself, in these colors at its left and at its right. */
    data class Painted(val left: Color, val right: Color) : UnderBar
}

/**
 * How light it looks behind the clock, or behind the battery, as a gray's channel (0 is black, 1 white): the
 * [darkest] place there, where black icons read worst, and the [lightest], where white ones do.
 */
internal data class BarEnd(val darkest: Float, val lightest: Float)

/** Both ends of the status bar: the clock's and the battery's. */
internal data class BarEnds(val left: BarEnd, val right: BarEnd) {
    val darkest: Float get() = min(left.darkest, right.darkest)
    val lightest: Float get() = max(left.lightest, right.lightest)
}

/** What the status bar has under it with the page scrolled that far, in dp. */
internal fun interface BehindBar {
    fun at(scrolled: Float): BarEnds
}

/** Which icons the status bar has over a cover, and what it takes for them to read there. */
internal object BarSums {
    /** The contrast the icons have, to 1. */
    const val READS = 4.5f

    /** The strongest shade: more would be a strip over the cover. */
    const val MOST_SHADE = 0.3f

    /** The other icons have to read this much better before they take over while the page scrolls, or the two could take turns. */
    private const val BETTER = 1.4f

    /** What a gray's channel has to be for [dark] icons to read on it: this much at least, and for white ones at most. */
    private fun edge(dark: Boolean): Float = CoverBlur.encoded(if (dark) READS * 0.05f - 0.05f else 1.05f / READS - 0.05f)

    /** The contrast of black icons ([dark]), or of white ones, on [gray]. */
    fun contrast(dark: Boolean, gray: Float): Float {
        val light = CoverBlur.linear(gray)
        return if (dark) (light + 0.05f) / 0.05f else 1.05f / (light + 0.05f)
    }

    /** The same in the place where they read worst: a dark lock of hair behind half of the clock is enough to lose black ones. */
    fun worst(dark: Boolean, ends: BarEnds): Float = contrast(dark, if (dark) ends.darkest else ends.lightest)

    /** Whether the icons over [ends] are dark: the page's [own] where those read, or else the ones that read better. */
    fun dark(ends: BarEnds, own: Boolean): Boolean {
        val mine = worst(own, ends)
        return if (mine < READS && worst(!own, ends) > mine) !own else own
    }

    /** The same while the page scrolls, with the icons it has [now]: those stay as long as they are about as good. */
    fun next(ends: BarEnds, now: Boolean): Boolean {
        val mine = worst(now, ends)
        return if (mine < READS && worst(!now, ends) > mine * BETTER) !now else now
    }

    /** How strong a shade [dark] icons need over [ends], white under dark ones and black under white ones: none where they read by themselves. */
    fun shade(ends: BarEnds, dark: Boolean): Float {
        if (worst(dark, ends) >= READS) return 0f
        val need = edge(dark)
        val strength = if (dark) {
            (need - ends.darkest) / (1f - ends.darkest)
        } else {
            1f - need / ends.lightest
        }
        return strength.coerceIn(0f, MOST_SHADE)
    }
}

/** How light a cover is from place to place: [COLS] by [ROWS] parts of it, row by row, each with its light (relative luminance). It is [wide] times as wide as it is tall. */
internal class CoverLight(private val parts: FloatArray, private val wide: Float) {
    /** The light of all of it together. */
    val all: Float = parts.average().toFloat()

    /**
     * How a part of the cover looks, as a gray's channel, where the cover fills a box [width] by [height] and is
     * cut off at two of its sides, evenly, or at its top the less the more [lean] is toward -1. The part goes
     * from [x0] to [x1] of the box's width, and from [y0] to [y1] down it.
     */
    fun gray(width: Float, height: Float, x0: Float, x1: Float, y0: Float, y1: Float, lean: Float = 0f): Float {
        val tall = max(height, width / wide)
        val across = tall * wide
        val cutX = (across - width) / 2f
        val cutY = (tall - height) * (1f + lean) / 2f
        val cols = touched((cutX + x0 * width) / across, (cutX + x1 * width) / across, COLS)
        val rows = touched((cutY + y0) / tall, (cutY + y1) / tall, ROWS)
        var sum = 0f
        for (y in rows) for (x in cols) sum += parts[y * COLS + x]
        return CoverBlur.encoded(sum / (rows.count() * cols.count()))
    }

    /** Which of [count] rows or columns [from] to [to] (0 to 1) touches, one at least. */
    private fun touched(from: Float, to: Float, count: Int): IntRange {
        val first = (from * count).toInt().coerceIn(0, count - 1)
        return first..(ceil(to * count).toInt() - 1).coerceIn(first, count - 1)
    }

    companion object {
        /** Many side by side: of an artist's wide photo only the middle is on the screen, and the clock is over a little of that. */
        private const val COLS = 128
        private const val ROWS = 32

        /** [px], a picture [w] by [h] (ARGB); null for none. */
        fun of(px: IntArray, w: Int, h: Int): CoverLight? {
            if (w <= 0 || h <= 0 || px.size < w * h) return null
            val linear = FloatArray(256) { CoverBlur.linear(it / 255f) }
            fun light(p: Int) = 0.2126f * linear[p shr 16 and 0xFF] + 0.7152f * linear[p shr 8 and 0xFF] + 0.0722f * linear[p and 0xFF]
            val parts = FloatArray(COLS * ROWS) { i ->
                val col = i % COLS
                val row = i / COLS
                // One pixel at least, of a very small picture too.
                val x0 = col * w / COLS
                val x1 = max(x0 + 1, (col + 1) * w / COLS)
                val y0 = row * h / ROWS
                val y1 = max(y0 + 1, (row + 1) * h / ROWS)
                var sum = 0f
                for (y in y0 until y1) for (x in x0 until x1) sum += light(px[y * w + x])
                sum / ((x1 - x0) * (y1 - y0))
            }
            return CoverLight(parts, w / h.toFloat())
        }

        /** One color. */
        fun of(color: Color): CoverLight {
            val light = 0.2126f * CoverBlur.linear(color.red) + 0.7152f * CoverBlur.linear(color.green) + 0.0722f * CoverBlur.linear(color.blue)
            return CoverLight(FloatArray(COLS * ROWS) { light }, 1f)
        }
    }
}

/** An [UnderBar], measured: [left] is behind the clock and [right] behind the battery, the same cover, or two in the upper half of a square ([halves]). */
internal class CoverTop(private val left: CoverLight, private val right: CoverLight, private val halves: Boolean = false) {
    /** How bright all of it is, 0 to 1, as [CoverColors] has it. */
    val bright: Float = CoverBlur.encoded((left.all + right.all) / 2f)

    /** The same as light. */
    val light: Float = (left.all + right.all) / 2f

    /** What is behind the clock and the battery with those [from] to [to] dp down the picture, which is [width] by [height] dp; [lean] as in [CoverLight.gray]. */
    fun ends(width: Float, height: Float, from: Float, to: Float, lean: Float = 0f): BarEnds {
        val times = if (halves) 0.5f else 1f

        /** The end that begins [start] of the bar's width from the left of its [cover]. */
        fun end(cover: CoverLight, start: Float): BarEnd {
            var darkest = 1f
            var lightest = 0f
            for (i in 0 until PLACES) {
                val gray = cover.gray(width * times, height * times, (start + i * PLACE) / times, (start + (i + 1) * PLACE) / times, from, to, lean)
                darkest = min(darkest, gray)
                lightest = max(lightest, gray)
            }
            return BarEnd(darkest, lightest)
        }
        return BarEnds(end(left, EDGE), end(right, times - EDGE - PLACES * PLACE))
    }

    private companion object {
        /** Where the clock with its icons begins, and the battery with its own from the other side, in parts of the bar's width. */
        const val EDGE = 0.04f

        /** From there on it is looked at in this many places beside each other, each about as wide as a digit. */
        const val PLACES = 10
        const val PLACE = 0.021f
    }
}

/** The covers measured last: a page that is opened again knows its own at once. */
private val measured = LruCache<UnderBar, CoverTop>(32)

/** [under] measured, off the main thread and from the small copy that is loaded already; null until then, for none, and with covers hidden. */
@Composable
internal fun rememberCoverTop(under: UnderBar?): CoverTop? {
    val context = LocalContext.current
    val from = under.takeUnless { LocalHideCovers.current }
    var top by remember(from) { mutableStateOf(from?.let { known(it) }) }
    LaunchedEffect(from) { if (from != null && top == null) top = measure(context, from)?.also { measured.put(from, it) } }
    return top
}

private fun known(under: UnderBar): CoverTop? =
    if (under is UnderBar.Painted) CoverTop(CoverLight.of(under.left), CoverLight.of(under.right)) else measured.get(under)

private suspend fun measure(context: Context, under: UnderBar): CoverTop? = when (under) {
    is UnderBar.OneCover -> lightOf(context, under.url)?.let { CoverTop(it, it) }
    is UnderBar.TwoCovers -> lightOf(context, under.left)?.let { left -> lightOf(context, under.right)?.let { CoverTop(left, it, halves = true) } }
    is UnderBar.Painted -> known(under)
}

private suspend fun lightOf(context: Context, url: String): CoverLight? {
    val bitmap = smallCover(context, url) ?: return null
    return withContext(Dispatchers.Default) {
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(px, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        CoverLight.of(px, bitmap.width, bitmap.height)
    }
}

/** The shade a cover has under the status bar for the icons over it to read: [strength] strong at its strongest, white under [dark] icons and black under white ones. */
internal class BarShade(val dark: Boolean, val strength: Float) {
    companion object {
        /** For a page at its top, whose own icons are dark or not ([own]). */
        fun of(behind: BehindBar, own: Boolean): BarShade {
            val ends = behind.at(0f)
            val dark = BarSums.dark(ends, own)
            return BarShade(dark, BarSums.shade(ends, dark))
        }
    }
}

/** What each page wants the status bar's icons to be, by the page's key: a page with a cover under them says so, and takes it back as it leaves. */
@Stable
internal class BarIcons {
    private val said = mutableStateMapOf<Long, Boolean>()

    /** Whether the page's icons are dark; null when it leaves them as they are in the rest of the app. */
    fun dark(page: Long): Boolean? = said[page]

    fun say(page: Long, dark: Boolean?) {
        if (dark == null) said.remove(page) else said[page] = dark
    }
}

/**
 * Keeps the status bar's icons right over the cover at the top of [page], as [list] scrolls it by: [behind] knows
 * what is under them (null while nobody does), and [washed] says that the page's own color is there by now.
 */
@Composable
internal fun CoverBarIcons(page: Long, list: LazyListState, behind: BehindBar?, washed: () -> Boolean) {
    val bar = LocalUi.current.bar
    val own = Ytm.light
    val density = LocalDensity.current.density
    LaunchedEffect(page, behind, own, density) {
        if (behind == null) return@LaunchedEffect bar.say(page, null)
        var now = own
        snapshotFlow { if (washed()) WASHED else list.headerScroll() / density }.collect { scrolled ->
            if (scrolled == WASHED) {
                now = own
                bar.say(page, null)
            } else {
                now = if (scrolled <= 0f) BarSums.dark(behind.at(0f), own) else BarSums.next(behind.at(scrolled), now)
                bar.say(page, now)
            }
        }
    }
    DisposableEffect(page) { onDispose { bar.say(page, null) } }
}

/** In the place of how far a page has scrolled: its own color is under the status bar. */
private const val WASHED = -1f

/**
 * The icons of the phone's own bars: the look's, and over the cover of the page on top what suits that cover. Now
 * Playing and Lyrics have the look's again, as soon as they are under the clock. The navigation bar's never change with a cover.
 */
@Composable
internal fun PageBarIcons(ui: Ui) {
    val own = Ytm.light
    val player by remember(ui) { derivedStateOf { ui.np.value > PLAYER_THERE && ui.npFade.value > 0.5f } }
    val want = (if (player) null else ui.bar.dark(ui.nav.top.key)) ?: own
    // Another look has its icons at once.
    var shown by remember(own) { mutableStateOf(want) }
    LaunchedEffect(want, own) {
        if (shown == want) return@LaunchedEffect
        delay(SETTLE_MS)
        shown = want
    }
    SystemBarIcons(own, top = shown)
}

/** How far Now Playing is open when its top edge is under the clock. */
private const val PLAYER_THERE = 0.97f

/** The icons change this long after what is under them has: a page that slides in is about there by then, and has measured its cover. */
private const val SETTLE_MS = 100L
