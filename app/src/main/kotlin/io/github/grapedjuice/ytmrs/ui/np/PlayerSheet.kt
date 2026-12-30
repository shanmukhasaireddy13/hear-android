package io.github.grapedjuice.ytmrs.ui.np

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.Build
import android.view.RoundedCorner
import android.view.View
import androidx.annotation.RequiresApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.Axis
import io.github.grapedjuice.ytmrs.ui.CoverStage
import io.github.grapedjuice.ytmrs.ui.CoverSwipe
import io.github.grapedjuice.ytmrs.ui.DOCK_DROP
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.MiniPlayer
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.axisDrags
import io.github.grapedjuice.ytmrs.ui.glass.GLASS_GONE
import io.github.grapedjuice.ytmrs.ui.glass.GlassMini
import io.github.grapedjuice.ytmrs.ui.glass.glassFilled
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.sharedTouches
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

/**
 * Where the player's parts are, as they were laid out, and from that where its one shape is right
 * now. What moves every frame asks here while it is placed or drawn, so nothing is composed for it.
 *
 * [open] is the open amount; [dropped] how far the bar has dropped into the tabs' place and [away] how
 * far it has gone off the screen, 0 to 1 each.
 */
@Stable
internal class PlayerGeometry(private val open: () -> Float, private val dropped: () -> Float, private val away: () -> Float) {
    /** The whole screen. */
    var screen by mutableStateOf(IntSize.Zero)

    /** The mini player at rest, on the screen. */
    var bar by mutableStateOf(Rect.Zero)

    /** The small cover, in the mini player. */
    var miniCover by mutableStateOf(Rect.Zero)

    /** The address of the picture that is loaded there. */
    var smallCover by mutableStateOf<String?>(null)

    /** The big cover's place with Now Playing open. */
    var bigCover by mutableStateOf(Rect.Zero)

    /** How round the bar is, and the phone's own screen. */
    var barCorner by mutableFloatStateOf(0f)
    var screenCorner by mutableFloatStateOf(0f)

    /** How round the shape is at least on its way, and how much of a corner the look leaves: 1 all of it, 0 a square one. */
    var leastRound by mutableFloatStateOf(0f)
    var roundness by mutableFloatStateOf(1f)

    /** How far the bar drops as the tabs hide, and how much more than its own height it takes to be off the screen. */
    var dropBy by mutableFloatStateOf(0f)
    var awayBy by mutableFloatStateOf(0f)

    /** The bar and the screen have been measured. */
    val ready: Boolean get() = !bar.isEmpty && screen.height > 0

    /** How far the bar is under its place at rest. */
    val shift: Float get() = dropped() * dropBy + away() * (bar.height + awayBy)

    /** The mini player where it is now. */
    private val barNow: Rect get() = bar.translate(0f, shift)

    /** The way a finger has from the whole screen to the bar: the shape's top edge goes along with it. */
    val travel: Float get() = barNow.top.coerceAtLeast(1f)

    /** How far down the shape's top edge is. */
    val top: Float get() = if (ready) barNow.top * (1f - open().coerceIn(0f, 1f)) else 0f

    /** The shape as it is now, or as it is [at] another open amount. */
    fun frame(at: Float = open()): PlayerFrame =
        playerFrame(at, screen.width.toFloat(), screen.height.toFloat(), barNow, barCorner, screenCorner, maxOf(screenCorner, leastRound) * roundness)

    /** The small cover on the screen, where the bar is now. */
    private val miniNow: Rect get() = miniCover.translate(bar.left, bar.top + shift)

    /** The flying cover, with the Lyrics screen's small one at [thumb] as far as [lyrics] says. */
    fun cover(lyrics: Float, thumb: Rect): Rect = coverRect(open(), lyrics, miniNow, bigCover, thumb)

    /** How far the bar's words are moved out of the way of the flying cover, in px. On its way to the Lyrics screen it is narrower than here. */
    fun wordsAside(rtl: Boolean): Float = miniNow.let { wordsAside(coverRect(open(), 0f, it, bigCover, bigCover), it, rtl) }

    /** How much taller than the bar the shape is: its bottom edge is that far under the bar's own, which goes along with the top one. */
    val lineDrop: Float get() = if (ready) (frame().height - bar.height).coerceAtLeast(0f) else 0f
}

/**
 * The mini player and Now Playing: one shape that is the bar when closed and the whole screen when
 * open ([playerFrame]). On the way between, everything of both is cut to it: Now Playing goes along
 * with its top edge and fades out first, its color goes over to the bar's, and the bar's words come in
 * last. The big cover flies between its two places in it ([CoverStage]). The pages and the tabs stay
 * where they are under it.
 *
 * A finger anywhere on it drags it up and down, one to one with its top edge, also when it is caught
 * on its way. The drag is followed here, on the whole screen, which never moves.
 *
 * [covered] is for what a screen reader finds in the bar, [idle] whether no list is moving.
 */
@Composable
internal fun PlayerSheet(ui: Ui, state: PlayerState, queue: QueueView, geo: PlayerGeometry, covered: Modifier, idle: () -> Boolean) {
    val theme = Ytm.theme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val round = Ytm.corners.bar
    val loaded by rememberUpdatedState(state.mediaId != null)
    SideEffect {
        with(density) {
            geo.barCorner = 24.dp.toPx() * round
            geo.leastRound = 32.dp.toPx()
            geo.roundness = round.coerceAtMost(1f)
        }
    }
    val view = LocalView.current
    LaunchedEffect(view, LocalConfiguration.current) {
        // The window knows its screen once it has been laid out.
        withFrameNanos {}
        geo.screenCorner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) cornerOf(view) else 0f
    }
    LaunchedEffect(ui, geo) { snapshotFlow { geo.bigCover.width.roundToInt() }.collect { ui.coverSide = it } }
    val awake = ui.npAwake
    val kept = rememberKept(loaded = state.mediaId != null, idle = idle)
    val there = awake || kept
    // It is placed, and so drawn and touched, only while some of it shows. Once before that too, to know where the cover goes.
    val npThere by remember(ui, geo) { derivedStateOf { ui.np.value > 0f || geo.bigCover.isEmpty } }
    val flying by remember(ui) { derivedStateOf { ui.np.value > 0f } }
    val wordsThere by remember(ui) { derivedStateOf { ui.np.value < WORDS_GONE || ui.npFade.value < 1f } }
    val outline = remember(geo) { PlayerOutline(geo) }
    // In the Liquid Glass look the bar is glass, which turns into the solid color as it opens ([GlassMini]) and has a line of its own.
    val glass = isGlass()
    val solidFrom = if (glass) GLASS_GONE else 0f
    // Material tells the bar from the page by its color alone.
    val lined = LocalSpec.current.style != LookStyle.Material
    Box(
        Modifier.fillMaxSize().onSizeChanged { geo.screen = it }
            // The cut is the shape: the rest of the screen neither shows it nor gives it touches.
            .graphicsLayer {
                shape = outline
                clip = ui.np.value < 1f && geo.ready
            }
            .drawWithContent {
                val p = ui.np.value
                // Solid all the way, under everything: the page never shines through.
                if (p > 0f && p >= solidFrom && p < 1f) drawRect(theme.color { it.miniBg }.compositeOver(theme.color { it.bg }))
                drawContent()
                // The bar's own line too, so it is the same one before and after. It fades with the bar's words where Now Playing fades in place.
                val fade = ui.npFade.value
                if (geo.ready && lined) {
                    if (p < 1f) drawEdge(geo.frame(), theme.color { it.line }, edgeAlpha(p) * if (glass) glassFilled(p) else 1f) else if (fade < 1f && !glass) drawEdge(geo.frame(0f), theme.color { it.line }, 1f - fade)
                }
            }
            // The drag before what keeps the touch from the buttons: it has to see it first.
            .pointerInput(ui, geo) { playerDrags(ui, geo) { loaded } }
            .pointerInput(ui) { catchWhole { ui.playerCaught } },
    ) {
        if (glass) GlassMini(ui, geo)
        val swipe = if (there) remember { CoverSwipe(ui.player, scope, state.artworkUri) } else null
        if (swipe != null) {
            PlacedWhile({ npThere }) { NowPlayingLayer(ui, state, queue, geo, swipe, awake) }
        }
        // The mini player's place, over the tabs and the gap between them: never wider than 480.
        Box(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 504.dp).fillMaxWidth()
                .navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = DOCK_DROP + 8.dp)
                .onGloballyPositioned { geo.bar = Rect(it.positionInParent(), it.size.toSize()) },
        ) {
            PlacedWhile(
                { wordsThere },
                covered.graphicsLayer {
                    val fade = ui.npFade.value
                    if (fade < 1f) {
                        // Reduce motion: Now Playing fades in and out over it, and it stays where it is.
                        translationY = geo.shift
                        alpha = 1f - fade
                    } else {
                        translationY = if (geo.ready) geo.top - geo.bar.top else 0f
                        alpha = wordsAlpha(ui.np.value)
                    }
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            ) { MiniPlayer(state, queue, ui, geo) }
        }
        if (swipe != null) {
            // A moving cover is a view, which would keep the swipe under it from its touches.
            PlacedWhile({ flying }, Modifier.sharedTouches(Unit) {}) { CoverStage(ui, state, queue, geo, swipe, awake, ui.coverClip) }
        }
    }
}

/** The shape, for the layer that cuts everything to it: asked again on every frame that moves it. */
private class PlayerOutline(private val geo: PlayerGeometry) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val f = geo.frame()
        return Outline.Rounded(RoundRect(f.left, f.top, f.right, f.bottom, CornerRadius(f.corner)))
    }
}

/** The bar's fine line, around the shape wherever it is. */
private fun DrawScope.drawEdge(f: PlayerFrame, color: Color, alpha: Float) {
    val w = 1.dp.toPx()
    drawRoundRect(
        color, Offset(f.left + w / 2f, f.top + w / 2f), Size(f.width - w, f.height - w),
        CornerRadius((f.corner - w / 2f).coerceAtLeast(0f)), alpha = alpha, style = Stroke(w),
    )
}

/**
 * [content], measured all the time but there only while [shown]: when not, it isn't drawn, takes no
 * touches and a screen reader doesn't find it, and nothing is composed or measured to bring it back.
 */
@Composable
internal fun PlacedWhile(shown: () -> Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val parts = measurables.map { it.measure(constraints) }
        layout(parts.maxOfOrNull { it.width } ?: 0, parts.maxOfOrNull { it.height } ?: 0) {
            if (shown()) parts.forEach { it.place(0, 0) }
        }
    }
}

/** A touch that comes down while the player is on its way takes hold of the whole of it: the buttons under the finger get none of that touch. */
private suspend fun PointerInputScope.catchWhole(caught: () -> Boolean) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!caught()) return@awaitEachGesture
        down.consume()
        do {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            e.changes.forEach { it.consume() }
        } while (e.changes.any { it.pressed })
    }
}

/** Dragging the player up and down, from the bar, from the whole screen or from anywhere between. Only one with a song in it ([loaded]) opens; one that lost its song while open still closes. */
private suspend fun PointerInputScope.playerDrags(ui: Ui, geo: PlayerGeometry, loaded: () -> Boolean) {
    var caught = false
    var start = 0f
    var wasOpen = false
    // Where the finger was, counted from its touch.
    var last = Float.NaN
    axisDrags(
        caught = {
            caught = ui.playerCaught
            if (caught) Axis.Y else null
        },
        accept = { it == Axis.Y && (loaded() || ui.np.value > 0f) && geo.ready && ui.npFade.value == 1f && ui.lyr.value < 0.05f },
        onStart = {
            wasOpen = ui.nowPlayingOpen
            ui.np.grab()
            start = ui.np.value
            // The few px a finger moves before it counts as a drag are not made up for: that would be a jump.
            last = if (caught) 0f else Float.NaN
        },
        onDrag = { _, d ->
            // Step by step, so it turns around with the finger also when that went on past an end.
            if (!last.isNaN()) ui.np.follow(ui.np.value - (d.y - last) / geo.travel)
            last = d.y
        },
        onEnd = { _, v ->
            val up = -v.y
            ui.letGoNowPlaying(opensFrom(ui.np.value, start, wasOpen, up / density), up / geo.travel)
        },
    )
}

/**
 * Whether Now Playing is kept ready while the app is in view and a song is loaded, so that the first
 * swipe doesn't have to build it: from a moment after the app has settled and no list moves ([idle]).
 * Not on a phone with little memory, nor once memory is short; then it is there only while it is open.
 */
@Composable
private fun rememberKept(loaded: Boolean, idle: () -> Boolean): Boolean {
    val context = LocalContext.current.applicationContext
    var kept by remember { mutableStateOf(false) }
    var tight by remember { mutableStateOf(context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true) }
    val stage by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val inView = stage.isAtLeast(Lifecycle.State.STARTED)
    val idleNow by rememberUpdatedState(idle)
    LaunchedEffect(loaded, tight, inView) {
        if (!loaded || tight || !inView || kept) return@LaunchedEffect
        delay(KEEP_AFTER_MS)
        snapshotFlow { idleNow() }.first { it }
        kept = true
    }
    DisposableEffect(context) {
        val trims = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) {}

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() {
                tight = true
                kept = false
            }

            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                // Short of memory while in use: not again. Put aside in the background: ready again once the app is back.
                if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW || level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) tight = true
                if (tight || level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) kept = false
            }
        }
        context.registerComponentCallbacks(trims)
        onDispose { context.unregisterComponentCallbacks(trims) }
    }
    return kept && loaded
}

/** The app has started and drawn its first page by then. */
private const val KEEP_AFTER_MS = 1500L

/** How round the corners of the phone's screen are, in px; 0 when it doesn't say. */
@RequiresApi(Build.VERSION_CODES.S)
private fun cornerOf(view: View): Float {
    val insets = view.rootWindowInsets ?: return 0f
    // The least round one: the shape has one radius for all four.
    return listOf(RoundedCorner.POSITION_TOP_LEFT, RoundedCorner.POSITION_TOP_RIGHT, RoundedCorner.POSITION_BOTTOM_RIGHT, RoundedCorner.POSITION_BOTTOM_LEFT)
        .minOf { insets.getRoundedCorner(it)?.radius ?: 0 }.toFloat()
}
