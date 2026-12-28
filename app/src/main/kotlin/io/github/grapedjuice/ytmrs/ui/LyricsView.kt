package io.github.grapedjuice.ytmrs.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsProvider
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.glass.FILLED
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.playerGlass
import io.github.grapedjuice.ytmrs.ui.material.playShape
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import io.github.grapedjuice.ytmrs.ui.np.PText
import io.github.grapedjuice.ytmrs.ui.np.PDim
import io.github.grapedjuice.ytmrs.ui.np.CompactSeek
import io.github.grapedjuice.ytmrs.ui.np.pText

/** The song shown and its lyrics: the set every source gave, the ones picked, and the song's own settings. */
class SongLyrics(
    val track: Track,
    val load: Load<LyricsSet>,
    val lyrics: Lyrics?,
    val prefs: SongLyricsPrefs,
    val options: LyricsOptions,
    /** The language the lines are translated into; null when they are not. */
    val into: String?,
    val retry: () -> Unit,
) {
    /** The options as they hold for these lyrics: their language may be one to leave alone, or have a language of its own to go into. */
    val shown: LyricsOptions = options.copy(translation = into != null, translationLang = into)

    /** How much the lyrics are shifted, in ms: this song's own offset for their source, and the global one. */
    val offsetMs: Int get() = prefs.offsetFor(lyrics?.provider) + options.globalOffsetMs
}

/** The current song's lyrics, fetched (off the main thread) once Now Playing is up: not while it is only kept ready ([up] false). */
@Composable
fun rememberSongLyrics(ui: Ui, queue: QueueView, up: Boolean = true): SongLyrics? {
    val item = queue.current?.item
    val track = remember(item?.mediaId) { item?.toTrack() } ?: return null
    var attempt by remember { mutableIntStateOf(0) }
    val again by ui.lyrics.again.collectAsState()
    val flow = remember(track.id, again) { ui.lyrics.forSong(track) }
    val open = ui.lyricsOpen
    LaunchedEffect(flow, open, attempt, again, up) {
        if (!up) return@LaunchedEffect
        ui.lyrics.look(
            track,
            settled = { delay(LyricsTiming.askAfter(open, ui.player.positionMs())) },
            // Without a length the timed lyrics are not found: one that is about to play tells it soon.
            length = {
                val playing = ui.player.state.value.let { it.mediaId == track.id && it.playWhenReady }
                withTimeoutOrNull(if (playing) LENGTH_WAIT_MS else 1L) {
                    ui.player.state.first { it.mediaId == track.id && it.durationMs > 0 }.durationMs.let { (it / 1000).toInt() }
                }
            },
        )
    }
    val load by flow.collectAsState()
    val songs by ui.lyrics.songs.collectAsState()
    val options by ui.lyrics.options.collectAsState()
    val sources by ui.lyrics.sources.collectAsState()
    val prefs = songs[track.id] ?: SongLyricsPrefs()
    val set = (load as? Load.Ready)?.value
    val picked = remember(set, prefs.source, sources) { set?.let { sources.choose(it, prefs.source) } }
    val into = if (options.translation) LyricsTranslation.into(picked?.language, options.target, options.fallbackLang, options.leaveLangs) else null
    // Lines in other scripts are only romanized by a service once the lyrics have been opened.
    var opened by remember(track.id) { mutableStateOf(false) }
    if (open) opened = true
    val romanize = options.romanization && opened
    // Each line gets its translation and romanization once they arrive.
    val full by produceState(picked, picked, into, romanize) {
        value = picked
        if (picked != null && (into != null || romanize)) value = ui.lyrics.withExtras(picked, track.id, into, romanize)
    }
    val only = options.romanization && options.romanizedOnly
    val lyrics = remember(full, only) { full?.let { if (only) LyricsTranslation.romanized(it) else it } }
    return SongLyrics(track, load, lyrics, prefs, options, into) { attempt++ }
}

/** Where the lyrics are now, in ms: every frame while [run], else once (and on a seek or song change). */
@Composable
internal fun lyricsClock(ui: Ui, state: PlayerState, run: Boolean): () -> Long {
    var pos by remember { mutableLongStateOf(ui.player.positionMs()) }
    LaunchedEffect(run, state.mediaId, state.isPlaying, state.jumps) {
        pos = ui.player.positionMs()
        while (run) withFrameMillis { pos = ui.player.positionMs() }
    }
    return { pos }
}

private val ScrollEase = CubicBezierEasing(0.86f, 0f, 0.2f, 1f)
private const val RESUME_MS = 5000L

/** How long a lookup waits for a song's length when its track does not say. */
private const val LENGTH_WAIT_MS = 15_000L

/**
 * The Lyrics screen inside Now Playing: the sung line held at 37% of the view, word by word
 * (a soft lit edge and a glow) or line by line, or the plain text. Tap a line to play from
 * it. Scrolling by hand stops the following for 5 s, or until "Back to current line".
 * It animates only while the song plays and the screen is up.
 */
@Composable
fun LyricsScreen(ui: Ui, state: PlayerState, queue: QueueView, song: SongLyrics?, shown: Boolean) {
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(16.dp)
    val options = song?.shown ?: LyricsOptions()
    val lyrics = song?.lyrics
    val sync = lyrics?.let { LyricsTiming.shownSync(it, options.wordSync) } ?: LyricsSync.None
    val playing = state.isPlaying && shown
    val clock = lyricsClock(ui, state, playing && sync != LyricsSync.None)
    KeepScreenOn(shown && options.keepScreenOn)

    // Bumped by every touch: the controls go a while after the last.
    var touches by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().tapsBringBack({ ui.lyricsBars.targetValue < 0.5f }) { touches++ }) {
        Box(Modifier.graphicsLayer { alpha = ui.lyricsBars.value }) { LyricsTopBar(ui, state, song, sync) }
        // Whether the person scrolled away from the sung line; kept per song and source.
        val follow = remember(song?.track?.id, lyrics?.provider) { Follow() }
        // Lines picked to copy or share, and the text of every line as it would go out.
        val picking = remember(song?.track?.id, lyrics?.provider) { Picking() }
        val texts = remember(lyrics) { lyrics?.lines?.map { shownText(it) }.orEmpty() }
        LaunchedEffect(shown) { if (!shown) picking.clear() }
        val stay = !options.hideControls || !playing || sync == LyricsSync.None || picking.on || ui.sheet != Sheet.None || ui.over != Sheet.None
        HidingBars(ui.lyricsBars, stay, touches)
        LyricsPane(
            ui, song, sync, options, clock,
            sheetOpen = ui.over == Sheet.LyricsOptions || ui.sheet == Sheet.LyricsOptions || ui.sheet == Sheet.Custom,
            follow, Modifier.weight(1f).fillMaxWidth(), picking, texts,
        ) { if (song != null) ui.openLyricsSearch(song.track) }
        Box(Modifier.graphicsLayer { alpha = ui.lyricsBars.value }) {
            if (picking.on && song != null) PickBar(ui, picking, song.track, texts) else LyricsBottomBar(ui, state)
        }
        Spacer(Modifier.height(navInset))
    }
}

/** Keeps the screen on while [on] and what calls it is up. */
@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on) {
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * The lyrics themselves, fading out at both ends, or why there are none; and the way back to the
 * line being sung. With [sheetOpen] that line is held higher, where it still shows. Lines can be
 * picked when there is a [picking], and other lyrics looked for with [onSearch].
 */
@Composable
internal fun LyricsPane(
    ui: Ui,
    song: SongLyrics?,
    sync: LyricsSync,
    options: LyricsOptions,
    clock: () -> Long,
    sheetOpen: Boolean,
    follow: Follow,
    modifier: Modifier = Modifier,
    picking: Picking? = null,
    texts: List<String> = emptyList(),
    onSearch: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val lyrics = song?.lyrics
    Box(modifier) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(0.03f to Color.Transparent, 0.17f to Color.Black, 0.82f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            val viewH = with(density) { maxHeight.toPx() }
            when {
                song == null -> {}
                song.load is Load.Loading -> LyricsSkeleton(Modifier.align(Alignment.Center))
                song.load is Load.Failed && lyrics == null -> Failed(song.load.message, onRetry = song.retry, modifier = Modifier.align(Alignment.Center))
                lyrics == null -> NoLyrics(Modifier.align(Alignment.Center), onSearch)
                else -> key(song.track.id, lyrics.provider) {
                    LyricsBody(ui, lyrics, sync, options, song.offsetMs, clock, viewH, sheetOpen, follow, picking, texts)
                }
            }
        }
        // Outside the faded box, so it stays solid.
        if (lyrics != null && sync != LyricsSync.None && picking?.on != true) BackToLinePill(follow, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    }
}

@Composable
private fun LyricsTopBar(ui: Ui, state: PlayerState, song: SongLyrics?, sync: LyricsSync) {
    Row(Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        LyricsIcon(Icons.ChevronDown, stringResource(R.string.close_lyrics), 40.dp) { ui.closeLyrics() }
        // Room for the cover, which flies here as a 44 thumbnail.
        Spacer(Modifier.width(58.dp))
        Column(Modifier.weight(1f)) {
            Text(state.title.orEmpty(), color = PText, style = tight(14.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(state.artist.orEmpty(), color = PDim, style = tight(12.5.sp, FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (song?.lyrics != null) {
                    Spacer(Modifier.width(6.dp))
                    SyncBadge(sync)
                }
            }
        }
        val context = LocalContext.current
        LyricsIcon(LyricsIcons.Expand, stringResource(R.string.lyrics_sideways), 40.dp, enabled = song?.lyrics != null) { openLyricsSideways(context) }
        // Circles of glass are as large as each other and stand apart, each with its 48 to touch.
        val glass = isGlass()
        if (glass) Spacer(Modifier.width(8.dp))
        LyricsIcon(Icons.Sliders, stringResource(R.string.lyrics_options), if (glass) 40.dp else 44.dp, enabled = song != null) { ui.show(Sheet.LyricsOptions) }
    }
}

/** "Word synced", "Line synced" or "Not synced", on a gray tag. */
@Composable
fun SyncBadge(sync: LyricsSync, color: Color = PText) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x3D7F7F7F)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sync != LyricsSync.None) {
            Icon(Icons.Check, contentDescription = null, tint = color, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text(stringResource(sync.label()), color = color, style = tight(10.5.sp, FontWeight.Bold))
    }
}

internal fun LyricsSync.label(): Int = when (this) {
    LyricsSync.Word -> R.string.sync_word
    LyricsSync.Line -> R.string.sync_line
    LyricsSync.None -> R.string.sync_none
}

/** An icon to tap; a [tonal] one stands on a filled circle. */
@Composable
internal fun LyricsIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, size: androidx.compose.ui.unit.Dp, enabled: Boolean = true, tonal: Boolean = false, onClick: () -> Unit) {
    // Drawn [size] wide; taps land in a 48 box around it, and the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(size).minTouchTarget()
            .clickable(press, indication = null, enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val back = if (tonal) Modifier.background(Ytm.chipSelBg) else Modifier
        Box(
            Modifier.size(size).then(if (isGlass()) Modifier.playerGlass(CircleShape, press) else Modifier.clip(CircleShape).then(back).indication(press, LocalIndication.current)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = if (!enabled) pText(0.38f) else if (tonal) Ytm.chipSelFg else PText, modifier = Modifier.size(24.dp))
        }
    }
}

/** A button with words over the player's background: a light wash, or a piece of glass in the look that has it. */
@Composable
internal fun Modifier.playerPill(onClick: () -> Unit): Modifier {
    val glass = isGlass()
    val press = remember { MutableInteractionSource() }
    val shape = Ytm.corners.button(24)
    return then(if (glass) Modifier.playerGlass(shape, press) else Modifier.clip(shape).background(PText.copy(alpha = 0.14f)))
        .clickable(press, indication = if (glass) null else LocalIndication.current, role = Role.Button, onClick = onClick)
}

/** The shape of a few lines while the lyrics load. */
@Composable
private fun LyricsSkeleton(modifier: Modifier) = Skeleton(modifier.padding(horizontal = 24.dp)) {
    for (w in LYRIC_WIDTHS) {
        Box(Modifier.padding(bottom = 18.dp).fillMaxWidth(w).height(24.dp).background(PText.copy(alpha = 0.14f), Ytm.corners.thumb(8)))
    }
}

private val LYRIC_WIDTHS = floatArrayOf(0.78f, 0.54f, 0.88f, 0.42f, 0.7f, 0.6f, 0.82f)

@Composable
private fun NoLyrics(modifier: Modifier, onSearch: (() -> Unit)?) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Mic, contentDescription = null, tint = PDim, modifier = Modifier.size(36.dp))
        Spacer(Modifier.height(14.dp))
        Text(stringResource(R.string.no_lyrics), color = PText, style = tight(20.sp, FontWeight.ExtraBold), textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.no_lyrics_note), color = PDim, fontSize = 14.sp, textAlign = TextAlign.Center)
        if (onSearch == null) return@Column
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.heightIn(min = 48.dp).playerPill(onSearch).padding(start = 16.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Search, contentDescription = null, tint = PText, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.lyrics_search), color = PText, style = tight(14.5.sp, FontWeight.Bold))
        }
    }
}

@Composable
private fun LyricsBody(
    ui: Ui,
    lyrics: Lyrics,
    sync: LyricsSync,
    options: LyricsOptions,
    offset: Int,
    clock: () -> Long,
    viewH: Float,
    sheetOpen: Boolean,
    follow: Follow,
    picking: Picking?,
    texts: List<String>,
) {
    val picks = picking?.on == true
    val lines = lyrics.lines
    val density = LocalDensity.current
    val motion = LocalMotion.current
    val scope = rememberCoroutineScope()
    val scroll = remember { Animatable(0f) }
    val tops = remember(lines) { FloatArray(lines.size) }
    var contentH by remember { mutableFloatStateOf(0f) }
    var manual by follow::manual
    var resume by follow::resume
    val timed = sync != LyricsSync.None
    val pos = { LyricsTiming.position(clock(), offset) }
    val current by remember(lines, timed, offset) { derivedStateOf { if (timed) LyricsTiming.lineAt(lines, pos()) else -1 } }
    val anchor = if (sheetOpen) 0.2f else 0.37f

    // Shown only once they are on the line being sung: not the way there from the top, nor from where they were when the app was last in view.
    var placed by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) { onStopOrDispose { placed = false } }
    // How tall it all was when the lines were last put in place.
    var placedH by remember { mutableFloatStateOf(0f) }

    // Follow the sung line, unless the person is reading elsewhere.
    LaunchedEffect(current, manual, anchor, contentH, picks, placed) {
        if (contentH == 0f) return@LaunchedEffect
        val follows = timed && !manual && !picks
        // Lines above it that grew, as with a translation that has come: it stays where it is.
        val grew = contentH != placedH
        placedH = contentH
        if (!placed) {
            // Asked for anew: the clock may still tell a time from before the lyrics came, or before the app was left.
            val line = LyricsTiming.lineAt(lines, LyricsTiming.position(ui.player.positionMs(), offset))
            if (follows) scroll.snapTo(LyricsTiming.scrollTo(line, tops, viewH, TOP_PAD, anchor, contentH))
            placed = true
            return@LaunchedEffect
        }
        if (!follows || current < 0) return@LaunchedEffect
        val target = LyricsTiming.scrollTo(current, tops, viewH, TOP_PAD, anchor, contentH)
        if (grew) scroll.snapTo(target) else {
            scroll.animateTo(target, if (options.motion == LyricsMotion.Spring) motion.spring(70f, 0.78f, 0.5f) else motion.moveTween(800, ScrollEase))
        }
    }

    fun pause() {
        manual = true
        resume?.cancel()
    }

    fun resumeLater() {
        resume?.cancel()
        resume = scope.launch {
            delay(RESUME_MS)
            manual = false
        }
    }

    fun pick(i: Int) {
        val into = picking ?: return
        when (val p = LyricsShare.toggle(into.lines, i, texts)) {
            is LyricsShare.Pick.Picked -> into.lines = p.lines
            LyricsShare.Pick.Full -> ui.toast(ui.string(R.string.lyrics_pick_full, LyricsShare.MOST_LINES))
            LyricsShare.Pick.Empty -> {}
        }
    }

    val drag = rememberDraggableState { d -> scope.launch { scroll.snapTo((scroll.value - d).coerceIn(-viewH * 0.5f, (contentH - viewH * 0.3f).coerceAtLeast(0f))) } }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .draggable(
                drag, Orientation.Vertical,
                onDragStarted = {
                    pause()
                    scroll.stop()
                },
                onDragStopped = { v ->
                    scope.launch {
                        scroll.updateBounds(-viewH * 0.5f, (contentH - viewH * 0.3f).coerceAtLeast(0f))
                        scroll.animateDecay(-v, exponentialDecay())
                        scroll.updateBounds(null, null)
                    }
                    if (timed) resumeLater()
                },
            ),
    ) {
        Column(
            Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                .graphicsLayer {
                    translationY = -scroll.value
                    alpha = if (placed) 1f else 0f
                }
                .onSizeChanged { contentH = it.height.toFloat() }
                .padding(horizontal = 24.dp)
                .padding(top = with(density) { (viewH * TOP_PAD).toDp() }, bottom = with(density) { (viewH * 0.6f).toDp() }),
            horizontalAlignment = options.align.horizontal(),
        ) {
            lines.forEachIndexed { i, line ->
                Box(Modifier.onPlaced { tops[i] = it.positionInParentY() }) {
                    LyricLineView(
                        line, i == current, sync, options, pos,
                        rest = LyricsLook.rest(i, current, options.dimFar, manual || picks),
                        picked = picking?.takeIf { it.on }?.let { i in it.lines },
                        onClick = when {
                            line.instrumental -> null
                            picks -> ({ pick(i) })
                            timed -> ({
                                manual = false
                                resume?.cancel()
                                ui.player.seekTo(LyricsTiming.seekFor(line.startMs, offset))
                            })
                            else -> null
                        },
                        onLongClick = if (line.instrumental || picking == null) null else ({ pick(i) }),
                    )
                }
            }
            Attribution(lyrics)
        }
    }
}

/**
 * Shows the controls again at every touch ([touches]) and hides them [LyricsLook.HIDE_MS] after
 * the last, unless they are to [stay]. With a screen reader on they always stay.
 */
@Composable
internal fun HidingBars(bars: Animatable<Float, AnimationVector1D>, stay: Boolean, touches: Int) {
    val motion = LocalMotion.current
    val context = LocalContext.current
    LaunchedEffect(stay, touches) {
        bars.animateTo(1f, motion.fadeTween(180, ColorEase))
        val reader = context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        if (stay || reader) return@LaunchedEffect
        delay(LyricsLook.HIDE_MS)
        bars.animateTo(0f, motion.fadeTween(500, ColorEase))
    }
}

/** Tells [onTouch] of every touch. While the controls are [gone], a tap only brings them back; a drag still scrolls. */
internal fun Modifier.tapsBringBack(gone: () -> Boolean, onTouch: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val hidden = gone()
        if (!hidden) onTouch()
        var moved = false
        while (true) {
            val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
            if (c.pressed) continue
            if (!moved && hidden && c.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                c.consume()
                onTouch()
            } else if (!hidden) {
                onTouch()
            }
            break
        }
    }
}

/** Whether the lyrics follow the sung line, or wait while the person reads elsewhere. */
class Follow {
    var manual by mutableStateOf(false)
    var resume: Job? = null

    fun back() {
        manual = false
        resume?.cancel()
    }
}

/** Back to current line: a solid pill with a chevron, shown while the lyrics do not follow. */
@Composable
private fun BackToLinePill(follow: Follow, modifier: Modifier) {
    val motion = LocalMotion.current
    val pill by animateFloatAsState(if (follow.manual) 1f else 0f, motion.fadeTween(200, ColorEase), label = "backPill")
    if (pill <= 0f) return
    val glass = isGlass()
    // The text is the player's own dark base color, on the white pill.
    val base = if (glass) PText else Ytm.theme.color { it.npMid }
    val shape = Ytm.corners.button(20)
    val press = remember { MutableInteractionSource() }
    Row(
        modifier.graphicsLayer { alpha = pill; translationY = (1f - pill) * 8.dp.toPx() }
            .then(
                // It shows the player's background only, so the lines under it don't read through.
                if (glass) Modifier.heightIn(min = 40.dp).playerGlass(shape, press)
                else Modifier.dropShadow(shape, androidx.compose.ui.graphics.shadow.Shadow(radius = 18.dp, color = Ytm.shadow(0.35f), offset = DpOffset(0.dp, 6.dp)))
                    .heightIn(min = 40.dp).clip(shape).background(PText),
            )
            .clickable(press, indication = if (glass) null else LocalIndication.current, role = Role.Button, onClick = follow::back).padding(start = 14.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.ChevronDown, contentDescription = null, tint = base, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.back_to_current_line), color = base, style = tight(13.5.sp, FontWeight.Bold))
    }
}

/** The room above the first line, as a share of the view's height. */
private const val TOP_PAD = 0.17f

private fun androidx.compose.ui.layout.LayoutCoordinates.positionInParentY(): Float =
    parentLayoutCoordinates?.localPositionOf(this, Offset.Zero)?.y ?: 0f

/** Who the lyrics are from and who wrote the song. */
@Composable
private fun Attribution(lyrics: Lyrics) {
    val credit = lyrics.credit
    val from = when (lyrics.provider) {
        LyricsProvider.UnisonRich, LyricsProvider.UnisonWord, LyricsProvider.UnisonSynced, LyricsProvider.UnisonPlain ->
            credit?.submitterName?.let { stringResource(R.string.lyrics_from_unison_by, it) } ?: stringResource(R.string.lyrics_from_unison)
        LyricsProvider.YoutubePlain -> lyrics.source ?: stringResource(R.string.lyrics_from, stringResource(R.string.source_youtube))
        LyricsProvider.OriginalRetimed -> stringResource(R.string.lyrics_from_original, stringResource(R.string.source_lrclib))
        LyricsProvider.LocalSynced, LyricsProvider.LocalPlain -> stringResource(R.string.lyrics_from_file)
        else -> stringResource(R.string.lyrics_from, stringResource(lyrics.provider.family()))
    }
    Column(Modifier.padding(top = 12.dp).widthIn(max = 520.dp)) {
        Text(from, color = PDim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        if (lyrics.songwriters.isNotEmpty()) {
            Text(stringResource(R.string.songwriters, lyrics.songwriters.joinToString(", ")), color = PDim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Play and the seek bar and Next, small, under the lyrics. */
@Composable
internal fun LyricsBottomBar(ui: Ui, state: PlayerState) {
    val player = ui.player
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        val playing = state.playWhenReady
        val desc = stringResource(if (playing) R.string.pause else R.string.play)
        val glass = isGlass()
        val press = remember { MutableInteractionSource() }
        Box(
            Modifier.size(48.dp)
                .then(if (glass) Modifier.playerGlass(CircleShape, press, FILLED) { it.accent } else Modifier.clip(playShape(playing)).background(Ytm.accent))
                .clickable(press, indication = if (glass) null else LocalIndication.current, onClickLabel = desc, role = Role.Button, onClick = player::togglePlayPause)
                .semantics { contentDescription = desc },
            contentAlignment = Alignment.Center,
        ) {
            PlayPauseGlyph(playing, Ytm.onAccent, 20.dp, solid = true)
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) { CompactSeek(state, ui) }
        Spacer(Modifier.width(8.dp))
        LyricsIcon(Icons.SkipForward, stringResource(R.string.next), 40.dp, enabled = state.hasNext, tonal = LocalSpec.current.style == LookStyle.Material) { player.next() }
    }
}
