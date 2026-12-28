package io.github.grapedjuice.ytmrs.ui.steps

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.SheetGround
import io.github.grapedjuice.ytmrs.ui.dropShadow
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.blockPointers
import io.github.grapedjuice.ytmrs.ui.glass.GlassKind
import io.github.grapedjuice.ytmrs.ui.glass.LocalGlass
import io.github.grapedjuice.ytmrs.ui.glass.glass
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.rememberTouchExploration
import io.github.grapedjuice.ytmrs.ui.statusTop
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** A hint that can be up: the [step], which one it is, what it points at, and where that was when it was found. */
private data class Hint(val step: Step, val number: Int, val place: Place, val bounds: Rect)

/** Nothing is read or shown before the app has settled. */
private const val START_MS = 1500L

/** How long a thing has to stay in its place before it is pointed at: not while a page slides, scrolls or loads. */
private const val STILL_MS = 700L

private val Scrim = Color.Black.copy(alpha = 0.66f)

/**
 * The first steps' hints, over the whole app: the screen dims but for a ring around the real
 * thing, which takes touches as always, and a card says what to do with it. A hint only comes up
 * when its thing is on the screen at rest, with no sheet, dialog, message, keyboard or other
 * window over it, and it goes for as long as that is not so. [dock] is the height of the bars at the bottom.
 */
@Composable
internal fun FirstStepsLayer(steps: FirstSteps, ui: Ui, state: PlayerState, queue: QueueView, dock: Dp) {
    LaunchedEffect(steps) {
        delay(START_MS)
        steps.read()
    }
    // The last one still fades out once they are over.
    var up by remember { mutableStateOf(false) }
    if (!steps.running && !up) return
    val density = LocalDensity.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    val focused = LocalWindowInfo.current.isWindowFocused
    val typing = WindowInsets.ime.getBottom(density) > 0
    val top = with(density) { (statusTop() + 56.dp).toPx() }
    val bars = with(density) { dock.toPx() }
    val explore = rememberTouchExploration()

    // Done, whether a hint was up for it or not. The two swipes are told by what is swiped.
    LaunchedEffect(state.mediaId, state.playWhenReady) { if (state.mediaId != null && state.playWhenReady) steps.did(Step.Play) }
    LaunchedEffect(ui.sheet, ui.over) { if (ui.sheet == Sheet.Menu || ui.over == Sheet.Menu) steps.did(Step.Hold) }
    LaunchedEffect(ui.lyricsOpen) { if (ui.lyricsOpen) steps.did(Step.Lyrics) }

    var shown by remember { mutableStateOf<Hint?>(null) }
    // Where a page's things can be seen, between its header and the bars; and the whole screen.
    val page = Rect(0f, top, size.width.toFloat(), size.height - bars)
    val screen = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
    // A message would lie over the card and its Skip.
    val clear = ui.sheet == Sheet.None && ui.over == Sheet.None && ui.toast == null && ui.fly == null && !ui.picking && focused && !typing && size != IntSize.Zero
    val next by rememberUpdatedState<() -> Hint?>({ if (clear) find(steps, ui, state, queue, page, screen, shown?.place) else null })
    LaunchedEffect(steps) {
        snapshotFlow { next() }.collectLatest { h ->
            val now = shown
            // The one that is up goes on, and its ring goes where its thing goes.
            if (h != null && now != null && h.step == now.step && h.place === now.place) return@collectLatest
            shown = null
            if (h == null) return@collectLatest
            delay(STILL_MS)
            shown = h
        }
    }

    val on = shown != null
    DisposableEffect(on) {
        steps.pointing = on
        onDispose { steps.pointing = false }
    }
    // What fades out is still drawn.
    var last by remember { mutableStateOf<Hint?>(null) }
    LaunchedEffect(shown) {
        val hint = shown ?: return@LaunchedEffect
        last = hint
        up = true
    }
    val motion = LocalMotion.current
    val dim by animateFloatAsState(if (on) 1f else 0f, motion.fadeTween(250, EaseOut), label = "stepsDim", finishedListener = { if (it == 0f) up = false })
    val card by animateFloatAsState(if (on) 1f else 0f, motion.fadeTween(if (on) 250 else 160, EaseOut), label = "stepsCard")
    val skip = {
        steps.skip()
        ui.toast(ui.string(R.string.steps_skipped))
    }
    BackHandler(enabled = on) { skip() }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        val hint = shown ?: last
        if (hint != null && dim > 0f) Ring(hint.place) { dim }
        if (hint != null && on) Blocks(hint.place)
        if (hint != null && card > 0f) {
            Beside(hint.place, Modifier.graphicsLayer { alpha = card }) {
                Card(hint, explore, onNext = { steps.did(hint.step) }, onSkip = skip)
            }
        }
    }
}

/**
 * The first step still to do whose thing can be pointed at now: on the [page] shown, or anywhere
 * on the [screen] for what is over the pages. The [current] thing is kept as long as it will do.
 */
private fun find(steps: FirstSteps, ui: Ui, state: PlayerState, queue: QueueView, page: Rect, screen: Rect, current: Place?): Hint? {
    val open = ui.nowPlayingOpen
    // Not while Now Playing is on its way up or down.
    val rest = if (open) 1f else 0f
    if (ui.np.value != rest) return null
    val loaded = state.mediaId != null
    val key = ui.nav.top.key
    return steps.left.firstNotNullOfOrNull { step ->
        val spots: List<Spot> = when (step) {
            Step.Play -> if (open || state.playWhenReady) emptyList() else listOf(Spot.PlayButton, Spot.Song, Spot.SongRow)
            Step.SwipePlayer -> if (open || !loaded || queue.next == null) emptyList() else listOf(Spot.MiniPlayer)
            Step.SwipeSong -> if (open || !loaded) emptyList() else listOf(Spot.SongRow)
            Step.Hold -> if (open || !loaded) emptyList() else listOf(Spot.Song, Spot.SongRow)
            Step.Lyrics -> if (!loaded || ui.lyricsOpen) emptyList() else listOf(if (open) Spot.LyricsButton else Spot.MiniPlayer)
        }
        val over = Spot.MiniPlayer in spots || Spot.LyricsButton in spots
        val places = steps.places.filter { it.spot in spots && (over || it.page == key) }
        val place = StepRules.choose(places, if (over) screen else page, current) { it.bounds }
        place?.let { Hint(step, StepRules.number(steps.left), it, it.bounds) }
    }
}

/** The hole for [place], in a layer of [width] by [height]. */
private fun Density.holeFor(place: Place, width: Float, height: Float): Rect =
    StepRules.hole(place.bounds, 8.dp.toPx(), 4.dp.toPx(), width, height)

/** The dimmed screen with the hole in it, and the ring around that: an accent line, and a wider one that goes out from it again and again. */
@Composable
private fun Ring(place: Place, dim: () -> Float) {
    val accent = Ytm.accent
    val round = 24.dp * Ytm.corners.panel
    val still = LocalMotion.current.still
    val pulse = if (still) null else rememberInfiniteTransition(label = "stepsPulse").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1800, easing = EaseOut), RepeatMode.Restart), label = "stepsPulse",
    )
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = dim() }.drawBehind {
            val hole = holeFor(place, size.width, size.height)
            val radius = minOf(round.toPx(), hole.height / 2f)
            val shade = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                addRoundRect(RoundRect(hole, CornerRadius(radius)))
            }
            drawPath(shade, Scrim)
            val p = pulse?.value ?: 0f
            line(hole, radius, 3.dp.toPx() + 14.dp.toPx() * p, 6.dp.toPx(), accent.copy(alpha = 0.28f * (1f - p)))
            line(hole, radius, 1.dp.toPx(), 2.dp.toPx(), accent)
        },
    )
}

/** A line of [width] around [hole], its middle [out] from the edge. */
private fun DrawScope.line(hole: Rect, radius: Float, out: Float, width: Float, color: Color) {
    val r = hole.inflate(out)
    drawRoundRect(color, r.topLeft, r.size, CornerRadius(radius + out), style = Stroke(width))
}

/** Takes the touches on the dimmed part, all around the hole: what is in it gets its own. */
@Composable
private fun Blocks(place: Place) {
    Layout({ repeat(4) { Box(Modifier.blockPointers()) } }, Modifier.fillMaxSize()) { parts, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val hole = holeFor(place, w.toFloat(), h.toFloat())
        val l = hole.left.toInt().coerceIn(0, w)
        val t = hole.top.toInt().coerceIn(0, h)
        val r = hole.right.toInt().coerceIn(l, w)
        val b = hole.bottom.toInt().coerceIn(t, h)
        val placed = listOf(
            parts[0].measure(Constraints.fixed(w, t)),
            parts[1].measure(Constraints.fixed(w, h - b)),
            parts[2].measure(Constraints.fixed(l, b - t)),
            parts[3].measure(Constraints.fixed(w - r, b - t)),
        )
        layout(w, h) {
            placed[0].place(0, 0)
            placed[1].place(0, b)
            placed[2].place(0, t)
            placed[3].place(r, t)
        }
    }
}

/** Puts [content], a card at most 380 wide, over or under the hole. */
@Composable
private fun Beside(place: Place, modifier: Modifier, content: @Composable () -> Unit) {
    val insets = WindowInsets.safeDrawing
    Layout(content, modifier.fillMaxSize()) { parts, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val width = minOf(w - 2 * 16.dp.roundToPx(), 380.dp.roundToPx()).coerceAtLeast(0)
        val card = parts.first().measure(Constraints(minWidth = width, maxWidth = width))
        val hole = holeFor(place, w.toFloat(), h.toFloat())
        val y = StepRules.cardTop(hole, card.height, insets.getTop(this) + 8.dp.roundToPx(), h - insets.getBottom(this) - 8.dp.roundToPx(), 20.dp.roundToPx())
        layout(w, h) { card.place((w - width) / 2, y) }
    }
}

/** What to do, and Skip. A screen reader has other gestures for most of it, so it gets a way on ([onNext]), too. */
@Composable
private fun Card(hint: Hint, explore: Boolean, onNext: () -> Unit, onSkip: () -> Unit) {
    val shape = Ytm.corners.panel(22)
    val style = LocalSpec.current.style
    // Over the open player, which this glass can't show, it is solid.
    val under = LocalGlass.current.takeIf { hint.place.spot != Spot.LyricsButton }
    val face = if (style == LookStyle.Glass) {
        Modifier.glass(shape, GlassKind.Sheet, source = under)
    } else {
        Modifier.dropShadow(shape, Shadow(radius = 34.dp, spread = (-10).dp, color = Ytm.shadow(0.6f), offset = DpOffset(0.dp, 14.dp)))
            .clip(shape).background(if (style == LookStyle.Material) Ytm.surface else Ytm.menu)
    }
    Box(Modifier.fillMaxWidth().then(face).blockPointers()) { SheetGround { Words(hint, explore, onNext, onSkip) } }
}

@Composable
private fun Words(hint: Hint, explore: Boolean, onNext: () -> Unit, onSkip: () -> Unit) {
    // As wide as the card, or Skip would stand at the end of short words.
    Box(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(stringResource(R.string.step_of, hint.number, Step.entries.size), color = Ytm.dim, style = tight(12.5.sp, FontWeight.SemiBold))
            Text(stringResource(hint.step.title), color = Ytm.text, style = tight(17.sp, FontWeight.ExtraBold, (-0.02).em), modifier = Modifier.padding(vertical = 2.dp))
            // Skip is beside its last line.
            val words = if (hint.place.spot == Spot.LyricsButton) R.string.step_lyrics_words_open else hint.step.words
            Text(stringResource(words), color = Ytm.dim, fontSize = 14.sp, lineHeight = 1.4.em, modifier = Modifier.padding(end = if (explore) 130.dp else 60.dp))
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 10.dp)) {
            if (explore) CardButton(R.string.step_next, onNext)
            CardButton(R.string.steps_skip, onSkip)
        }
    }
}

/** A word to tap, 36 tall. */
@Composable
private fun CardButton(label: Int, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 36.dp).minTouchTarget().clip(Ytm.corners.button(18)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(label), color = Ytm.accentText, style = tight(14.sp, FontWeight.Bold))
    }
}
