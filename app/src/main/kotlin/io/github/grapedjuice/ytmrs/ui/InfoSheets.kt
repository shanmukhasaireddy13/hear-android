package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.BrowsePage
import io.github.grapedjuice.ytmrs.innertube.Credit
import io.github.grapedjuice.ytmrs.innertube.Privacy
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.np.formatTime

/** What a song's credits are, as the sheet shows them. */
private sealed interface Credits {
    data object Loading : Credits
    data object Failed : Credits
    data class Loaded(val list: List<Credit>) : Credits
}

/**
 * A song's info, as the desktop app's Song info dialog shows it: its name, artists and length, and
 * the credits YouTube Music keeps for songs (not for videos or uploads), which can be selected and copied.
 */
@Composable
fun SongInfoSheet(ui: Ui, track: Track) {
    // Uploads have no credits to ask for.
    val credits by produceState<Credits>(if (track.uploaded) Credits.Loaded(emptyList()) else Credits.Loading, track.id) {
        if (track.uploaded) return@produceState
        value = try {
            Credits.Loaded(ui.credits(track))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            Credits.Failed
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.song_info))
        SelectionContainer {
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(track.title, color = Ytm.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (track.artistLine.isNotEmpty()) Text(track.artistLine, color = Ytm.dim, fontSize = 13.5.sp, modifier = Modifier.padding(top = 2.dp))
                track.duration?.let { d ->
                    InfoLabel(stringResource(R.string.song_info_duration))
                    Text(formatTime(d * 1000L), color = Ytm.text, fontSize = 14.5.sp)
                }
                SoundLabel(track)
                LoudnessInfo(ui, track)
                when (val c = credits) {
                    Credits.Loading -> Text(stringResource(R.string.loading), color = Ytm.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp))
                    Credits.Failed -> Text(stringResource(R.string.credits_failed), color = Ytm.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp))
                    is Credits.Loaded -> if (c.list.isEmpty()) {
                        // Nothing to say for an upload: it has none to ask for.
                        if (!track.uploaded) Text(stringResource(R.string.credits_none), color = Ytm.dim, fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp))
                    } else {
                        for (credit in c.list) {
                            InfoLabel(credit.role)
                            for (name in credit.names) Text(name, color = Ytm.text, fontSize = 14.5.sp, modifier = Modifier.padding(bottom = 2.dp))
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp), horizontalArrangement = Arrangement.End) {
            SheetButton(stringResource(R.string.done), filled = true, enabled = true) { ui.closeSheet() }
        }
    }
}

@Composable
internal fun InfoLabel(text: String) {
    Text(text, color = Ytm.dim, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 2.dp))
}

/** The Related page of the song playing (the Up next sheet's button): similar songs, playlists and artists. */
@Composable
fun ColumnScope.RelatedSheet(ui: Ui, track: Track, state: PlayerState, modifier: Modifier) {
    var attempt by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val page by produceState<Load<BrowsePage>>(Load.Loading, track.id, attempt) {
        value = Load.Loading
        value = try {
            Load.Ready(ui.related(track))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed(AppModel.messageFor(e))
        }
    }
    Column(modifier.padding(start = 20.dp, end = 12.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.related), color = Ytm.text, style = sheetHeading(24, letterSpacing = -0.03f))
                Text(track.title, color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(Icons.Close, stringResource(R.string.close_queue), onClick = ui::closeSheet)
        }
    }
    when (val l = page) {
        is Load.Loading -> Skeleton {
            TitleBone(Modifier.padding(top = 8.dp, bottom = 10.dp))
            RowBones(4)
            TitleBone(Modifier.padding(top = 8.dp, bottom = 10.dp), share = 0.3f)
            CardBones()
        }
        is Load.Failed -> Failed(l.message, onRetry = { attempt++ })
        is Load.Ready -> {
            val filter = LocalContentFilter.current
            val shelves = remember(l, filter) { filter.shelves(l.value.shelves) }
            if (shelves.isEmpty()) {
                EmptyPage(Icons.ListMusic, stringResource(R.string.page_empty), stringResource(R.string.related_none))
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = sheetBottom() + 20.dp)) {
                    for (s in shelves) shelfItems(s, state.mediaId, top = 8.dp)
                }
            }
        }
    }
}

/**
 * Edit playlist: its name and description, and who can see it. The page does not say who can
 * now, so it is left as it is until one of Private, Unlisted or Public is picked (tap it again to
 * leave it). Save is only there once the name is not empty.
 */
@Composable
fun EditPlaylistSheet(ui: Ui, ask: EditAsk) {
    val name = rememberTextFieldState(ask.title)
    val about = rememberTextFieldState(ask.description)
    var privacy by remember(ask) { mutableStateOf<Privacy?>(null) }
    var cover by remember(ask) { mutableStateOf<CoverChange?>(null) }
    var reading by remember(ask) { mutableStateOf(false) }
    val ok = PlaylistOps.cleanName(name.text.toString()).isNotEmpty() && !reading
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.edit_playlist))
        CoverPick(ui, ask.thumbs, cover, reading, { reading = it }) { cover = it }
        Spacer(Modifier.height(14.dp))
        EditField(stringResource(R.string.playlist_name), name, singleLine = true, limit = PlaylistOps.MAX_NAME)
        Spacer(Modifier.height(10.dp))
        EditField(stringResource(R.string.edit_playlist_description_hint), about, singleLine = false, limit = DESCRIPTION_MAX)
        Text(stringResource(R.string.edit_playlist_visibility), color = Ytm.dim, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 20.dp, top = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((p, label) in listOf(Privacy.Private to R.string.privacy_private, Privacy.Unlisted to R.string.privacy_unlisted, Privacy.Public to R.string.privacy_public)) {
                val on = privacy == p
                val press = remember { MutableInteractionSource() }
                Box(
                    Modifier.heightIn(min = 40.dp).sheetChip(Ytm.corners.button(20), on, press)
                        .clickable(press, indication = null) { privacy = if (on) null else p }.padding(horizontal = 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(stringResource(label), color = if (on) Ytm.chipSelFg else Ytm.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (privacy == null) Text(stringResource(R.string.edit_playlist_visibility_unchanged), color = Ytm.dim, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp))
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { ui.closeSheet() }
            SheetButton(stringResource(R.string.save), filled = true, enabled = ok) {
                ui.closeSheet()
                ask.done(PlaylistOps.cleanName(name.text.toString()), about.text.toString().trim(), privacy, cover)
            }
        }
    }
}

private const val DESCRIPTION_MAX = 5000

@Composable
private fun EditField(hint: String, state: androidx.compose.foundation.text.input.TextFieldState, singleLine: Boolean, limit: Int) {
    Box(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth()
            .sheetField(if (singleLine) Ytm.corners.button(25) else Ytm.corners.panel(20), high = 50.dp, side = 18.dp, up = if (singleLine) 0.dp else 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (state.text.isEmpty()) Text(hint, color = Ytm.dim, fontSize = 15.sp, maxLines = 1)
        BasicTextField(
            state = state,
            lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 2, maxHeightInLines = 5),
            textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 15.sp),
            cursorBrush = SolidColor(Ytm.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = if (singleLine) ImeAction.Next else ImeAction.Default),
            inputTransformation = { if (length > limit) revertAllChanges() },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
