package io.github.grapedjuice.ytmrs.ui

import android.view.inputmethod.InputMethodManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.em
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import io.github.grapedjuice.ytmrs.player.elsewhere.ElsewhereLink
import io.github.grapedjuice.ytmrs.ui.glass.coverGlass
import io.github.grapedjuice.ytmrs.ui.glass.floatingGlass
import io.github.grapedjuice.ytmrs.ui.glass.glassSource
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.rememberGlassLayer
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.SearchResults
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.YtLink
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.ui.recognize.openRecognize
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import io.github.grapedjuice.ytmrs.player.PlayerState

@Composable
fun SearchScreen(model: AppModel, player: PlayerController, state: PlayerState, list: LazyListState) {
    val results by model.results.collectAsState()
    val suggestions by model.suggestions.collectAsState()
    // The field's text lives with the results, so both come back after a page or another tab.
    val field = model.searchField
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // After a search the field takes focus only from a touch (or Clear). A hardware key leaves
    // touch mode, and the window then hands focus to its first focusable: the field, which
    // brings the keyboard straight back.
    var fieldFocusable by remember { mutableStateOf(true) }

    // Opened to search right away (the app icon's shortcut): the keyboard comes once the window can have it.
    val window = LocalWindowInfo.current
    LaunchedEffect(Unit) {
        model.focusSearch.collect { wanted ->
            if (!wanted) return@collect
            snapshotFlow { window.isWindowFocused }.first { it }
            model.focusSearch.value = false
            fieldFocusable = true
            focus.requestFocus()
            keyboard?.show()
        }
    }

    // Suggestions follow the text however it changes: typing, a keyboard's composition, pasting.
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect { model.type(it) }
    }

    // The query last searched: while the field still holds it, the results show even if
    // the field keeps focus (as it does after a hardware keyboard's Enter).
    val searched by model.searched.collectAsState()
    val filter by model.filter.collectAsState()
    val podcasts by model.contentPrefs.podcasts.collectAsState()
    val filtered by model.filtered.collectAsState()
    val filteredFlow: StateFlow<Load<Paged<Unit, *>>>? = remember(filtered) {
        when (val f = filtered) {
            is Filtered.Tracks -> f.source.state
            is Filtered.Cards -> f.source.state
            null -> null
        }
    }
    // A flow's own: another kind's list never shows for a frame under the new chip.
    val filteredLoad = androidx.compose.runtime.key(filteredFlow) { filteredFlow?.collectAsState()?.value }
    val content = LocalContentFilter.current

    // Back from the results clears them; the query goes with them, so the field and the page
    // below it agree. What was there before the search fades in.
    val hadResults = remember { booleanArrayOf(false) }
    val browseFade = remember { Animatable(1f) }
    val motion = LocalMotion.current
    val clearing = searched == null && hadResults[0] && field.text.isNotEmpty()
    LaunchedEffect(searched) {
        val cleared = searched == null && hadResults[0] && field.text.isNotEmpty()
        hadResults[0] = searched != null
        if (cleared) {
            browseFade.snapTo(0f)
            field.clearText()
        }
        browseFade.animateTo(1f, motion.fadeTween(250, ColorEase))
    }

    val view = LocalView.current
    val hideScope = rememberCoroutineScope()
    val ui = LocalUi.current
    fun submit(q: String) {
        if (q.isBlank()) return
        // A link to a song, album, playlist or artist is opened, not searched for.
        AppLinks.parse(q)?.let { link ->
            field.clearText()
            model.clearResults()
            keyboard?.hide()
            focusManager.clearFocus(force = true)
            ui.openLink(link)
            return
        }
        if (field.text.toString() != q) field.setTextAndPlaceCursorAtEnd(q)
        model.search(q)
        fieldFocusable = false
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        // A hardware key's Enter is still being handled here: hide the keyboard again once that is over.
        hideScope.launch {
            delay(120)
            focusManager.clearFocus(force = true)
            view.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(view.windowToken, 0)
        }
    }

    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val fieldHeight = searchHeight()
    var titleHeight by remember { mutableIntStateOf(0) }
    // The field rides under the title and then stays, 4 below the status bar, as the title scrolls away.
    val stuckPx = with(density) { (statusTop + 4.dp).toPx() }
    val fieldTop by remember {
        derivedStateOf {
            val natural = if (list.firstVisibleItemIndex == 0) titleHeight - list.firstVisibleItemScrollOffset.toFloat() else Float.NEGATIVE_INFINITY
            maxOf(natural, stuckPx)
        }
    }
    val stuck by remember { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset.toFloat() >= titleHeight - stuckPx } }
    val landing = rememberLanding(model)
    val browse = rememberBrowse(model)
    // More of a filtered list as its end comes near.
    val paged = (filteredLoad as? Load.Ready)?.value
    LoadMoreAtEnd(list, filter != SearchFilter.All && paged != null && paged.token != null && !paged.busy && !paged.failed) {
        when (val f = filtered) {
            is Filtered.Tracks -> f.source.more()
            is Filtered.Cards -> f.source.more()
            null -> {}
        }
    }

    // Suggestions for typed text not searched yet (focused or not: after a suggestion's page and
    // Back they still show under it, so the page matches the field); the results once searched;
    // the listener's own things and what there is to browse otherwise.
    val typing = field.text.isNotBlank() && field.text.toString() != searched
    // A pasted link shows what opening it does, in place of suggestions.
    val pastedLink = if (typing) AppLinks.parse(field.text.toString()) else null
    Box(Modifier.fillMaxSize()) {
        // Gray rows stand in for what is loading, and fade out before the results rise in, once. Each
        // chip has its own: one whose list is there already just shows it.
        val loading = if (filter == SearchFilter.All) results is Load.Loading else filteredLoad == null || filteredLoad is Load.Loading
        val standIn = androidx.compose.runtime.key(filter, filteredFlow) { rememberStandIn(searched != null && loading) }
        val resultCascade = rememberCascade((results as? Load.Ready)?.value.takeIf { !standIn.showing }, RISE)
        val filteredArrival = androidx.compose.runtime.key(filteredFlow) { rememberArrival(filteredLoad is Load.Ready && !standIn.showing, RISE) }
        // Back from the results: everything under the field fades in (it and the title stay).
        val fadeIn = Modifier.graphicsLayer {
            compositingStrategy = if (clearing || browseFade.value < 1f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }.drawWithContent {
            drawContent()
            val shown = if (clearing) 0f else browseFade.value
            if (shown < 1f) {
                val top = fieldTop + (fieldHeight + 4.dp).toPx()
                drawRect(Color.Black.copy(alpha = shown), topLeft = Offset(0f, top), size = Size(size.width, size.height - top), blendMode = BlendMode.DstIn)
            }
        }
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().underGlass().then(fadeIn).imePadding(), contentPadding = dockPadding()) {
            item(key = "title") {
                Text(
                    stringResource(R.string.search_title),
                    color = Ytm.text,
                    fontSize = 32.sp,
                    lineHeight = 1.1.em,
                    letterSpacing = lookSpacing((-0.035).em),
                    fontWeight = lookWeight(FontWeight.ExtraBold),
                    modifier = Modifier.onSizeChanged { titleHeight = it.height }.statusBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 10.dp),
                )
            }
            // Room for the field, drawn over the list.
            item(key = "field") { Spacer(Modifier.height(fieldHeight + 8.dp)) }
            when {
                typing && pastedLink != null -> item(key = "link") { LinkRow(model, pastedLink) { submit(field.text.toString()) } }
                typing -> suggestionItems(suggestions.takeIf { it.query.isNotBlank() }?.let { it.copy(hits = content.cards(it.hits)) }, onTerm = ::submit, onFill = { t ->
                    field.setTextAndPlaceCursorAtEnd("$t ")
                }, onHit = { c ->
                    val route = routeFor(c)
                    keyboard?.hide()
                    focusManager.clearFocus()
                    when {
                        c.target is Target.Song -> openCard(c, ui, null)
                        route != null -> ui.go(route)
                        else -> submit(c.title)
                    }
                }, onHitMenu = { c ->
                    keyboard?.hide()
                    focusManager.clearFocus()
                    ui.openCardMenu(c)
                })
                searched != null && field.text.isNotEmpty() -> {
                    item(key = "chips") { FilterChips(filter, podcasts, model::setFilter) }
                    if (standIn.showing) {
                        item(key = "gray") { SearchSkeleton(standIn) }
                    } else if (filter == SearchFilter.All) {
                        when (val r = results) {
                            is Load.Failed -> item { Failed(r.message, onRetry = model::retrySearch) }
                            is Load.Ready -> resultItems(content.search(r.value), state.mediaId, ui, resultCascade) {
                                NoMatch(model, r.value.query, filter, r.value.corrected, onSearch = ::submit)
                            }
                            is Load.Loading, null -> {}
                        }
                    } else {
                        val kept = if (filter == SearchFilter.Videos) content.withVideos() else content
                        val shownLoad = (filteredLoad as? Load.Ready)?.value?.let { v -> Load.Ready(Paged<Unit, Any?>(v.head, kept.items(v.items), v.token, v.busy, v.failed)) } ?: filteredLoad
                        filteredItems(shownLoad, state.mediaId, ui, filteredArrival, onRetry = model::retrySearch) {
                            NoMatch(model, searched.orEmpty(), filter, null, onSearch = ::submit)
                        }
                    }
                }
                else -> {
                    landingItems(landing, model, ui, onSearch = ::submit)
                    browseItems(browse, ui)
                }
            }
        }
        // Under glass, a solid wash for the title as it goes up behind the clock. It is enough once the field sticks
        // too: the band would end in a line beside the field, over what shows through that.
        val glass = isGlass()
        if (glass) {
            val scrolled by remember { derivedStateOf { list.headerScroll() > 0f } }
            ClockWash(scrolled)
        }
        // Once the field sticks, the page's color fills the band above it, so the title scrolling
        // away never shows between the status bar and the field.
        val band by animateFloatAsState(if (stuck) 1f else 0f, LocalMotion.current.fadeTween(220, ColorEase), label = "band")
        if (band > 0f && !glass) {
            val theme = Ytm.theme
            Box(Modifier.fillMaxWidth().height(statusTop + 4.dp + 24.dp).graphicsLayer { alpha = band }.drawBehind { drawPageVeil(theme, 0f to 1f, 1f to 1f) })
        }
        SearchField(
            state = field,
            stuck = stuck,
            onSearch = { submit(field.text.toString()) },
            onListen = {
                keyboard?.hide()
                focusManager.clearFocus()
                ui.openRecognize(model)
            },
            onClear = {
                field.clearText()
                model.clearResults()
                fieldFocusable = true
                focus.requestFocus()
            },
            modifier = Modifier
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent(PointerEventPass.Initial)
                            fieldFocusable = true
                        }
                    }
                }
                .focusProperties { canFocus = fieldFocusable }
                .focusRequester(focus),
            outer = Modifier.graphicsLayer { translationY = fieldTop },
        )
    }
}

/** How tall the search field is; Material's is taller. */
@Composable
private fun searchHeight(): Dp = if (LocalSpec.current.style == LookStyle.Material) 56.dp else 48.dp

@Composable
private fun SearchField(state: TextFieldState, stuck: Boolean, onSearch: () -> Unit, onListen: () -> Unit, onClear: () -> Unit, modifier: Modifier, outer: Modifier) {
    val motion = LocalMotion.current
    // Once the page scrolls under it, the field turns solid and casts the mockup's shadow (0 10 26 -12).
    val lift by animateFloatAsState(if (stuck) 1f else 0f, motion.fadeTween(220, ColorEase), label = "fieldLift")
    val style = LocalSpec.current.style
    val material = style == LookStyle.Material
    val height = searchHeight()
    val words = if (material) 16.sp else 15.sp
    val shape = Ytm.corners.button(height / 2)
    val base = Ytm.search
    val solid = Ytm.menu
    val shadow = Ytm.shadow(0.5f)
    val drawn = when (style) {
        LookStyle.Aeri -> Modifier.easedShadow(shape, radius = 26.dp, spread = (-12).dp, offset = DpOffset(0.dp, 10.dp)) { shadow.copy(alpha = shadow.alpha * lift) }
            .blockPointers()
            .clip(shape)
            .drawBehind { drawRect(lerp(base, solid, lift)) }
            .border(1.dp, Ytm.line, shape)
        LookStyle.Material -> Modifier.blockPointers().clip(shape).background(base)
        LookStyle.Glass -> Modifier.floatingGlass(shape).blockPointers()
    }
    Row(
        outer.padding(horizontal = 16.dp).fillMaxWidth().height(height).then(drawn)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(if (material) 24.dp else 20.dp))
        Spacer(Modifier.width(if (material) 14.dp else 10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            val scope = rememberCoroutineScope()
            val hint = stringResource(R.string.search_hint)
            if (state.text.isEmpty()) {
                // The field itself carries the words for accessibility (below): this is only drawn.
                Text(hint, color = Ytm.dim, fontSize = words, maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
            }
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = words),
                cursorBrush = SolidColor(Ytm.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { onSearch() },
                // A hardware keyboard's Enter searches too.
                modifier = modifier.fillMaxWidth().semantics { contentDescription = hint }.onPreviewKeyEvent {
                    val enter = it.key == Key.Enter || it.key == Key.NumPadEnter
                    // After the key event is done, or clearing focus inside it does not stick.
                    if (enter && it.type == KeyEventType.KeyUp) scope.launch { onSearch() }
                    enter
                },
            )
        }
        if (state.text.isNotEmpty()) {
            IconButton(Icons.Close, stringResource(R.string.clear_search), onClick = onClear, size = 40.dp, iconSize = 20.dp)
        } else {
            IconButton(LyricsIcons.Listen, stringResource(R.string.recognize), onClick = onListen, size = 40.dp, iconSize = 20.dp)
        }
    }
}

private fun LazyListScope.suggestionItems(s: Suggestions?, onTerm: (String) -> Unit, onFill: (String) -> Unit, onHit: (Card) -> Unit, onHitMenu: (Card) -> Unit) {
    if (s == null) return
    items(s.terms, contentType = { "term" }) { t ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onTerm(t.text) }.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(14.dp))
            Text(t.text, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(Icons.Fill, stringResource(R.string.use_suggestion), onClick = { onFill(t.text) }, size = 40.dp, iconSize = 18.dp)
        }
    }
    items(s.hits, contentType = { "hit" }) { c ->
        Row(
            // A long press opens its menu (a song's, or an album's or artist's), as everywhere else.
            Modifier.fillMaxWidth().heightIn(min = 64.dp).combinedClickable(onLongClick = { onHitMenu(c) }) { onHit(c) }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(c.thumbs, 48.dp, Modifier.size(48.dp), if (c.round) CircleShape else Ytm.corners.thumb(10))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(cardLine(c, withKind = true), color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/**
 * What a link in the field does when opened: Play this song (with the song's cover and name once
 * it is looked up), Open this album, playlist or artist, or Open link. One from another music
 * service: find its song or album here, or import the playlist.
 */
@Composable
private fun LinkRow(model: AppModel, link: AppLink, onOpen: () -> Unit) {
    val yt = (link as? AppLink.Yt)?.link
    val elsewhere = (link as? AppLink.Elsewhere)?.link
    val song = yt as? YtLink.Song
    // The song the link names, for its cover and name; the row says what it does until then.
    val preview by produceState<Track?>(null, song?.id) {
        value = if (song == null) null else try { model.lookup.song(song.id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    }
    val label = stringResource(
        when {
            link is AppLink.Jam -> R.string.jam
            song != null -> R.string.link_play_song
            yt is YtLink.Page && yt.target is Target.Album -> R.string.link_open_album
            yt is YtLink.Page && yt.target is Target.Playlist -> R.string.link_open_playlist
            yt is YtLink.Page && yt.target is Target.Artist -> R.string.link_open_artist
            elsewhere is ElsewhereLink.SpotifyAlbum || elsewhere is ElsewhereLink.AppleAlbum -> R.string.elsewhere_album
            elsewhere is ElsewhereLink.SpotifyPlaylist -> R.string.elsewhere_playlist
            elsewhere != null && elsewhere !is ElsewhereLink.Short -> R.string.elsewhere_song
            else -> R.string.link_open
        },
    )
    val icon = when {
        link is AppLink.Jam -> Icons.Users
        song != null -> Icons.Play
        yt is YtLink.Page && yt.target is Target.Album -> Icons.Disc
        yt is YtLink.Page && yt.target is Target.Playlist -> Icons.ListMusic
        yt is YtLink.Page && yt.target is Target.Artist -> Icons.User
        else -> Icons.Link
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = label, onClick = onOpen).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val t = preview
        if (t != null) {
            Cover(t.thumbs, 48.dp, Modifier.size(48.dp), Ytm.corners.thumb(10))
        } else {
            Box(Modifier.size(48.dp).clip(Ytm.corners.thumb(10)).background(Ytm.surface2), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(22.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t?.title ?: label, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (t != null) listOf(label, t.artistLine).filter { it.isNotEmpty() }.joinToString(" · ") else "", color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** How the results rise in: longer and from further down than a page's rows. */
private val RISE = Entrance(ms = 340, rise = 18.dp)

/** Everything found, kind by kind; [none] when that is nothing. */
private fun LazyListScope.resultItems(r: SearchResults, playing: String?, ui: Ui, cascade: Cascade, none: @Composable () -> Unit) {
    val player = ui.player
    var block = 0
    fun next(): Modifier = Modifier.cascade(cascade, block++)
    // Rows of songs come in one after the other.
    fun songs(l: List<Track>) {
        val first = block
        block += l.size
        itemsIndexed(l, contentType = { _, _ -> "song" }) { i, t -> Box(Modifier.cascade(cascade, first + i)) { SongRow(t, t.id == playing, onClick = { player.play(t) }) } }
    }
    if (r.isEmpty) {
        item(key = "none") { Box(Modifier.cascade(cascade, 0)) { none() } }
        return
    }
    r.top?.let { top -> val m = next(); item { Box(m) { TopResult(top, onLongClick = { ui.openCardMenu(top) }) { openCard(top, ui, null) } } } }
    if (r.songs.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.songs), m.padding(top = 16.dp, bottom = 4.dp)) }
        songs(r.songs.take(6))
    }
    if (r.artists.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.artists), m.padding(top = 20.dp, bottom = 10.dp)) }
        item { Box(m) { CardRow(r.artists, withKind = true) { c, o -> openCard(c, ui, o) } } }
    }
    if (r.albums.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.albums), m.padding(top = 20.dp, bottom = 10.dp)) }
        item { Box(m) { CardRow(r.albums, withKind = true) { c, o -> openCard(c, ui, o) } } }
    }
    if (r.playlists.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.playlists), m.padding(top = 20.dp, bottom = 10.dp)) }
        item { Box(m) { CardRow(r.playlists, withKind = true) { c, o -> openCard(c, ui, o) } } }
    }
    if (r.videos.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.videos), m.padding(top = 20.dp, bottom = 4.dp)) }
        songs(r.videos.take(6))
    }
    if (r.podcasts.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.podcasts), m.padding(top = 20.dp, bottom = 10.dp)) }
        item { Box(m) { CardRow(r.podcasts, withKind = true) { c, o -> openCard(c, ui, o) } } }
    }
    if (r.episodes.isNotEmpty()) {
        val m = next()
        item { SectionTitle(stringResource(R.string.episodes), m.padding(top = 20.dp, bottom = 4.dp)) }
        songs(r.episodes.take(6))
    }
}

/** The hero result: an artist the query names, else the first song. */
@Composable
private fun TopResult(c: Card, onLongClick: () -> Unit, onClick: () -> Unit) {
    val shape = Ytm.corners.card(28)
    val label = kindWord(c.kind) ?: stringResource(
        when (c.target) {
            is Target.Artist -> R.string.kind_artist
            is Target.Album -> R.string.kind_album
            is Target.Playlist -> R.string.kind_playlist
            is Target.Song -> R.string.kind_song
        },
    )
    Box(Modifier.padding(16.dp).fillMaxWidth().height(200.dp).clip(shape).background(Ytm.surface).combinedClickable(onLongClick = onLongClick, onClick = onClick)) {
        // A wide card: a dark frame drawn into a square cover would show as bars at its sides.
        // Kept for the glass of the button over it, in the look that has glass.
        val kept = rememberGlassLayer()
        Box(Modifier.fillMaxSize().glassSource(kept)) {
            CoverPx(c.thumbs, coverPx(windowWidth() - 32.dp), Modifier.fillMaxSize(), shape, trimEdges = true)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Black.copy(alpha = 0.15f), 1f to Color.Black.copy(alpha = 0.85f))))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 18.dp, end = 80.dp, bottom = 18.dp)) {
            Box(Modifier.clip(Ytm.corners.button(12)).background(Color.Black.copy(alpha = 0.46f)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(label.uppercase(LocalConfiguration.current.locales[0]), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
            }
            Spacer(Modifier.height(8.dp))
            Text(c.title, color = Color.White, fontSize = 26.sp, lineHeight = 1.05.em, letterSpacing = (-0.035).em, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (c.detail.isNotEmpty()) {
                Text(c.detail, color = Color.White.copy(alpha = 0.86f), fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (c.target is Target.Song) {
            val glass = isGlass()
            Box(
                Modifier.align(Alignment.BottomEnd).padding(18.dp).size(48.dp).then(if (glass) Modifier.coverGlass(kept) else Modifier.clip(CircleShape).background(Ytm.accent)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Play, contentDescription = stringResource(R.string.play), tint = if (glass) Color.White else Ytm.onAccent, modifier = Modifier.size(24.dp))
            }
        }
    }
}
