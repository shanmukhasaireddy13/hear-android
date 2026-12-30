package io.github.grapedjuice.ytmrs.ui

import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.util.lerp
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueItem
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * The sideways swipe of the big cover: a finger on the cover's place in Now Playing moves it
 * ([coverSwipe]), and the covers go by it ([CoverStage]). [first] is the cover it starts with.
 */
@Stable
internal class CoverSwipe(private val player: PlayerController, private val scope: CoroutineScope, first: String?) {
    /** How far the card in the middle has gone, in px. */
    val x = Animatable(0f)

    /** What the cover shows. It follows the song 90 ms after it changes (the ladder's first step), and melts over to it with [animateChange]. */
    var displayUrl by mutableStateOf(first)
    var animateChange by mutableStateOf(false)
    private var dir = 0

    /** The song that comes in from the edge; null when there is none on that side. */
    var peek by mutableStateOf<QueueItem?>(null)
        private set

    /** A landed swipe is on its way: the next one waits for it. */
    var busy by mutableStateOf(false)
        private set

    /**
     * The card in the middle keeps its key; on a landed swipe the incoming card takes the
     * middle's key, so it stays as it is (already loaded) and nothing flashes.
     */
    var mainKey by mutableIntStateOf(0)
        private set

    /** The finger has gone [raw] px since it touched, on a screen [w] wide. */
    fun drag(raw: Float, w: Float, queue: QueueView, motion: Motion) {
        val sg = sign(raw).toInt()
        if (sg != 0 && sg != dir) {
            dir = sg
            peek = if (sg < 0) queue.next else queue.previous
        }
        val a = abs(raw)
        val shown = when {
            peek == null -> raw * 0.3f
            a <= w / 2 -> raw
            else -> sg * (w / 2 + (a - w / 2) * 0.55f)
        }
        scope.launch { x.animateTo(shown, motion.spring(1800f, 0.85f, 0.5f)) }
    }

    /** The finger let go at [speed] px a second; past [flick] that is enough by itself. True when the swipe lands and the song changes. */
    fun release(speed: Float, flick: Float, w: Float, motion: Motion): Boolean {
        val at = x.targetValue
        val sg = sign(at)
        val target = peek
        val flicked = abs(speed) > flick && sign(speed) == sg
        if (target == null || sg == 0f || !(abs(at) > 0.209f * w || flicked)) {
            home(speed, motion)
            return false
        }
        busy = true
        scope.launch {
            x.animateTo(sg * w, motion.spring(240f, 0.66f, 0.5f), speed)
            // The incoming card is in the middle now: make it the main one.
            mainKey += 1
            animateChange = false
            displayUrl = target.artwork
            x.snapTo(0f)
            peek = null
            dir = 0
            busy = false
            if (sg < 0) player.next() else player.previousSong()
        }
        return true
    }

    /** Back to the middle. */
    fun home(speed: Float, motion: Motion) {
        scope.launch {
            x.animateTo(0f, motion.spring(380f, 0.6f, 0.5f), speed)
            if (!busy) {
                peek = null
                dir = 0
            }
        }
    }
}

/**
 * Takes the sideways swipe of the cover, on the place it has in Now Playing rather than on the cover
 * itself: that one is scaled, turned and moved, and would measure the finger by its own size.
 */
@Composable
internal fun Modifier.coverSwipe(ui: Ui, queue: QueueView, geo: PlayerGeometry, swipe: CoverSwipe): Modifier {
    // Read by the swipe without restarting it when the queue changes mid-drag.
    val queueNow by rememberUpdatedState(queue)
    val motion by rememberUpdatedState(LocalMotion.current)
    val haptics = LocalHapticFeedback.current
    return pointerInput(ui, geo, swipe) {
        axisDrags(
            // Up and down is the whole player's.
            accept = { it == Axis.X && ui.np.value > 0.97f && !swipe.busy && ui.lyr.value < 0.05f },
            onDrag = { _, d -> swipe.drag(d.x, geo.screen.width.toFloat().coerceAtLeast(1f), queueNow, motion) },
            onEnd = { _, v ->
                if (swipe.release(v.x, 450.dp.toPx(), geo.screen.width.toFloat().coerceAtLeast(1f), motion)) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            },
            onCancel = { swipe.home(0f, motion) },
        )
    }
}

/**
 * The big cover, drawn above Now Playing so it can fly between the mini player's cover and its
 * place in Now Playing as [Ui.np] goes from 0 to 1, inside the shape the two are ([PlayerGeometry]).
 *
 * Open, it is the track-change stage: swiping it sideways ([swipe]) carries it along a shallow arc
 * (it dips 28·t², tilts 7°·t and shrinks by 6%·|t|, t in screen widths) while the next or
 * previous cover comes in from the edge on the same arc. Past 21% of the width or a
 * 450 dp/s flick it lands on a 240 / 0.66 spring and the song changes; otherwise it springs
 * home on 380 / 0.6. Any other song change melts the cover in place ([MeltCover]) 90 ms in.
 *
 * Paused, it rests at 88% of its size, over 500 ms; not with Reduce motion.
 *
 * While Now Playing is closed ([awake] false) it keeps the song's cover loaded and does nothing else.
 *
 * [clip] is the song's cover as a moving one, or null: it plays over the still cover while that is its
 * own and Now Playing is up ([CoverClip]).
 */
@Composable
internal fun CoverStage(ui: Ui, state: PlayerState, queue: QueueView, geo: PlayerGeometry, swipe: CoverSwipe, awake: Boolean, clip: ShownClip? = null) {
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val big = geo.bigCover
    if (big.width <= 0f) return

    LaunchedEffect(state.artworkUri) {
        val url = state.artworkUri
        if (url == swipe.displayUrl) return@LaunchedEffect
        val open = ui.np.value > 0.97f
        if (open) delay(motion.fade(90).toLong())
        swipe.animateChange = open
        swipe.displayUrl = url
    }

    // On the Lyrics screen the cover sits as a 44 thumbnail in the header, 6 past its first button, which is 40 wide.
    val lyr = ui.lyr
    val statusTopPx = with(density) { WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx() }
    val thumbStart = lyricsBarSide() + 40.dp + 6.dp
    val rtl = rightToLeft()
    val thumb = with(density) {
        val x = if (rtl) geo.screen.width - (thumbStart + 44.dp).toPx() else thumbStart.toPx()
        Rect(Offset(x, statusTopPx + 8.dp.toPx()), Size(44.dp.toPx(), 44.dp.toPx()))
    }

    // The previous and next covers, loaded at this size into the memory cache as the song
    // changes, so the card a swipe brings in has its art from its first frame.
    val context = LocalContext.current
    val stagePx = big.width.roundToInt()
    val around = listOfNotNull(queue.previous?.artwork, queue.next?.artwork)
    val hidden = LocalHideCovers.current
    LaunchedEffect(around, stagePx, hidden, awake) {
        if (hidden || !awake) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        for (url in around) {
            loader.enqueue(ImageRequest.Builder(context).data(url).size(stagePx).allowHardware(false).build())
        }
    }

    // The app has the moving cover's colors until that is gone or Now Playing is closed. The app being left for a
    // moment is neither, so they don't change back and forth for it. They go a little later than the cover: the app's
    // colors follow a new song 360 ms in, and would go back to the last still cover's until then.
    val coloring = clip?.takeIf { awake && !hidden }
    LaunchedEffect(coloring) {
        delay(motion.fade(500).toLong())
        ClipColors.frame?.clip?.let { if (it != coloring) ClipColors.drop(it) }
    }
    DisposableEffect(Unit) {
        onDispose { ClipColors.frame?.let { ClipColors.drop(it.clip) } }
    }

    // Read only as it is drawn.
    val rest = animateFloatAsState(if (state.playWhenReady || motion.still) 0f else 1f, motion.moveTween(500), label = "coverRest")

    Box(
        Modifier
            .offset { IntOffset(big.left.roundToInt(), big.top.roundToInt()) }
            .size(with(density) { big.width.toDp() })
            .graphicsLayer {
                alpha = ui.npFade.value
                transformOrigin = TransformOrigin(0f, 0f)
                val l = lyr.value.coerceIn(0f, 1f)
                val at = geo.cover(l, thumb)
                val s = at.width.coerceAtLeast(10f)
                // Smaller while paused, around its middle: all of it here, none of it at the mini player or on the Lyrics screen.
                val k = 1f - 0.12f * rest.value * ui.np.value * (1f - l)
                val inset = s * (1f - k) / 2f
                translationX = at.left - big.left + inset
                translationY = at.top - big.top + inset
                scaleX = s * k / big.width
                scaleY = s * k / big.width
            },
    ) {
        val coverPx = big.width.roundToInt()
        val dpPx = density.density
        val w = geo.screen.width.toFloat().coerceAtLeast(1f)
        // The neighbor, one screen width away on the same arc (only while swiping), then the
        // card in the middle. Both come from one loop, so a key moves with its card: on a landed
        // swipe the neighbor's composition (and its loaded image) becomes the middle card's.
        val sx = swipe.x
        val n = swipe.peek
        val cards = buildList {
            if (n != null) add(Triple(swipe.mainKey + 1, n.artwork, true))
            add(Triple(swipe.mainKey, swipe.displayUrl, false))
        }
        for ((k, url, neighbor) in cards) {
            key(k) {
                ArcCard(offset = if (neighbor) ({ sx.value - sign(sx.value) * w }) else ({ sx.value }), w = w, dpPx = dpPx, ui = ui, geo = geo, thumb = thumb, big = big) {
                    MeltCover(
                        url, animate = !neighbor && swipe.animateChange, sizePx = coverPx, small = geo.smallCover,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (!neighbor && awake) StageClip(ui, clip, url, state.isPlaying)
                }
            }
        }
    }
}

/**
 * The moving cover on the card in the middle, there only while the app is on the screen: leaving the composition is what
 * gives its decoder back. It holds still where the cover can't be seen, on the Lyrics screen with its controls gone.
 */
@Composable
private fun StageClip(ui: Ui, clip: ShownClip?, url: String?, playing: Boolean) {
    val stage by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    if (!stage.isAtLeast(Lifecycle.State.STARTED)) return
    val seen by remember(ui) { derivedStateOf { ui.lyr.value < 1f - UNSEEN || ui.lyricsBars.value > UNSEEN } }
    CoverClip(clip, url, playing && seen, Modifier.fillMaxSize())
}

/**
 * One cover on the arc, [offset] px from the middle. Its corners go from the mini player's
 * 12 to 24 as it opens; its shadow comes in at the end of the way, as one
 * that changes in every frame of it costs a lot.
 */
@Composable
private fun ArcCard(
    offset: () -> Float,
    w: Float,
    dpPx: Float,
    ui: Ui,
    geo: PlayerGeometry,
    thumb: Rect,
    big: Rect,
    content: @Composable () -> Unit,
) {
    val p = ui.np
    val corners = Ytm.corners
    val small = 12f * corners.thumb
    val open = 24f * corners.cover
    val onLyrics = 10f * corners.thumb
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            val ox = offset()
            val t = arcT(ox, w)
            translationX = ox
            translationY = dip(ox, w, dpPx)
            rotationZ = 7f * t
            val s = 1f - 0.06f * abs(t)
            scaleX = s
            scaleY = s
            val v = p.value.coerceIn(0f, 1f)
            val l = ui.lyr.value.coerceIn(0f, 1f)
            // The small cover on the Lyrics screen goes and comes with the controls it sits among.
            alpha = 1f - l * v * (1f - ui.lyricsBars.value)
            val scale = geo.cover(l, thumb).width / big.width
            val radius = lerp(small, lerp(open, onLyrics, l), v) * dpPx / scale.coerceAtLeast(0.05f)
            shape = RoundedCornerShape(radius)
            clip = true
            shadowElevation = 28f * dpPx * ((v - 0.9f) / 0.1f).coerceAtLeast(0f)
            ambientShadowColor = Color.Black
            spotShadowColor = Color.Black
        },
    ) {
        content()
    }
}

/** Where a card [x] from the center sits on the swipe arc: -1.4 .. 1.4 screen widths. */
internal fun arcT(x: Float, w: Float): Float = (x / w).coerceIn(-1.4f, 1.4f)

internal fun dip(x: Float, w: Float, dpPx: Float): Float { val t = arcT(x, w); return 28f * dpPx * t * t }
