package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.HideIcons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.hideArtist
import io.github.grapedjuice.ytmrs.ui.tight

/** Settings › Hidden songs and artists. */
internal val hiddenSection = SettingsSection(
    page = SettingsPage.Hidden,
    group = R.string.grp_content,
    icon = HideIcons.EyeOff,
    title = R.string.set_hidden,
    detail = { hiddenCount(it) },
    words = "hidden songs artists hide unhide block content",
) { HiddenPage(it) }

/** How many songs and artists are hidden, for the second line in a search. */
@Composable
private fun hiddenCount(model: AppModel): String {
    val hidden by model.services.hidden.state.collectAsState()
    val n = hidden.songs.size + hidden.artistList().size
    return if (n == 0) stringResource(R.string.set_hidden_detail) else n.toString()
}

@Composable
private fun HiddenPage(model: AppModel) {
    val ui = LocalUi.current
    val store = model.services.hidden
    val hidden by store.state.collectAsState()
    val artists = remember(hidden) { hidden.artistList() }
    val songs = remember(hidden) { hidden.songList() }
    Column {
        HiddenList(stringResource(R.string.hidden_artists), stringResource(R.string.hidden_artists_none), artists) { ui.hideArtist(listOf(it.id!!), it.name, false) }
        HiddenList(stringResource(R.string.hidden_songs), stringResource(R.string.hidden_songs_none), songs) {
            val before = hidden
            store.showSong(it.id!!)
            ui.toast(ui.string(R.string.toast_unhidden, it.name), { store.replace(before) })
        }
        Note(stringResource(R.string.hidden_note))
    }
}

/** What is hidden, each with a button that shows it again; [none] when nothing is. */
@Composable
private fun HiddenList(title: String, none: String, list: List<Link>, onShow: (Link) -> Unit) {
    Group(title) {
        if (list.isEmpty()) {
            Text(none, color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.padding(14.dp))
        }
        list.forEachIndexed { i, l ->
            if (i > 0) Divider()
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 10.dp, top = 5.dp, bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(l.name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 10.dp))
                val label = stringResource(R.string.unhide_name, l.name)
                Box(Modifier.semantics(mergeDescendants = true) { contentDescription = label; onClick { onShow(l); true } }) {
                    Box(Modifier.clearAndSetSemantics {}) { SheetButton(stringResource(R.string.unhide), filled = false, enabled = true) { onShow(l) } }
                }
            }
        }
    }
}
