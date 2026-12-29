package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.crossfade
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ArtistPage
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.coverUrl
import io.github.grapedjuice.ytmrs.ui.glass.glassPane
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.home.pinAction

/**
 * An artist: the photo edge to edge under the status bar, fading into the background all pages share
 * from its middle down, the name over it, then Top songs and the shelves.
 */
@Composable
fun ArtistScreen(entry: Entry, route: Route.Artist, model: AppModel) {
    val ui = LocalUi.current
    val src = remember(route.id) { model.pages.artist(route.id) }
    val load by src.state.collectAsState()
    val page = (load as? Load.Ready)?.value
    val filter = LocalContentFilter.current
    val shown = remember(page, filter) { page?.let { filter.forArtist(it).artist(it) } }
    val online by model.services.online.collectAsState()
    val kept = downloadedArtist(load, online, route.id, route.name, route.thumbs)
    ReloadWhenBack(load is Load.Failed) { src.load() }
    // With no network: the artist's songs and albums that are on the phone.
    if (kept != null) {
        CollectionScreen(entry, kept.title, route.thumbs, kept, Load.Ready(Unit), hasMore = false, failedMore = false, busy = false, onMore = {}, onRetry = { src.load() })
        return
    }
    val arrival = rememberArrival(page != null)
    val latest = remember(shown) { shown?.let { LatestRelease.of(it) } }
    val history = rememberArtistHistory(model.services.listening, page)
    // Hidden from a song's menu, which knows only one of their ids: the others go too.
    androidx.compose.runtime.LaunchedEffect(page, filter.hidden) {
        if (page == null || !filter.hiddenArtist(page)) return@LaunchedEffect
        val ids = ContentFilter.idsOf(page)
        if (!ids.all(filter.hidden::artist)) ui.player.hidden.setArtist(ids, page.name, true)
    }
    YtmTheme(rememberCoverTokens(page?.banner?.let { coverUrl(it, 120) }, app = Ytm.theme.to)) {
        val list = rememberLazyListState()
        val pull = rememberTopPull(list)
        val state by ui.player.state.collectAsState()
        val name = page?.name ?: route.name.orEmpty()
        val playAnchor = remember { Anchor() }
        val nameAnchor = remember { Anchor() }
        val barPx = with(LocalDensity.current) { (statusTop() + 52.dp).toPx() }
        val clockPx = with(LocalDensity.current) { statusTop().toPx() }
        val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
        val collapsed by remember { derivedStateOf { list.scrolledPast(nameAnchor.bottom(), barPx) } }
        val underClock by remember { derivedStateOf { list.underClock(nameAnchor, clockPx) } }
        val fplay by remember { derivedStateOf { list.scrolledPast(playAnchor.top(), barPx) } }
        val play = { play(ui, page, shuffle = false) }
        // The clock's and the battery's icons go with the photo under them: the tapped card's until the page's own is there.
        var photoIn by remember(page?.bannerUrl) { mutableStateOf(false) }
        val ofCard = rememberCoverTop(coverUrl(route.thumbs, 256)?.let { UnderBar.OneCover(it) })
        val ofPage = rememberCoverTop(page?.bannerUrl?.takeIf { photoIn }?.let { UnderBar.OneCover(it) })
        val width = windowWidth().value
        val barTall = statusTop().value
        val behind = remember(ofCard, ofPage, width, barTall) {
            val above = (PHOTO - HERO).value / 2f
            (ofPage ?: ofCard)?.let { top -> BehindBar { _ -> top.ends(width, PHOTO.value, above, above + barTall, lean = if (ofPage != null) PHOTO_LEAN else 0f) } }
        }
        CoverBarIcons(entry.key, list, behind) { scrolled }
        val own = Ytm.light
        val shade = remember(behind, own) { behind?.let { BarShade.of(it, own) } }
        Box(Modifier.fillMaxSize()) {
            PulledList(list, pull) {
                item(key = "hero") {
                    Hero(page, load is Load.Loading, arrival, name, route.thumbs, list, pull, shade, nameAnchor, playAnchor, onPhoto = { photoIn = true }, onPlay = play)
                }
                when {
                    page != null -> artistBody(shown ?: page, latest, history, state.mediaId, ui, filter.forArtist(page), arrival)
                    load is Load.Failed -> item(key = "failed") { Failed((load as Load.Failed).message, onRetry = { src.load() }) }
                    else -> skeletonItem { ArtistSkeleton() }
                }
            }
            GlassHeader(name, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = page?.let { p -> { ui.openActions(artistMenu(ui, p)) } }, underClock = underClock)
            DockFade()
            FloatingPlay(fplay && page != null, stringResource(R.string.play), onClick = play)
        }
    }
}

private fun play(ui: Ui, page: ArtistPage?, shuffle: Boolean) {
    ui.playArtist(page ?: return, shuffle)
}

private fun radio(ui: Ui, p: ArtistPage) = ui.artistRadio(p)

private fun artistMenu(ui: Ui, p: ArtistPage): ActionMenu = ActionMenu(
    title = p.name,
    subtitle = audience(ui, p).orEmpty(),
    thumbs = p.banner,
    round = true,
    actions = listOfNotNull(
        Action(Icons.Play, ui.string(R.string.play), part = MenuPart.Top) { play(ui, p, shuffle = false) },
        Action(Icons.Shuffle, ui.string(R.string.shuffle), part = MenuPart.Top) { play(ui, p, shuffle = true) },
        Action(Icons.Radio, ui.string(R.string.start_radio), part = MenuPart.Top) { radio(ui, p) },
        // An uploaded artist's page is the account's own: no link to share.
        if (io.github.grapedjuice.ytmrs.innertube.Uploads.isArtist(p.id)) null else Action(Icons.Share, ui.string(R.string.share), part = MenuPart.Top) { ui.shareLink(p.name, "https://music.youtube.com/channel/${p.channelId ?: p.id}") },
        ui.pinAction(Card(p.name, "", p.banner, Target.Artist(p.id), round = true, kind = ItemKind.Artist)),
        hideArtistAction(ui, p),
    ),
)

/** How tall the hero is, and the photo, which runs past it as far above as below. */
private val HERO = 470.dp
private val PHOTO = 510.dp

/** Where the page's own photo is cut off: more at its bottom than at its top. */
private const val PHOTO_LEAN = -0.4f

@Composable
private fun Hero(page: ArtistPage?, loading: Boolean, arrival: Cascade, name: String, thumbs: List<Thumb>, list: LazyListState, pull: TopPull, shade: BarShade?, nameAnchor: Anchor, playAnchor: Anchor, onPhoto: () -> Unit, onPlay: () -> Unit) {
    val ui = LocalUi.current
    val top = statusTop()
    val theme = Ytm.theme
    Column(Modifier.fillMaxWidth().onPlaced {
        nameAnchor.item = it
        playAnchor.item = it
    }) {
        // The fade into the page belongs to the hero, which stays put: the photo slides under it,
        // so the hero's bottom is always faded out to the background, at any scroll.
        Box(
            Modifier.growsWith(pull, HERO).fillMaxWidth().height(HERO).clipToBounds()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.verticalGradient(
                            0.42f to Color.Black, 0.66f to Color.Black.copy(alpha = 0.38f), 0.84f to Color.Black.copy(alpha = 0.1f), 1f to Color.Transparent,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                },
        ) {
            // The photo runs 40 past the hero, drifts down slower than the page and grows a
            // little as it scrolls, and fades out from 58% of its height to 94%.
            val photo = Modifier.fillMaxWidth().requiredHeight(PHOTO).align(Alignment.TopCenter)
                .graphicsLayer {
                    val y = list.headerScroll().coerceAtMost(3000f)
                    val t = (y / 420.dp.toPx()).coerceIn(0f, 1f)
                    translationY = y * 0.45f
                    val s = 1f + 0.06f * t
                    scaleX = s
                    scaleY = s
                    transformOrigin = TransformOrigin(0.5f, 0f)
                    alpha = 1f - 0.55f * t
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Black, 0.58f to Color.Black, 0.94f to Color.Transparent), blendMode = BlendMode.DstIn)
                }
            // The tapped card's photo (already loaded) at once, under the page's own until it arrives.
            val hidden = LocalHideCovers.current
            if (thumbs.isNotEmpty() && !hidden) {
                CoverPx(thumbs, 256, photo, RectangleShape)
                CoverPx(thumbs, 544, photo, RectangleShape, overlay = true)
            }
            // Over the card's photo the banner (another crop of it) replaces it in one step: a
            // crossfade would show both crops at once. With nothing under it, it fades in.
            val context = androidx.compose.ui.platform.LocalContext.current
            val seeded = thumbs.isNotEmpty()
            val banner = page?.bannerUrl.takeUnless { hidden }
            val bannerRequest = remember(banner, seeded) {
                banner?.let { coil3.request.ImageRequest.Builder(context).data(it).apply { if (seeded) crossfade(false) }.build() }
            }
            RetryImage { failed ->
            AsyncImage(
                model = bannerRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = BiasAlignment(0f, PHOTO_LEAN),
                onSuccess = { onPhoto() },
                onError = { failed() },
                modifier = photo,
            )
            }
            // What the status bar's icons need under them.
            val shaded by animateFloatAsState(shade?.strength ?: 0f, LocalMotion.current.fadeTween(300, ColorEase), label = "barShade")
            Box(Modifier.fillMaxWidth().height(top + CoverFade.SHADE_BELOW.dp).drawBehind { drawBarShade(top, shade?.dark == true, shaded) })
        }
        // The name sits 140 up into the hero.
        Column(Modifier.pullUp(140)) {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(
                    name, color = Ytm.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = uiFont,
                        fontSize = 40.sp, fontWeight = lookWeight(FontWeight.ExtraBold), letterSpacing = lookSpacing((-0.04).em), lineHeight = 1.02.em,
                        shadow = Shadow(Ytm.bg.copy(alpha = 0.6f), blurRadius = 18f * LocalDensity.current.density, offset = androidx.compose.ui.geometry.Offset(0f, 1f)),
                    ),
                    modifier = Modifier.onPlaced { nameAnchor.target = it },
                )
                val meta = page?.let { audience(ui, it) }
                if (!meta.isNullOrEmpty()) Text(meta, color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.cascade(arrival, 0).padding(top = 6.dp))
                // As tall as the line to come.
                if (page == null && loading) Skeleton(Modifier.height(30.dp).padding(top = 12.dp)) { Bone(Modifier.size(width = 150.dp, height = 12.dp)) }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val subs by ui.library.subscriptions.collectAsState()
                val channel = page?.channelId ?: page?.id
                val subscribed = channel?.let { subs[it] } ?: (page?.subscribed == true)
                // Nothing to subscribe to on an uploaded artist's page.
                if (!io.github.grapedjuice.ytmrs.innertube.Uploads.isArtist(page?.id ?: "")) SubscribeButton(enabled = page != null, subscribed = subscribed) {
                    if (channel == null) return@SubscribeButton
                    if (!ui.library.signedIn) {
                        ui.toast(ui.string(R.string.subscribe_needs_sign_in))
                        return@SubscribeButton
                    }
                    ui.library.setSubscribed(channel, !subscribed) { ui.toast(ui.string(it)) }
                    ui.toast(ui.string(if (subscribed) R.string.toast_unsubscribed else R.string.toast_subscribed, name))
                }
                Spacer(Modifier.weight(1f))
                IconButton(Icons.Radio, stringResource(R.string.start_radio), { page?.let { radio(ui, it) } }, iconSize = 22.dp, enabled = page != null, tonal = true)
                IconButton(Icons.Shuffle, stringResource(R.string.shuffle), { play(ui, page, shuffle = true) }, iconSize = 22.dp, enabled = page != null, tonal = true)
                Spacer(Modifier.width(4.dp))
                val label = stringResource(R.string.play_name, name)
                val glass = isGlass()
                val press = remember { MutableInteractionSource() }
                // In Material You it is the box that the floating Play is.
                val drawn = when (LocalSpec.current.style) {
                    LookStyle.Aeri -> Modifier.easedShadow(CircleShape, radius = 24.dp, spread = (-12).dp, offset = DpOffset(0.dp, 12.dp), playShadow())
                        .clip(CircleShape).tokenBackground(theme) { it.accent }
                    LookStyle.Material -> Modifier.clip(RoundedCornerShape(16.dp)).tokenBackground(theme) { it.accent }
                    LookStyle.Glass -> Modifier.glassPane(CircleShape, press) { it.accent }
                }
                Box(
                    Modifier.onPlaced { playAnchor.target = it }.size(48.dp).then(drawn)
                        .clickable(press, if (glass) null else LocalIndication.current, enabled = page != null, onClick = onPlay)
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Play, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(22.dp))
                }
            }
        }
    }
}

/**
 * Subscribe: an outline pill, filled once subscribed. Signed out a tap says it needs an
 * account.
 */
@Composable
private fun SubscribeButton(enabled: Boolean, subscribed: Boolean, onClick: () -> Unit) {
    val shape = Ytm.corners.button(18)
    val glass = isGlass()
    val press = remember { MutableInteractionSource() }
    val drawn = if (glass) {
        Modifier.glassPane(shape, press) { if (subscribed) it.chipSelBg else it.surface }
    } else {
        Modifier.clip(shape).then(if (subscribed) Modifier.background(Ytm.chipSelBg) else Modifier.border(1.5.dp, Ytm.line2, shape))
    }
    Box(
        Modifier.heightIn(min = 36.dp).then(drawn)
            .clickable(press, if (glass) null else LocalIndication.current, enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(if (subscribed) R.string.subscribed else R.string.subscribe),
            color = if (subscribed) Ytm.chipSelFg else Ytm.text, style = tight(13.5.sp, lookWeight(FontWeight.Bold)),
        )
    }
}

/** The line under the name: the monthly audience, else the subscribers. */
private fun audience(ui: Ui, p: ArtistPage): String? = p.monthlyAudience ?: subscribers(ui, p)

/** The subscribers, which the page can write as a bare count ("73K"): that then gets its word. */
private fun subscribers(ui: Ui, p: ArtistPage): String? {
    val subs = p.subscribersText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val bare = subs.none { it.isLetter() && it.uppercaseChar() !in "KMB" }
    return if (bare) ui.plural(R.plurals.subscribers_count, if (subs == "1") 1 else 2, subs) else subs
}

/** Lays the node out [dp] higher, taking that much less room. */
private fun Modifier.pullUp(dp: Int): Modifier = layout { m, c ->
    val p = m.measure(c)
    val up = dp.dp.roundToPx()
    layout(p.width, (p.height - up).coerceAtLeast(0)) { p.place(0, -up) }
}

/** The latest release, Top songs, what was heard of them on this phone, then the artist's shelves in the order the page has them. */
private fun androidx.compose.foundation.lazy.LazyListScope.artistBody(
    p: ArtistPage, latest: LatestRelease?, history: ArtistHistory?, playing: String?, ui: Ui, filter: ContentFilter, arrival: Cascade,
) {
    val artist = Link(p.name, p.channelId ?: p.id)
    var block = 1
    if (latest != null) {
        val m = Modifier.cascade(arrival, block++)
        item(key = "latest") { LatestCard(latest, m) }
    }
    if (p.topSongs.isNotEmpty()) {
        val m = Modifier.cascade(arrival, block++)
        item(key = "top") {
            Column(m) {
                OpenTitle(
                    stringResource(R.string.top_songs), Modifier.padding(top = if (latest != null) 20.dp else 0.dp, bottom = 2.dp),
                    onClick = p.topSongsMore?.let { ref -> { ui.go(routeForMore(ref, ui.string(R.string.top_songs_of, p.name), artist)) } },
                )
                TopSongs(p, playing, filter)
            }
        }
    }
    if (history != null) {
        val m = Modifier.cascade(arrival, block++)
        item(key = "you") {
            Column(m) {
                SectionTitle(stringResource(R.string.artist_and_you), Modifier.padding(top = 20.dp, bottom = 10.dp))
                ArtistHistoryCard(history, filter)
            }
        }
    }
    for (s in p.shelves) {
        if (s.cards.isEmpty()) continue
        val m = Modifier.cascade(arrival, block++)
        item(key = "sh-${s.kind}-${s.title}", contentType = "cards") {
            Column(m) {
                SectionTitle(s.title, Modifier.padding(top = 24.dp, bottom = 10.dp)) {
                    s.more?.let { ref -> MorePill { ui.go(routeForMore(ref, "${p.name} · ${s.title}", artist)) } }
                }
                CardRow(s.cards) { c, o -> openCard(c, ui, o) }
            }
        }
    }
    // About, last: the subscribers and views, then the description, three lines until tapped.
    val desc = p.description?.trim()?.takeIf { it.isNotEmpty() }
    val stats = listOfNotNull(subscribers(ui, p), p.views?.trim()?.takeIf { it.isNotEmpty() }).joinToString(" · ")
    if (desc != null || stats.isNotEmpty()) {
        val m = Modifier.cascade(arrival, block++)
        item(key = "about") {
            Column(m) {
                SectionTitle(stringResource(R.string.about_artist), Modifier.padding(top = 24.dp))
                if (stats.isNotEmpty()) {
                    Text(stats, color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp))
                }
                if (desc != null) Description(desc)
            }
        }
    }
    if (p.topSongs.isEmpty() && p.shelves.all { it.cards.isEmpty() } && desc == null && stats.isEmpty()) {
        item(key = "empty") { NoSongs(Icons.User, stringResource(R.string.artist_empty), stringResource(R.string.artist_empty_line)) }
    }
}
