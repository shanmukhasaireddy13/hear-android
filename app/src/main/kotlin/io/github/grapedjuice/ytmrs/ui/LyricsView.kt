package io.github.grapedjuice.ytmrs.ui

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricLine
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
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricDp
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricShare
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricSize
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsColumn
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsFont
import io.github.grapedjuice.ytmrs.ui.lyrics.LyricsStyle
import io.github.grapedjuice.ytmrs.ui.lyrics.PlainLyrics
import io.github.grapedjuice.ytmrs.ui.lyrics.edgeAlpha
import io.github.grapedjuice.ytmrs.ui.lyrics.edgeZone
import io.github.grapedjuice.ytmrs.ui.lyrics.rememberLaid
import io.github.grapedjuice.ytmrs.ui.lyrics.rememberLyricsInk
import io.github.grapedjuice.ytmrs.ui.lyrics.rememberLyricsStyle
import io.github.grapedjuice.ytmrs.ui.material.materialTonal
import io.github.grapedjuice.ytmrs.ui.material.playShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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

/**
 * Where the lyrics are now, in ms, going by the player's [position]: asked anew each time while [run], else
 * once (and on a seek or song change). It doesn't step back without one of those, see [SteadyPlace].
 */
@Composable
internal fun lyricsClock(state: PlayerState, run: Boolean, position: () -> Long): () -> Long {
    val now by rememberUpdatedState(position)
    val player by rememberUpdatedState(state)
    val running by rememberUpdatedState(run)
    // One for as long as this is up: a pause must not forget the place.
    val steady = remember { SteadyPlace() }
    val last = remember { longArrayOf(steady.at(position(), state.mediaId, state.jumps)) }
    val read = remember { { steady.at(now(), player.mediaId, player.jumps).also { last[0] = it } } }
    LaunchedEffect(run, state.mediaId, state.isPlaying, state.jumps) { read() }
    return remember { { if (running) read() else last[0] } }
}

/** How long a lookup waits for a song's length when its track does not say. */
private const val LENGTH_WAIT_MS = 15_000L

/**
 * The Lyrics screen inside Now Playing: the sung line held at 37% of the view, its words lighting
 * up as they are sung, or the plain text. Tap a line to play from it. Scrolling by hand stops the
 * following for 5 s, or until "Back to current line". Its frames stop once nothing on it moves.
 */
@Composable
fun LyricsScreen(ui: Ui, state: PlayerState, queue: QueueView, song: SongLyrics?, shown: Boolean) {
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(16.dp)
    val options = song?.shown ?: LyricsOptions()
    val lyrics = song?.lyrics
    val sync = lyrics?.let { LyricsTiming.shownSync(it, options.wordSync) } ?: LyricsSync.None
    val playing = state.isPlaying && shown
    val clock = lyricsClock(state, playing && sync != LyricsSync.None, ui.player::positionMs)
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
            song, sync, options, clock, playing, state.jumps,
            sheetOpen = ui.over == Sheet.LyricsOptions || ui.sheet == Sheet.LyricsOptions || ui.sheet == Sheet.Custom,
            follow = follow, seekTo = ui.player::seekTo, modifier = Modifier.weight(1f).fillMaxWidth(), picking = picking, texts = texts,
            onFull = { ui.toast(ui.string(R.string.lyrics_pick_full, LyricsShare.MOST_LINES)) },
            onSearch = { if (song != null) ui.openLyricsSearch(song.track) },
        )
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
 * picked when there is a [picking] ([onFull] when it takes no more), and other lyrics looked for with [onSearch].
 * [clock] is where the song is, [jumps] counts its jumps, and [seekTo] takes it to a place.
 */
@Composable
internal fun LyricsPane(
    song: SongLyrics?,
    sync: LyricsSync,
    options: LyricsOptions,
    clock: () -> Long,
    playing: Boolean,
    jumps: Int,
    sheetOpen: Boolean,
    follow: Follow,
    seekTo: (Long) -> Unit,
    modifier: Modifier = Modifier,
    margin: Dp = LyricDp.MARGIN.dp,
    picking: Picking? = null,
    texts: List<String> = emptyList(),
    onFull: () -> Unit = {},
    onSearch: (() -> Unit)? = null,
) {
    val lyrics = song?.lyrics
    Box(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val viewH = constraints.maxHeight.toFloat()
            val width = maxWidth - margin * 2
            val style = rememberLyricsStyle(width, options, lyrics?.language)
            val timed = lyrics == null || sync != LyricsSync.None
            // Plain lyrics begin at the very top, and there they are to be read: they fade as far as they have gone by.
            val plain = key(song?.track?.id, lyrics?.provider) { rememberScrollState() }
            Box(Modifier.fillMaxSize().fadedEnds(style.em) { if (timed) Int.MAX_VALUE else plain.value }) {
                when {
                    song == null -> {}
                    song.load is Load.Loading -> LyricsSkeleton(Modifier.align(Alignment.Center))
                    song.load is Load.Failed && lyrics == null -> Failed(song.load.message, onRetry = song.retry, modifier = Modifier.align(Alignment.Center))
                    lyrics == null -> NoLyrics(Modifier.align(Alignment.Center), onSearch)
                    else -> key(song.track.id, lyrics.provider) {
                        LyricsBody(song, lyrics, sync, options, style, width, margin, viewH, clock, playing, jumps, sheetOpen, follow, seekTo, picking, texts, onFull, plain)
                    }
                }
            }
        }
        // Outside the faded box, so it stays solid.
        if (lyrics != null && sync != LyricsSync.None && picking?.on != true) BackToLinePill(follow, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    }
}

/**
 * Fades what is in it out at its top and bottom, over a band that goes by the size of the text, [em] px.
 * The one at the top comes in as what is in it goes by: [gone] is how far that is, in px.
 */
private fun Modifier.fadedEnds(em: Float, gone: () -> Int): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val h = size.height.coerceAtLeast(1f)
        val band = edgeZone(em, h)
        val top by derivedStateOf { if (band <= 0f) 1f else (gone() / band).coerceIn(0f, 1f) }
        val stops = Array(2 * (FADE_STEPS + 1)) { i ->
            val y = if (i <= FADE_STEPS) band * i / FADE_STEPS else h - band * (2 * FADE_STEPS + 1 - i) / FADE_STEPS
            val shows = edgeAlpha(y, h, band).let { if (i <= FADE_STEPS) 1f - (1f - it) * top else it }
            (y / h).coerceIn(0f, 1f) to Color.Black.copy(alpha = shows)
        }
        val fade = Brush.verticalGradient(*stops, startY = 0f, endY = h)
        onDrawWithContent {
            drawContent()
            drawRect(fade, blendMode = BlendMode.DstIn)
        }
    }

/** How many straight pieces the curve of a faded end is drawn in. */
private const val FADE_STEPS = 8

/** How far the header's buttons are from the screen's edges; the cover's place there goes by it too ([CoverStage]). */
@Composable
internal fun lyricsBarSide(): Dp = if (isGlass()) 20.dp else 6.dp

@Composable
private fun LyricsTopBar(ui: Ui, state: PlayerState, song: SongLyrics?, sync: LyricsSync) {
    // Circles of glass can be seen, so they line up with what is under them; plain icons do with less room around them.
    Row(Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = lyricsBarSide()), verticalAlignment = Alignment.CenterVertically) {
        LyricsIcon(Icons.ChevronDown, stringResource(R.string.close_lyrics), 40.dp) { ui.closeLyrics() }
        // Room for the cover, which flies here as a 44 thumbnail.
        Spacer(Modifier.width(58.dp))
        Column(Modifier.weight(1f)) {
            Text(state.title.orEmpty(), color = PText, style = tight(14.5.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(state.artist.orEmpty(), color = PDim, style = tight(12.5.sp, FontWeight.Normal), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (song?.lyrics != null) Box(Modifier.whereArtistFits().padding(start = 6.dp)) { SyncBadge(sync, song.lyrics.provider) }
            }
        }
        val context = LocalContext.current
        // Circles of glass are as large as each other and stand apart, from the names too, each with its 48 to touch.
        val glass = isGlass()
        if (glass) Spacer(Modifier.width(8.dp))
        LyricsIcon(LyricsIcons.Expand, stringResource(R.string.lyrics_sideways), 40.dp, enabled = song?.lyrics != null) { openLyricsSideways(context) }
        if (glass) Spacer(Modifier.width(8.dp))
        LyricsIcon(Icons.Sliders, stringResource(R.string.lyrics_options), if (glass) 40.dp else 44.dp, enabled = song != null) { ui.show(Sheet.LyricsOptions) }
    }
}

/** Leaves the badge out where it would take the room the artist needs beside it. */
private fun Modifier.whereArtistFits(): Modifier = layout { badge, room ->
    val p = badge.measure(room.copy(maxWidth = Constraints.Infinity))
    if (room.maxWidth - p.width < 36.dp.roundToPx()) layout(0, 0) {} else layout(p.width, p.height) { p.place(0, 0) }
}

/** "Syllable synced", "Word synced", "Line synced" or "Not synced", on a gray tag. */
@Composable
fun SyncBadge(sync: LyricsSync, provider: LyricsProvider, color: Color = PText) {
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x3D7F7F7F)).padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sync != LyricsSync.None) {
            Icon(Icons.Check, contentDescription = null, tint = color, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(3.dp))
        }
        Text(stringResource(sync.label(provider)), color = color, style = tight(10.5.sp, FontWeight.Bold), maxLines = 1, softWrap = false)
    }
}

internal fun LyricsSync.label(provider: LyricsProvider): Int = when (this) {
    LyricsSync.Word -> if (provider.syllable) R.string.sync_syllable else R.string.sync_word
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

/** A button with words over the player's background: a light wash, a piece of glass in the look that has it, or Material's tonal button, where the words are in `chipSelFg`. */
@Composable
internal fun Modifier.playerPill(onClick: () -> Unit): Modifier {
    val style = LocalSpec.current.style
    val press = remember { MutableInteractionSource() }
    val shape = Ytm.corners.button(24)
    val drawn = when (style) {
        LookStyle.Aeri -> Modifier.clip(shape).background(PText.copy(alpha = 0.14f))
        LookStyle.Material -> Modifier.materialTonal(shape, press)
        LookStyle.Glass -> Modifier.playerGlass(shape, press)
    }
    // The other two show the press by themselves.
    return then(drawn).clickable(press, indication = if (style == LookStyle.Aeri) LocalIndication.current else null, role = Role.Button, onClick = onClick)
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
        val ink = if (LocalSpec.current.style == LookStyle.Material) Ytm.chipSelFg else PText
        Row(
            Modifier.heightIn(min = 48.dp).playerPill(onSearch).padding(start = 16.dp, end = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Search, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.lyrics_search), color = ink, style = tight(14.5.sp, lookWeight(FontWeight.Bold)))
        }
    }
}

/** The song's lines: following the song when they have times, else to scroll through by hand. */
@Composable
private fun LyricsBody(
    song: SongLyrics,
    lyrics: Lyrics,
    sync: LyricsSync,
    options: LyricsOptions,
    style: LyricsStyle,
    width: Dp,
    margin: Dp,
    viewH: Float,
    clock: () -> Long,
    playing: Boolean,
    jumps: Int,
    sheetOpen: Boolean,
    follow: Follow,
    seekTo: (Long) -> Unit,
    picking: Picking?,
    texts: List<String>,
    onFull: () -> Unit,
    plain: ScrollState,
) {
    val offset = song.offsetMs
    val ink = rememberLyricsInk()
    val seek by rememberUpdatedState(seekTo)
    val full by rememberUpdatedState(onFull)
    // Kept, so that nothing is composed again for them.
    val pick: ((Int) -> Unit)? = remember(picking, texts) { picking?.let { into -> { i: Int -> into.toggle(i, texts) { full() } } } }
    val timed = sync != LyricsSync.None
    val tap = remember(picking, pick, lyrics, offset, follow, timed) {
        { i: Int ->
            if (picking?.on == true) {
                pick?.invoke(i)
            } else if (timed) {
                lyrics.lines.getOrNull(i)?.let {
                    follow.back()
                    seek(LyricsTiming.seekFor(it.startMs, offset))
                }
            }
            Unit
        }
    }
    val picked = picking?.takeIf { it.on }?.lines
    val laid = rememberLaid(song, sync, style)
    if (laid != null) {
        LyricsColumn(
            laid, ink, viewH, if (sheetOpen) LyricShare.ANCHOR_SHEET else LyricShare.ANCHOR, margin,
            position = clock, offsetMs = offset, playing = playing, jumps = jumps, follow = follow,
            dimFar = options.dimFar, picked = picked, onLine = tap, onHold = pick,
        )
    } else {
        val translation = remember(options.translation, options.target) { { line: LyricLine -> if (options.translation) translationOf(line, options.target) else null } }
        PlainLyrics(
            lyrics, LyricSize.plain(width.value, options.scale, LocalDensity.current.fontScale), FontWeight(LyricsLook.WEIGHTS[options.weight]), LyricsFont, ink, margin,
            romanization = options.romanization, translation = translation, picked = picked, onLine = tap, onHold = pick,
            align = style.align, spacing = style.spacing, scroll = plain,
        )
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

    fun back() {
        manual = false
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
            // The screen-level tap handler consumes taps while bars are hidden. This pill gets
            // the same Initial-pass event and handles that consumed tap before clickable can run.
            .pointerInput(follow) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var moved = false
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (change.pressed) continue
                        if (!moved && change.isConsumed) follow.back()
                        break
                    }
                }
            }
            .clickable(press, indication = if (glass) null else LocalIndication.current, role = Role.Button, onClick = follow::back).padding(start = 14.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.ChevronDown, contentDescription = null, tint = base, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.back_to_current_line), color = base, style = tight(13.5.sp, FontWeight.Bold))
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
