package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.SearchScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A search for [query] that found nothing in [scope], on YT Music under the chip [filter]: the same words
 * spelled right when they can be told ([corrected] is YouTube Music's own word for it), and the other places to look.
 */
@Composable
internal fun NoMatch(model: AppModel, query: String, scope: SearchScope, filter: SearchFilter, corrected: String?, onSearch: (String) -> Unit) {
    val ui = LocalUi.current
    val right by produceState(corrected, query, corrected) { value = corrected ?: model.spelling(query) }
    NoMatchPart(
        query, scope, filter, right, onSearch,
        onFilter = model::setFilter,
        // YT Music with every kind, whichever chip was picked there before.
        onTab = { if (it == SearchScope.Everywhere) model.setFilter(SearchFilter.All) else model.pickTab(it) },
        onLibrary = {
            model.libraryFind.value = query
            ui.nav.select(Tab.Library)
        },
    )
}

/** [NoMatch] as it is drawn, with the [right] spelling when there is one. */
@Composable
internal fun NoMatchPart(
    query: String, scope: SearchScope, filter: SearchFilter, right: String?,
    onSearch: (String) -> Unit, onFilter: (SearchFilter) -> Unit, onTab: (SearchScope) -> Unit, onLibrary: () -> Unit,
) {
    val title = when (scope) {
        SearchScope.Everywhere -> R.string.no_results_for
        SearchScope.Library -> R.string.no_results_in_library
        SearchScope.Uploads -> R.string.no_results_in_uploads
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 22.dp)) {
        Text(
            stringResource(title, query), color = Ytm.text, maxLines = 3, overflow = TextOverflow.Ellipsis,
            style = tight(19.sp, FontWeight.ExtraBold, (-0.025).em),
        )
        right?.let { r ->
            Label(R.string.did_you_mean)
            RightSpelling(r) { onSearch(r) }
        }
        Label(if (right != null) R.string.or_look_in else R.string.look_in)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (scope != SearchScope.Everywhere) {
                for (s in SearchScope.entries) if (s != scope) PlaceChip(s.label()) { onTab(s) }
            } else {
                if (filter != SearchFilter.All) PlaceChip(R.string.look_everywhere) { onFilter(SearchFilter.All) }
                if (filter != SearchFilter.Videos) PlaceChip(R.string.videos) { onFilter(SearchFilter.Videos) }
                if (filter != SearchFilter.Playlists) PlaceChip(R.string.playlists) { onFilter(SearchFilter.Playlists) }
                PlaceChip(R.string.your_library, onLibrary)
            }
        }
    }
}

@Composable
private fun Label(text: Int) = Text(stringResource(text), color = Ytm.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))

/** The search as it was probably meant, on the accent: tapped, it is searched for. */
@Composable
private fun RightSpelling(text: String, onClick: () -> Unit) {
    // Drawn 42 tall (taller with large text), tapped in 48; the press shows on the drawn pill only.
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.minTouchTarget().clickable(interactionSource = press, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            Modifier.heightIn(min = 42.dp).accentBox(Ytm.corners.button(21), press)
                .padding(start = 14.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Search, contentDescription = null, tint = Ytm.onAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, color = Ytm.onAccent, fontSize = 15.sp, fontWeight = lookWeight(FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Another place to look, as a chip. */
@Composable
private fun PlaceChip(label: Int, onClick: () -> Unit) {
    val theme = Ytm.theme
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.minTouchTarget().clickable(interactionSource = press, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 36.dp)
                .chipBox(false, press, Modifier.clip(CircleShape).tokenBackground(theme) { it.chipBg }.indication(press, LocalIndication.current)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(label), color = Ytm.text, fontSize = 13.5.sp, fontWeight = lookWeight(FontWeight.Bold), maxLines = 1)
        }
    }
}

/**
 * What [query] was probably meant to be, going by the suggestions for it: those already here from typing it, else
 * asked for once. Not by past searches, which can have the same mistake in them.
 */
private suspend fun AppModel.spelling(query: String): String? {
    val terms = suggestions.value.takeIf { it.query.trim().equals(query.trim(), ignoreCase = true) }?.terms ?: try {
        withContext(Dispatchers.IO) { services.api.searchSuggestions(query).first }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    }
    return Fuzzy.spelled(query, terms.filter { it.forget == null }.map { it.text })
}
