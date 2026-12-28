package io.github.grapedjuice.ytmrs.ui.home

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow as TextShadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kyant.backdrop.Backdrop
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.BusyRing
import io.github.grapedjuice.ytmrs.ui.CoverPx
import io.github.grapedjuice.ytmrs.ui.EqBars
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalPageSeen
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.PlayPauseGlyph
import io.github.grapedjuice.ytmrs.ui.PressScale
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.ShadowBlur
import io.github.grapedjuice.ytmrs.ui.Sheet
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.coverPx
import io.github.grapedjuice.ytmrs.ui.dropShadow
import io.github.grapedjuice.ytmrs.ui.glass.coverGlass
import io.github.grapedjuice.ytmrs.ui.glass.glassSource
import io.github.grapedjuice.ytmrs.ui.glass.rememberGlassLayer
import io.github.grapedjuice.ytmrs.ui.material.playShape
import io.github.grapedjuice.ytmrs.ui.np.formatTime
import io.github.grapedjuice.ytmrs.ui.openCard
import io.github.grapedjuice.ytmrs.ui.playCard
import io.github.grapedjuice.ytmrs.ui.rememberTouchExploration
import io.github.grapedjuice.ytmrs.ui.steps.LocalFirstSteps
import io.github.grapedjuice.ytmrs.ui.steps.Spot
import io.github.grapedjuice.ytmrs.ui.steps.stepSpot
import io.github.grapedjuice.ytmrs.ui.tight
import io.github.grapedjuice.ytmrs.ui.tokenBackground
import io.github.grapedjuice.ytmrs.ui.windowWidth
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The big cards at the top: the song that is loaded, where it was left off, then a few picks from the feed ([HeroPicks]). */
internal val heroSection = HomeSection { feed ->
    val layout = feed.layout ?: return@HomeSection
    val picks = layout.hero
    if (feed.state.mediaId == null && picks.isEmpty()) return@HomeSection
    val m = feed.next()
    val head = feed.heading(m)
    // The dots leave the room under them themselves.
    feed.gap = 0.dp
    item(key = "title/$HERO_KEY", contentType = "title") { HeroTitle(head, feed.arrange) { title -> feed.ui.go(Route.Cards(title, layout.picked)) } }
    item(key = HERO_KEY) { Box(m) { Hero(picks, feed.which, feed.state, feed.ui, feed.list, feed.cardMenu) } }
}

private const val HERO_KEY = "hero"
private const val CONTINUE_KEY = "continue"
internal val HERO_HEIGHT = 284.dp

/** Under the cards: 10, the dots' 6, then 10 to the next heading, which has the other 8 over its words. */
internal val DOTS_ROOM = 26.dp

/** The design's 318, or less on a narrow screen so that the next card always peeks in. */
@Composable
internal fun heroWidth(): Dp = (windowWidth() - 72.dp).coerceIn(240.dp, 318.dp)

/** "Quick pick", and the part of the day beside it. [onOpen] gets the heading's words. */
@Composable
private fun HeroTitle(modifier: Modifier, onArrange: () -> Unit, onOpen: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    var part by remember { mutableStateOf(PartOfDay.now()) }
    // Looked at again each time the app comes back into view.
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { part = PartOfDay.now() } }
    val title = stringResource(R.string.quick_pick)
    HomeHeading(title, modifier, onArrange, size = 22.sp, side = stringResource(part.words)) { onOpen(title) }
}

/** A finger on the cards: they stay still under it, and for good once it has [touched] them. */
private class HeroTouch(touched: MutableState<Boolean>) {
    var held by mutableStateOf(false)
        private set

    /** They were swiped, tapped or held: from then on the listener is choosing. Scrolling the page past them doesn't count. */
    var ever by touched
        private set

    /** Sees touches before the cards do, and leaves them to the cards. */
    suspend fun watch(scope: PointerInputScope) = scope.awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        held = true
        // Which way the finger went first: along the cards, or down the page.
        var along: Boolean? = null
        try {
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val way = e.changes.firstOrNull { it.id == down.id }?.let { it.position - down.position }
                if (along == null && way != null && maxOf(abs(way.x), abs(way.y)) > viewConfiguration.touchSlop) along = abs(way.x) >= abs(way.y)
            } while (e.changes.any { it.pressed })
        } finally {
            if (along != false) ever = true
            held = false
        }
    }
}

/**
 * One card at a time, the next one peeking in, with a dot for each. [which] names the feed: another
 * one starts at its first card.
 */
@Composable
private fun Hero(picks: List<HeroPick>, which: Any?, state: PlayerState, ui: Ui, list: LazyListState, onLongPress: (Card) -> Unit) {
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val live = state.mediaId != null
    val shown = remember(picks, state.mediaId, state.listedId) { HeroPicks.beside(picks, state.mediaId, state.listedId) }
    val lead = if (live) 1 else 0
    val count = lead + shown.size
    val pager = key(which) { rememberPagerState { count } }
    // Kept while the cards are scrolled away, so that they don't start over; another feed's do.
    val touched = key(which) { rememberSaveable { mutableStateOf(false) } }
    val touch = remember(touched) { HeroTouch(touched) }
    val bound = remember { mutableIntStateOf(-1) }
    // The loaded song's card comes in before the others (the queue is put back a moment after the
    // app starts): it is the one shown, unless the listener is looking at another.
    var wasLive by remember { mutableStateOf(live) }
    LaunchedEffect(live) {
        if (live && !wasLive && !touch.ever && !touch.held) pager.scrollToPage(0)
        wasLive = live
    }
    val width = heroWidth()
    val window = windowWidth()
    // On a wide screen several cards fit: room after the last one, so that it too can be the first.
    val end = if (window < width * 1.5f) 16.dp else window - width - 16.dp
    AutoTurn(pager, count, touch, bound, list, ui)
    Box(Modifier.fillMaxWidth().pointerInput(touch) { touch.watch(this) }) {
        HorizontalPager(
            state = pager,
            pageSize = PageSize.Fixed(width),
            contentPadding = PaddingValues(start = 16.dp, end = end, bottom = if (count > 1) DOTS_ROOM else 16.dp),
            pageSpacing = 12.dp,
            key = { i -> if (i < lead) CONTINUE_KEY else shown.getOrNull(i - lead)?.key ?: "none $i" },
        ) { i ->
            if (i < lead) {
                ContinueCard(state, ui, width)
            } else {
                val pick = shown.getOrNull(i - lead) ?: return@HorizontalPager
                val card = pick.card
                val song = card.target is Target.Song
                // A song that starts becomes the first card: go there with it.
                val toFirst = { scope.launch { if (motion.still) pager.scrollToPage(0) else pager.animateScrollToPage(0) } }
                HeroCard(
                    card.title, card.detail, card.thumbs, width, playing = false, busy = ui.cardBusy == card.target,
                    tag = { Tag(reasonWords(pick.reason)) },
                    onLongPress = { onLongPress(card) },
                    onPlay = { ui.playCard(card); if (song) toFirst() },
                    onOpen = { openCard(card, ui, null); if (song) toFirst() },
                )
            }
        }
        if (count > 1) Dots(pager, bound, count, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
    }
}

@Composable
private fun reasonWords(reason: HeroReason): String = when (reason) {
    HeroReason.QuickPick -> stringResource(R.string.quick_pick)
    HeroReason.ForYou -> stringResource(R.string.picked_for_you)
    is HeroReason.From -> reason.title
}

/** The loaded song, where the listener left off. A tap opens Now Playing. */
@Composable
private fun ContinueCard(state: PlayerState, ui: Ui, width: Dp) {
    val art = state.artworkUri
    val thumbs = remember(art) { listOfNotNull(art?.let { Thumb(it, 1200, 1200) }) }
    HeroCard(
        state.title.orEmpty(), state.artist.orEmpty(), thumbs, width, playing = state.playWhenReady, busy = false,
        tag = { ContinueTag(state, ui) },
        onLongPress = { ui.player.queue.value.current?.let { ui.openMenu(it.item.toTrack()) } },
        onPlay = ui.player::togglePlayPause,
        onOpen = { ui.openNowPlaying() },
    )
}

/**
 * "Continue", and the time left in the song. The place in the song is read here, once a second,
 * while it plays and Home is in view: nothing else on the page follows it.
 */
@Composable
private fun ContinueTag(state: PlayerState, ui: Ui) {
    val owner = LocalLifecycleOwner.current
    val covered = ui.nowPlayingOpen || !LocalPageSeen.current()
    var left by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(owner, covered, state.mediaId, state.playWhenReady, state.durationMs, state.jumps) {
        if (covered) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val at = ui.player.positionMs().coerceAtLeast(0L)
                left = if (state.durationMs > 0) formatTime((state.durationMs - at).coerceAtLeast(0L)) else null
                if (!state.playWhenReady) break
                delay(1000L - at % 1000L + 20L)
            }
        }
    }
    val words = left?.let { stringResource(R.string.continue_left, it) } ?: stringResource(R.string.continue_listening)
    Tag(words) { EqBars(state.isPlaying && !covered, Color.White) }
}

/** Why the card is here: a dark pill over its title, with [mark] before the words. */
@Composable
private fun Tag(words: String, mark: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.heightIn(min = 30.dp).background(Color.Black.copy(alpha = 0.46f), Ytm.corners.button(15)).padding(start = if (mark == null) 12.dp else 10.dp, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        mark?.invoke()
        // Figures of one width, so the pill doesn't twitch as the seconds go by.
        Text(words, color = Color.White, style = tight(12.sp, FontWeight.Bold).copy(fontFeatureSettings = "tnum"), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The shade behind a big card's words: the cover is clear down to 42%, then it eases in to 68% black at the
 * bottom. The ease (smoothstep, in 12 steps) starts flat, so no edge shows where it begins. Even on a white
 * cover the title has 3 to 1 and the line under it 4.5 to 1.
 */
private val HeroShade: Brush = run {
    val start = 0.42f
    val steps = 12
    val stops = Array(steps + 1) { i ->
        val t = i / steps.toFloat()
        (start + (1f - start) * t) to Color.Black.copy(alpha = 0.68f * t * t * (3f - 2f * t))
    }
    Brush.verticalGradient(*stops)
}

/** The room around a [CoverText] for its shadow. */
private val COVER_TEXT_ROOM = ShadowBlur.room(12f).dp

/**
 * Words on a cover, with a soft dark shadow that no edge ends. They are painted here because a Text cuts
 * everything off at its own edges once its words are cut short, the shadow too.
 *
 * They are kept as a picture, with room for the shadow around it: while the page or the cards move, only that
 * is drawn, and the blur isn't made again in every frame.
 */
@Composable
private fun CoverText(words: String, color: Color, style: TextStyle, maxLines: Int, modifier: Modifier) {
    var laid by remember { mutableStateOf<TextLayoutResult?>(null) }
    val shadow = with(LocalDensity.current) { TextShadow(Color.Black.copy(alpha = 0.35f), Offset.Zero, 12.dp.toPx()) }
    Text(
        words, color = color, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis, onTextLayout = { laid = it },
        modifier = modifier
            .layout { measurable, constraints ->
                // The picture is larger than its place on the card by that room, on every side.
                val room = COVER_TEXT_ROOM.roundToPx()
                val p = measurable.measure(constraints.offset(2 * room, 2 * room))
                layout(p.width - 2 * room, p.height - 2 * room) { p.place(-room, -room) }
            }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .padding(COVER_TEXT_ROOM)
            .drawWithContent { laid?.multiParagraph?.paint(drawContext.canvas, color, shadow) },
    )
}

@Composable
private fun HeroCard(
    title: String, line: String, thumbs: List<Thumb>, width: Dp, playing: Boolean, busy: Boolean,
    tag: @Composable () -> Unit, onLongPress: () -> Unit, onPlay: () -> Unit, onOpen: () -> Unit,
) {
    val shape = Ytm.corners.card(28)
    Box(
        Modifier.size(width, HERO_HEIGHT)
            .clip(shape)
            .combinedClickable(onLongClickLabel = stringResource(R.string.more_options), onLongClick = onLongPress, onClick = onOpen),
    ) {
        // Kept for the glass of the button over it, in the look that has glass.
        val kept = rememberGlassLayer()
        Box(Modifier.fillMaxSize().glassSource(kept)) {
            CoverPx(thumbs, coverPx(width), Modifier.fillMaxSize(), shape, trimEdges = true)
            Box(Modifier.fillMaxSize().background(HeroShade))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 80.dp, bottom = 18.dp)) {
            tag()
            val big = LocalTextStyle.current.merge(fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.035).em, lineHeight = 1.02.em)
            CoverText(title, Color.White, big, maxLines = 2, Modifier.padding(top = 10.dp))
            if (line.isNotEmpty()) CoverText(line, Color.White.copy(alpha = 0.86f), tight(14.sp, FontWeight.Medium), maxLines = 1, Modifier.padding(top = 5.dp))
        }
        HeroPlay(title, playing, busy, kept, Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp), onPlay)
    }
}

/** The Play on a big card, 48 across: round, or as Material's, or glass over the [cover]. */
@Composable
private fun HeroPlay(title: String, playing: Boolean, busy: Boolean, cover: Backdrop?, modifier: Modifier, onPlay: () -> Unit) {
    val label = stringResource(if (playing) R.string.pause_name else R.string.play_name, title)
    val press = remember { MutableInteractionSource() }
    val theme = Ytm.theme
    val style = LocalSpec.current.style
    val drawn = when (style) {
        LookStyle.Aeri -> Modifier.indication(press, PressScale)
            .dropShadow(CircleShape, Shadow(radius = 22.dp, spread = (-8).dp, color = Ytm.shadow(0.55f), offset = DpOffset(0.dp, 10.dp)))
            .clip(CircleShape).tokenBackground(theme) { it.accent }
        LookStyle.Material -> Modifier.clip(playShape(playing)).tokenBackground(theme) { it.accent }.indication(press, LocalIndication.current)
        LookStyle.Glass -> Modifier.coverGlass(cover, press)
    }
    val ink = if (style == LookStyle.Glass) Color.White else Ytm.onAccent
    Box(
        modifier.stepSpot(Spot.PlayButton, here = !playing).size(48.dp).then(drawn)
            .clickable(press, indication = null, enabled = !busy, onClickLabel = label, role = Role.Button, onClick = onPlay)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        // While an album's or a mix's songs load, a small spinner in its place.
        if (busy) BusyRing(ink, 20.dp, 2.dp) else PlayPauseGlyph(playing, ink, 22.dp, solid = true)
    }
}

/** A dot for each card. The long one is for the card shown, or the one the cards are on their way to ([bound] while they slide back). */
@Composable
private fun Dots(pager: PagerState, bound: MutableIntState, count: Int, modifier: Modifier) {
    val motion = LocalMotion.current
    val shown = if (bound.intValue >= 0) bound.intValue else pager.targetPage
    val theme = Ytm.theme
    val rest = Ytm.ov2
    Row(modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(count) { i ->
            val on = animateFloatAsState(if (shown == i) 1f else 0f, motion.moveTween(300), label = "dot")
            // How far it is on is read as it is laid out and drawn, so the dots aren't composed again in every frame of a slide.
            Box(
                Modifier.layout { measurable, _ ->
                    val p = measurable.measure(Constraints.fixed((6.dp + 16.dp * on.value).roundToPx(), 6.dp.roundToPx()))
                    layout(p.width, p.height) { p.place(0, 0) }
                }.drawBehind { drawRoundRect(lerp(rest, theme.color { it.accent }, on.value), cornerRadius = CornerRadius(size.height / 2)) },
            )
        }
    }
}

/** How often the cards slide on to the next, and how. */
private const val TURN_MS = 5500L
private const val SLIDE_MS = 1150
private val SlideEase = CubicBezierEasing(0.32f, 0f, 0.15f, 1f)

/** How long after a finger leaves the cards are looked at: a swipe has started gliding by then. */
private const val LET_GO_MS = 400L

/** What the cards may do by themselves: nothing under a finger, or wait, or go on. */
private enum class Turn { Held, Wait, Go }

/**
 * The cards going by on their own, slowly, until they are touched; after the last one comes the
 * first. Only while Home is what is being looked at: not while the page scrolls or the cards are
 * scrolled away, under Now Playing, a sheet or another page, or with the app in the background.
 * Never with Reduce motion or a screen reader on, nor while one of the first steps' hints is up.
 */
@Composable
private fun AutoTurn(pager: PagerState, count: Int, touch: HeroTouch, bound: MutableIntState, list: LazyListState, ui: Ui) {
    val motion by rememberUpdatedState(LocalMotion.current)
    val owner = LocalLifecycleOwner.current
    val explore = rememberTouchExploration()
    val off = LocalMotion.current.still || explore || count < 2 || LocalFirstSteps.current?.pointing == true
    LaunchedEffect(pager, touch, bound, list, ui, owner, off) {
        if (off) return@LaunchedEffect
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { if (touch.held) Turn.Held else if (!touch.ever && looking(list, ui)) Turn.Go else Turn.Wait }.collectLatest { turn ->
                if (turn == Turn.Held) return@collectLatest
                delay(LET_GO_MS)
                snapshotFlow { pager.isScrollInProgress }.first { !it }
                // A slide cut short, or stopped by a finger that then left: the nearer card settles in.
                if (pager.currentPageOffsetFraction != 0f) pager.animateScrollToPage(pager.currentPage)
                if (turn != Turn.Go) return@collectLatest
                var wait = TURN_MS
                while (true) {
                    delay(wait)
                    val slide = motion.move(SLIDE_MS)
                    val next = pager.currentPage + 1
                    if (next < pager.pageCount) pager.animateScrollToPage(next, animationSpec = tween(slide, easing = SlideEase)) else pager.slideBack(slide, bound)
                    // From one slide's start to the next one's.
                    wait = (TURN_MS - slide).coerceAtLeast(TURN_MS / 2)
                }
            }
        }
    }
}

/** Back to the first card, past all the others: the pager's own way there leaves some of them out. Its dot, in [bound], is lit from the start. */
private suspend fun PagerState.slideBack(ms: Int, bound: MutableIntState) {
    val step = layoutInfo.pageSize + layoutInfo.pageSpacing
    bound.intValue = 0
    try {
        animateScrollBy(-(currentPage + currentPageOffsetFraction) * step, tween(ms, easing = SlideEase))
    } finally {
        bound.intValue = -1
    }
}

/** Home is on screen with nothing over it, at rest, with most of the big cards in view. */
private fun looking(list: LazyListState, ui: Ui): Boolean {
    if (ui.np.value > 0.01f || ui.sheet != Sheet.None || list.isScrollInProgress) return false
    if (ui.nav.tab != Tab.Home || ui.nav.top.route !is Route.Root) return false
    val at = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == HERO_KEY } ?: return false
    return at.offset >= -at.size / 3 && at.offset + at.size * 2 / 3 <= list.layoutInfo.viewportEndOffset
}
