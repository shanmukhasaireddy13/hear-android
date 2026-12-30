package io.github.grapedjuice.ytmrs.ui

import androidx.lifecycle.compose.currentStateAsState
import androidx.activity.BackEventCompat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.min
import io.github.grapedjuice.ytmrs.ui.glass.GlassBehind
import io.github.grapedjuice.ytmrs.ui.glass.GlassOver
import io.github.grapedjuice.ytmrs.ui.glass.GlassPage
import io.github.grapedjuice.ytmrs.ui.glass.LocalGlass
import io.github.grapedjuice.ytmrs.ui.glass.LocalGlassBehind
import io.github.grapedjuice.ytmrs.ui.glass.backgroundOver
import io.github.grapedjuice.ytmrs.ui.glass.dockVeil
import io.github.grapedjuice.ytmrs.ui.glass.glassSource
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.pickVeil
import io.github.grapedjuice.ytmrs.ui.glass.rememberGlassLayers
import io.github.grapedjuice.ytmrs.ui.np.PlacedWhile
import io.github.grapedjuice.ytmrs.ui.np.PlayerGeometry
import io.github.grapedjuice.ytmrs.ui.np.PlayerSheet
import io.github.grapedjuice.ytmrs.ui.np.wordsAlpha
import io.github.grapedjuice.ytmrs.ui.steps.FirstStepsLayer
import io.github.grapedjuice.ytmrs.ui.steps.LocalFirstSteps
import io.github.grapedjuice.ytmrs.ui.steps.LocalStepsPage
import io.github.grapedjuice.ytmrs.ui.steps.Spot
import io.github.grapedjuice.ytmrs.ui.steps.stepSpot

enum class Tab { Home, Search, Library }

/** How tall the floating dock (mini player, nav pill and the gaps and inset under them) is, as measured. */
private val LocalDockHeight = compositionLocalOf { 0.dp }

/** How far the mini player drops when the nav hides for a scroll down: the nav and the gap above it. */
val DOCK_DROP = 64.dp

/** How far the nav goes down when it hides, off the bottom of the screen. */
private val NAV_DROP = 110.dp

/** How far Now Playing gives way to a back gesture before it is let go: enough to be seen as one shape that will shrink. */
private const val BACK_GIVES = 0.12f

/** How far above the dock the page starts fading out behind it. */
internal val DOCK_FADE = 28.dp

/** How far a scroll down goes before the nav hides, and a scroll up before it comes back. */
private val HIDE_AFTER = 24.dp
private val SHOW_AFTER = 8.dp

/** The room the floating dock takes at the bottom, for lists to scroll past: the last item ends clear above it. */
@Composable
fun dockPadding(): PaddingValues = PaddingValues(bottom = LocalDockHeight.current + 16.dp)

/** The floating dock's measured height. */
@Composable
fun dockHeight(): Dp = LocalDockHeight.current

/**
 * Makes the whole node a touch target, so a touch anywhere on it (gaps included) never
 * reaches what is drawn under it: only the topmost thing hit gets a touch. It consumes
 * nothing, so the gestures inside it (taps, drags, a list's scrolling) work as usual;
 * consuming here would cancel them, as they check for that.
 */
fun Modifier.blockPointers(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent()
    }
}

/**
 * The tokens for a cover, worked out from a small copy of it: the untinted ones for a gray
 * cover or none. For a page with a cover of its own, [app] is what the rest of the app has: the
 * page looks like that until its cover's colors are known, and keeps its background after.
 */
@Composable
fun rememberCoverTokens(artwork: Any?, app: Tokens? = null): Tokens {
    val (colors, known) = rememberCoverColors(artwork)
    if (app != null && !known) return app
    val spec = LocalSpec.current
    return remember(colors, spec, app) { Palette.tokens(colors, spec).let { if (app == null) it else Palette.onPage(it, app, spec) } }
}

/** A cover's colors (null for none), and whether they are this cover's yet. With covers hidden none is fetched, and there are none. */
@Composable
internal fun rememberCoverColors(cover: Any?): Pair<CoverColors?, Boolean> {
    val artwork = if (LocalHideCovers.current) null else cover
    val context = LocalContext.current
    // A cover worked out before has its colors in the first frame.
    val first = remember { artwork?.let { coverColors[it] } }
    var colors by remember { mutableStateOf(first) }
    var known by remember { mutableStateOf<Any?>(if (first != null) artwork else Unit) }
    val returns = remember { io.github.grapedjuice.ytmrs.player.YtmServices.get(context).networkReturns }
    LaunchedEffect(artwork) {
        if (artwork == null) {
            colors = null
            known = null
            return@LaunchedEffect
        }
        coverColors[artwork]?.let {
            colors = it
            known = artwork
            return@LaunchedEffect
        }
        val request = ImageRequest.Builder(context).data(artwork).size(48).allowHardware(false).build()
        var result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
        if (result == null) {
            // Offline: the cover's colors come once the network is back.
            known = artwork
            val at = returns.value
            returns.first { it > at }
            result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
        }
        // A cover that does not load keeps the colors there were.
        if (result != null) {
            colors = withContext(Dispatchers.Default) {
                val bitmap = result.image.toBitmap()
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                Palette.fromPixels(pixels)
            }?.also { coverColors[artwork] = it }
        }
        known = artwork
    }
    return colors to (known == artwork)
}

@Composable
fun AppScreen(model: AppModel, player: PlayerController) {
    val context = LocalContext.current
    val state by player.state.collectAsState()
    var showGetStarted by remember { mutableStateOf(!GetStartedPrefs.hasSeen(context)) }
    var showUpdateOverlay by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        AppLook(model, state) { AppContent(model, player, state) }
        GetStartedOverlay(
            visible = showGetStarted,
            onContinue = {
                GetStartedPrefs.markSeen(context)
                showGetStarted = false
            },
            onImportSpotify = {
                GetStartedPrefs.markSeen(context)
                showGetStarted = false
                model.nav.push(Route.Import)
            },
        )
        UpdateOverlayHost(
            model = model,
            isPlaying = state.playWhenReady,
            blocked = showGetStarted,
            onVisibilityChanged = { showUpdateOverlay = it },
        )
        SharePromptHost(
            model = model,
            mediaId = state.mediaId,
            isPlaying = state.isPlaying,
            blocked = showGetStarted || showUpdateOverlay,
        )
    }
}

/** What every screen of the app is drawn with: the playing cover's colors, the motion and touch settings, and what is hidden. */
@Composable
internal fun AppLook(model: AppModel, state: PlayerState, content: @Composable () -> Unit) {
    val motion by model.motionPrefs.motion.collectAsState()
    CompositionLocalProvider(
        LocalMotion provides motion, LocalContentFilter provides rememberContentFilter(model), LocalListedId provides state.listedId,
    ) {
        WithLook(model.look) {
            // Until the player gives a cover, the colors are those of the one that played last.
            val hidden = LocalHideCovers.current
            var tintArt by remember { mutableStateOf(startCover(state.artworkUri, model.look.lastCover?.cover, hidden)) }
            var given by remember { mutableStateOf(false) }
            // The colors follow a new cover at the track change's +360 ms step (or when they are worked out, if later).
            LaunchedEffect(state.artworkUri) {
                if (state.artworkUri != null) given = true
                if (!given) return@LaunchedEffect
                if (tintArt != null) delay(motion.fade(360).toLong())
                tintArt = state.artworkUri
            }
            val (colors, known) = rememberCoverColors(tintArt)
            val spec = LocalSpec.current
            LaunchedEffect(tintArt, colors, known) {
                val art = tintArt ?: return@LaunchedEffect
                coverColors[art]?.let { model.look.keepCover(LastCover(art, it)) }
            }
            // The still cover whose colors have come all the way in: a moving one's wait for that, as a fade that
            // begins in the middle of another one jumps.
            var settled by remember { mutableStateOf(tintArt) }
            LaunchedEffect(tintArt) {
                if (settled == tintArt) return@LaunchedEffect
                if (settled != null) delay(motion.fade(1100) + 150L)
                settled = tintArt
            }
            // While the cover moves, its first frame has the say, but not over one accent for every cover or the wallpaper's colors.
            val frame = ClipColors.frame?.takeIf {
                it.clip.artwork == tintArt && it.clip.artwork == settled && !hidden && spec.accent == null && spec.wallpaper == null
            }
            val shown = if (frame != null) frame.colors else colors
            WithCoverArt(frame ?: tintArt) { YtmTheme(remember(shown, spec) { Palette.tokens(shown, spec) }, content) }
        }
    }
}

/** The overlays of one screen of the app, and what they act on. */
@Composable
internal fun rememberUi(model: AppModel, player: PlayerController): Ui {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val motion = rememberUpdatedState(LocalMotion.current)
    return remember { Ui(context, player, model.library, model.nav, model.lyrics, model.services.offline, scope, model::playlistTracks, model::allPlaylistTracks, model.pages, model.lookup, model.editor) { motion.value } }
}

@Composable
private fun AppContent(model: AppModel, player: PlayerController, state: PlayerState) {
    val nav = model.nav
    val tab = nav.tab
    val queue by player.queue.collectAsState()
    val homeList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val libraryList = rememberLazyListState()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val motion = rememberUpdatedState(LocalMotion.current)
    val ui = rememberUi(model, player)
    var dockHeight by remember { mutableStateOf(0.dp) }
    val theme = Ytm.theme
    PageBarIcons(ui)

    AppEffects(model, player, ui)

    // Back closes the topmost thing first: a sheet (its own handler), Lyrics, Now Playing, then a
    // page or tab (PageHost's). Only one of them is on at a time, so their order never matters.
    val noSheet = ui.sheet == Sheet.None
    // Lyrics sit over Now Playing: Back closes them first, back to the player.
    // The back gesture scrubs their close (they fade and the cover starts home), up to 40%; let
    // go, they close the rest of the way, or come back if it is called off. Over the player it gives
    // way a little, down toward the bar it will be.
    val lyrSwipe = remember { BackSwipe() }
    val screenWidth = LocalWindowInfo.current.containerSize.width.toFloat().coerceAtLeast(1f)
    BackHandling(
        enabled = ui.nowPlayingOpen && noSheet,
        object : BackEvents {
            override fun started(e: BackEventCompat) = lyrSwipe.begin(e.touchX, e.swipeEdge)

            override fun moved(e: BackEventCompat) {
                if (!ui.lyricsOpen) {
                    if (e.progress.isFinite() && !ui.np.isRunning && !motion.value.still) ui.np.follow(1f - BACK_GIVES * e.progress.coerceIn(0f, 1f))
                    return
                }
                val finger = lyrSwipe.move(
                    e.touchX, e.progress, e.swipeEdge, System.nanoTime(), screenWidth, page = 0f, fling = 0f, busy = false, coasts = false,
                )
                val open = lyricsOpenness(e.progress, finger) ?: return
                scope.launch { ui.lyr.snapTo(open) }
            }

            override fun finished() = if (ui.lyricsOpen) ui.closeLyrics() else ui.closeNowPlaying()

            override fun cancelled() {
                if (ui.lyricsOpen && ui.lyr.value < 1f) scope.launch { ui.lyr.animateTo(1f, motion.value.spring(300f, 0.92f, 0.001f)) }
                if (ui.nowPlayingOpen && ui.np.value < 1f && !ui.np.isRunning) ui.letGoNowPlaying(open = true, speed = 0f)
            }
        },
    )

    // The nav hides on a scroll down and comes back on a scroll up, at the top of a list, and on
    // any page or tab change. Not over Now Playing or a sheet, with the keyboard up, while a song
    // flies to the mini player, or with TalkBack on (it could not reach a hidden nav).
    var dockHidden by remember { mutableStateOf(false) }
    val touchExplore = rememberTouchExploration()
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val ime = WindowInsets.isImeVisible
    val canHide = !ui.nowPlayingOpen && ui.sheet == Sheet.None && !ime && ui.fly == null && !touchExplore
    LaunchedEffect(canHide) { if (!canHide) dockHidden = false }
    LaunchedEffect(nav.tab, nav.top.key) { dockHidden = false }
    val hideDock = dockHidden && canHide
    LaunchedEffect(hideDock) {
        val m = motion.value
        ui.dockHide.animateTo(if (hideDock) 1f else 0f, if (m.still) m.fadeTween(150, ColorEase) else m.moveTween(300, Settle))
    }
    val hideScroll = remember(density) {
        val down = with(density) { HIDE_AFTER.toPx() }
        val up = with(density) { SHOW_AFTER.toPx() }
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            // Travel in one direction so far: positive down the list, negative up.
            var run = 0f

            override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                val dy = -consumed.y
                if (dy > 0f) {
                    run = run.coerceAtLeast(0f) + dy
                    if (run > down) dockHidden = true
                } else if (dy < 0f) {
                    run = run.coerceAtMost(0f) + dy
                    if (-run > up) dockHidden = false
                }
                // Pulled down past the top of the list.
                if (available.y > 0f) dockHidden = false
                return Offset.Zero
            }
        }
    }

    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // What the Liquid Glass look's bars and sheets show of the screen; null in the other two.
    val glass = rememberGlassLayers()
    CompositionLocalProvider(
        LocalUi provides ui, LocalFirstSteps provides model.firstSteps, LocalGlass provides glass?.underDock, LocalGlassBehind provides glass?.behind,
    ) {
        // Everything but the sheets and the toast, which lie over it.
        Box(Modifier.fillMaxSize().glassSource(glass?.all)) {
            GlassBehind(glass) { Behind(ui, theme, state.playWhenReady) }
            // While Now Playing covers them, the pages and the dock are hidden from screen readers too.
            val covered = Modifier.then(if (ui.nowPlayingOpen) Modifier.clearAndSetSemantics {} else Modifier)
            val isOnline by model.services.online.collectAsState()
            var stripOccupyingTop by remember { mutableStateOf(!isOnline) }
            CompositionLocalProvider(LocalDockHeight provides dockHeight) {
                Column(Modifier.fillMaxSize().then(covered)) {
                    OfflinePullBanner(
                        offline = !isOnline,
                        isPlaying = state.isPlaying,
                        onOccupyingTopChanged = { stripOccupyingTop = it },
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .then(if (stripOccupyingTop) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)
                            .nestedScroll(hideScroll)
                            .glassSource(glass?.pages)
                    ) {
                        // At a tab's first page: Back goes from one kind of result to all of them, then clears the search, then goes to Home.
                        val rootBack: () -> Unit = {
                            val searched = model.searched.value
                            when {
                                nav.tab != Tab.Search || searched == null -> nav.select(Tab.Home)
                                backToAll(model.searchField.text.toString(), searched, model.searchTabs.shown.value.scope, model.filter.value) -> {
                                    model.setFilter(SearchFilter.All)
                                    searchList.requestScrollToItem(0)
                                }
                                else -> model.clearResults()
                            }
                        }
                        PageHost(nav, ui, rootBack) { e ->
                            CompositionLocalProvider(LocalStepsPage provides e.key) {
                                GlassPage {
                                    Box(Modifier.fillMaxSize()) {
                                        PageContent(e, model, player, state, homeList, searchList, libraryList)
                                        if (!e.route.fadesItself) DockFade()
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // The status bar's wash, once the page scrolls under it.
            val list = when {
                nav.top.route !is Route.Root -> null
                tab == Tab.Home -> homeList
                // Under glass Search has its own, which goes under its field.
                tab == Tab.Search -> if (isGlass()) null else searchList
                tab == Tab.Library -> libraryList
                else -> null
            }
            StatusWash(list, theme)
            // While songs are being picked the page has its own bar here ([PickBar]): the dock goes down off the screen.
            val away = animateFloatAsState(if (ui.picking) 1f else 0f, LocalMotion.current.moveTween(260), label = "dockAway")
            // Where the mini player and Now Playing are, and all between: the player is one shape over the dock.
            val geo = remember(ui) {
                PlayerGeometry({ ui.np.value }, dropped = { if (motion.value.still) 0f else ui.dockHide.value }, away = { away.value })
            }
            SideEffect {
                with(density) {
                    geo.dropBy = DOCK_DROP.toPx()
                    geo.awayBy = (DOCK_DROP + navInset + 24.dp).toPx()
                }
            }
            val barHeight by remember(geo) { derivedStateOf { geo.bar.height } }
            // The dock: the mini player's bar and the nav. Shown, all of it takes touches, the gap between
            // them too. Hidden, only the mini player (dropped into the nav's place) does: the band
            // it left and the nav's old place pass taps to the page. Now Playing covers it and uncovers
            // it again, and changes nothing about it.
            val navGone by remember { derivedStateOf { ui.dockHide.value > 0.999f } }
            Column(
                // Never wider than 480 (it stays a pill in landscape and on tablets).
                Modifier.align(Alignment.BottomCenter).widthIn(max = 504.dp).fillMaxWidth()
                    .onSizeChanged { dockHeight = with(density) { it.height.toDp() } }
                    .navigationBarsPadding().padding(bottom = 8.dp, start = 12.dp, end = 12.dp)
                    .graphicsLayer { translationY = away.value * (size.height + (navInset + 24.dp).toPx()) }
                    .then(if (hideDock) Modifier else Modifier.blockPointers())
                    .then(if (ui.picking) Modifier.clearAndSetSemantics {} else covered),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The bar only: what is on it is the player's, which lies over it.
                Box(Modifier.graphicsLayer { if (!motion.value.still) translationY = ui.dockHide.value * DOCK_DROP.toPx() }.stepSpot(Spot.MiniPlayer)) {
                    MiniBar(if (barHeight > 0f) with(density) { barHeight.toDp() } else 60.dp)
                }
                Spacer(Modifier.height(8.dp))
                // Once faded out, the nav is not there to tap (or for a screen reader); its place is kept,
                // and it is ready for when it comes back.
                PlacedWhile({ !navGone }) {
                    NavPill(
                        tab,
                        Modifier.graphicsLayer {
                            val h = ui.dockHide.value
                            alpha = 1f - h
                            if (!motion.value.still) translationY = h * NAV_DROP.toPx()
                        },
                    ) { t ->
                        // The shown tab picked again at its first page: back to the top.
                        if (nav.select(t)) {
                            scope.launch {
                                when (t) {
                                    Tab.Home -> homeList.animateScrollToItem(0)
                                    Tab.Search -> searchList.animateScrollToItem(0)
                                    Tab.Library -> libraryList.animateScrollToItem(0)
                                }
                            }
                        }
                    }
                }
            }
            PlayerSheet(
                ui, state, queue, geo, if (ui.picking) Modifier.clearAndSetSemantics {} else covered,
                idle = { !homeList.isScrollInProgress && !searchList.isScrollInProgress && !libraryList.isScrollInProgress },
            )
            // Over the mini player it lands on, and gone with it as that opens.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = wordsAlpha(ui.np.value) }) {
                FlyLayer(ui, geo.miniCover.translate(geo.bar.left, geo.bar.top))
            }
            // First 5 steps onboarding disabled for Hear.
        }
        GlassOver(glass?.all) {
            Sheets(ui, state, queue)
            val toastBottom = when {
                ui.sheet != Sheet.None -> navInset + 12.dp
                ui.lyricsOpen -> navInset + 232.dp
                // Above the seek bar, wherever the controls are.
                ui.nowPlayingOpen -> with(density) { ui.npToastRoom.toDp() }
                ui.floatingPlay -> dockHeight + 8.dp + 58.dp - (if (hideDock && !motion.value.still) DOCK_DROP else 0.dp)
                else -> dockHeight + 8.dp - (if (hideDock && !motion.value.still) DOCK_DROP else 0.dp)
            }
            ToastHost(ui, toastBottom)
        }
        LookVeil(theme)
    }
}

/**
 * What is behind every page. Where the look has something that moves there, it does only while
 * something plays, the app is in view and Now Playing does not cover it. It asks for that by itself,
 * so that opening Now Playing composes no more than this.
 */
@Composable
private fun Behind(ui: Ui, theme: Theme, playing: Boolean) {
    val stage by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val npCovers by remember { derivedStateOf { ui.np.value > 0.98f } }
    PagesBackdrop(theme, playing && !npCovers && stage.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED))
}

/** The page fading out behind the dock ([DockFade]), or what stands in its place. Under a dock of [glass] it goes more slowly ([dockVeil], which says what [dropped] is); [foot] is the room under that dock's lowest bar, and [moved] how far down from the bottom of the screen the node is drawn. [picking]: the dock is the one bar for picked songs ([pickVeil]). */
@Composable
internal fun Modifier.dockFade(theme: Theme, glass: Boolean, foot: Dp, picking: Boolean = false, moved: Density.() -> Float = { 0f }, dropped: () -> Float = { 0f }): Modifier {
    val veil: DrawScope.() -> List<Pair<Float, Float>> = {
        val low = (size.height.toDp() - foot).coerceAtLeast(152.dp)
        val stops = if (picking) pickVeil(theme.to.light, low) else dockVeil(dropped().coerceIn(0f, 1f), theme.to.light, low)
        stops.map { (down, much) -> (down.toPx() / size.height).coerceAtMost(1f) to much }
    }
    val behind = LocalGlassBehind.current
    if (glass && behind != null) {
        // The page's height as state, so that a window that only gets taller or lower (split screen) draws it again.
        val page = remember { mutableIntStateOf(0) }
        return onGloballyPositioned { page.intValue = it.parentLayoutCoordinates?.size?.height ?: 0 }
            .backgroundOver(behind, y = { page.intValue - size.height + moved() }, mask = veil)
    }
    return drawBehind { drawDockFade(theme, if (glass) veil() else null) }
}

/** The page's color over the node, as strong as [veil] says or, without one, solid from a little way down. */
private fun DrawScope.drawDockFade(theme: Theme, veil: List<Pair<Float, Float>>?) {
    val fade = theme.color { it.fade }
    if (veil != null) return drawRect(Brush.verticalGradient(*veil.map { (at, much) -> at to fade.copy(alpha = much) }.toTypedArray()))
    val full = min((DOCK_FADE + 30.dp).toPx(), size.height)
    // One flat color from there on; it begins a pixel early, so that no line is between the two as they move.
    val flat = ceil(full)
    drawRect(Brush.verticalGradient(0f to fade.copy(alpha = 0f), 1f to fade, startY = 0f, endY = full), size = Size(size.width, min(flat + 1f, size.height)))
    if (flat < size.height) drawRect(fade, topLeft = Offset(0f, flat), size = Size(size.width, size.height - flat))
}

/**
 * The wash under the status bar: the page's color, solid for half of it, fading out 26 below
 * it, so the clock never sits on a cover. Fades in over 220 ms once [list] is scrolled. Under glass it is [ClockWash].
 */
@Composable
private fun BoxScope.StatusWash(list: LazyListState?, theme: Theme) {
    val scrolled by remember(list) { derivedStateOf { list != null && (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) } }
    if (isGlass()) return ClockWash(scrolled)
    val motion = LocalMotion.current
    val shown by animateFloatAsState(if (scrolled) 1f else 0f, motion.fadeTween(220, ColorEase), label = "wash")
    if (shown == 0f) return
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top + 26.dp)
            .graphicsLayer { alpha = shown }
            .drawBehind { drawPageVeil(theme, 0f to 1f, 0.52f to 1f, 0.72f to 0.7f, 1f to 0f) },
    )
}

/** Two or more plain lines at a 1.3 line height (no trimming, so the lines keep their spacing). */
fun lines(size: TextUnit, weight: FontWeight, letterSpacing: TextUnit = TextUnit.Unspecified) = TextStyle(
    fontFamily = uiFont,
    fontSize = size,
    fontWeight = weight,
    letterSpacing = letterSpacing,
    lineHeight = 1.3.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

/** A one-line text style with a 1.3 line height and no extra room above or below the line. */
fun tight(size: TextUnit, weight: FontWeight, letterSpacing: TextUnit = TextUnit.Unspecified) = TextStyle(
    fontFamily = uiFont,
    fontSize = size,
    fontWeight = weight,
    letterSpacing = letterSpacing,
    lineHeight = 1.3.em,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

/** The density-independent size of [px] pixels, for picking cover sizes. */
@Composable
fun pxFor(dp: Int): Int = with(LocalDensity.current) { dp.dp.roundToPx() }

/** Whether TalkBack (or another screen reader that explores by touch) is on, kept up to date. */
@Composable
internal fun rememberTouchExploration(): Boolean {
    val context = LocalContext.current
    val am = remember { context.getSystemService(android.view.accessibility.AccessibilityManager::class.java) }
    var on by remember { mutableStateOf(am?.isTouchExplorationEnabled == true) }
    androidx.compose.runtime.DisposableEffect(am) {
        val listener = android.view.accessibility.AccessibilityManager.TouchExplorationStateChangeListener { on = it }
        am?.addTouchExplorationStateChangeListener(listener)
        onDispose { am?.removeTouchExplorationStateChangeListener(listener) }
    }
    return on
}
