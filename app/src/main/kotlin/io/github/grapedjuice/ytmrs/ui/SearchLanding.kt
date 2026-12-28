package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Target

/** The listener's own things Search opens with, above Moods & genres. */
@Immutable
internal class Landing(val opened: List<Card>, val recent: List<String>, val artists: List<Card>)

@Composable
internal fun rememberLanding(model: AppModel): Landing {
    val memory = model.searchMemory
    val opened by memory.opened.collectAsState()
    val left by memory.left.collectAsState()
    val played by memory.played.collectAsState()
    val recent by model.recent.collectAsState()
    val remote by model.library.remote.collectAsState()
    val account by model.account.state.collectAsState()
    val changes by model.services.listening.changes.collectAsState()
    val podcasts by model.contentPrefs.podcasts.collectAsState()
    val filter = LocalContentFilter.current
    // The artists the account follows; the ones played most for who follows none. Nothing while the
    // account's are on their way, so one list never turns into the other.
    val followed = when (account) {
        AccountState.SignedOut -> emptyList()
        AccountState.Loading -> null
        is AccountState.SignedIn -> when (val l = remote.artists) {
            is Load.Ready -> l.value
            is Load.Failed -> emptyList()
            Load.Loading -> null
        }
    }
    val byPlays = followed != null && followed.isEmpty()
    LaunchedEffect(byPlays, changes) { if (byPlays) memory.readPlays() }
    return remember(opened, left, played, recent, followed, byPlays, podcasts, filter) {
        val artists = (if (byPlays) played else followed.orEmpty())
            .filter { c -> filter.offers(c) && (c.target as? Target.Artist)?.id !in left }
        Landing(
            opened = opened.mapNotNull(SearchRules::card).filter { filter.offers(it) && (podcasts || it.kind != ItemKind.Podcast) },
            recent = recent,
            artists = artists.take(SearchRules.ARTISTS_MAX),
        )
    }
}

/**
 * Opened lately, Recent searches and Your artists, each there only when it has something. A long
 * press on a thing's card or chip opens its menu, which can take it out.
 */
internal fun LazyListScope.landingItems(l: Landing, model: AppModel, ui: Ui, onSearch: (String) -> Unit) {
    val first = listOf(l.opened.isNotEmpty(), l.recent.isNotEmpty(), l.artists.isNotEmpty()).indexOf(true)
    fun title(at: Int) = Modifier.padding(top = if (at == first) 10.dp else 16.dp, bottom = 10.dp)
    if (l.opened.isNotEmpty()) {
        item(key = "opened-title") { SectionTitle(stringResource(R.string.opened_lately), title(0)) }
        item(key = "opened") {
            CardStrip(l.opened) { c ->
                CardItem(c, onLongClick = { ui.openOpenedMenu(c, model.searchMemory) }, width = 128.dp) { o -> openCard(c, ui, o) }
            }
        }
    }
    if (l.recent.isNotEmpty()) {
        item(key = "recent-title") { SectionTitle(stringResource(R.string.recent_searches), title(1)) }
        item(key = "recent") {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(l.recent, key = { it }) { q -> RecentChip(q, onLongClick = { ui.openRecentMenu(q, model) }) { onSearch(q) } }
            }
        }
    }
    if (l.artists.isNotEmpty()) {
        item(key = "artists-title") { SectionTitle(stringResource(R.string.your_artists), title(2)) }
        item(key = "artists") {
            CardStrip(l.artists) { c -> CardItem(c, onLongClick = { ui.openYourArtistMenu(c, model.searchMemory) }) { o -> openCard(c, ui, o) } }
        }
    }
}

/** A recent search: tapped, it is searched for again. */
@Composable
private fun RecentChip(q: String, onLongClick: () -> Unit, onClick: () -> Unit) {
    val theme = Ytm.theme
    // Drawn 36 tall, tapped in 48 ([minTouchTarget]); the press shows on the drawn chip only.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.height(36.dp).minTouchTarget().combinedClickable(
            interactionSource = press, indication = null,
            onLongClickLabel = stringResource(R.string.more_options), onLongClick = onLongClick, onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(36.dp).widthIn(max = 260.dp)
                .chipBox(false, press, Modifier.clip(CircleShape).tokenBackground(theme) { it.chipBg }.indication(press, LocalIndication.current)).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.History, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(q, color = Ytm.text, fontSize = 13.5.sp, fontWeight = lookWeight(FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A card's own menu with one more row under it: [remove]. */
private fun Ui.openCardMenu(card: Card, remove: Action) {
    openCardMenu(card)
    val menu = actions ?: return
    openActions(ActionMenu(menu.title, menu.subtitle, menu.thumbs, menu.round, menu.actions + remove, menu.art))
}

private fun Ui.openOpenedMenu(card: Card, memory: SearchMemory) = openCardMenu(
    card,
    Action(Icons.Close, string(R.string.remove_from_opened)) {
        val gone = memory.forget(card.target)
        if (gone != null) toast(string(R.string.toast_removed_name, card.title)) { memory.putBack(gone) }
    },
)

private fun Ui.openYourArtistMenu(card: Card, memory: SearchMemory) {
    val id = (card.target as? Target.Artist)?.id ?: return
    openCardMenu(
        card,
        Action(Icons.Close, string(R.string.remove_from_your_artists)) {
            memory.leaveOut(id, true)
            toast(string(R.string.toast_removed_name, card.title)) { memory.leaveOut(id, false) }
        },
    )
}

private fun Ui.openRecentMenu(q: String, model: AppModel) {
    val before = model.recent.value
    openActions(
        ActionMenu(
            q, string(R.string.recent_searches), emptyList(), false,
            listOf(
                Action(Icons.Close, string(R.string.remove_recent)) {
                    model.forget(q)
                    toast(string(R.string.toast_removed_name, q)) { model.restoreRecent(before) }
                },
                Action(Icons.Trash, string(R.string.clear_all)) {
                    model.forgetAll()
                    toast(string(R.string.toast_recent_cleared)) { model.restoreRecent(before) }
                },
            ),
        ),
    )
}
