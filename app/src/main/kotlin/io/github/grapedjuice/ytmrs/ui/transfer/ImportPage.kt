package io.github.grapedjuice.ytmrs.ui.transfer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.SignInActivity
import io.github.grapedjuice.ytmrs.SignInSite
import io.github.grapedjuice.ytmrs.player.transfer.ImportProblem
import io.github.grapedjuice.ytmrs.player.transfer.ImportState
import io.github.grapedjuice.ytmrs.player.transfer.ImportStep
import io.github.grapedjuice.ytmrs.player.transfer.ImportTo
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.player.transfer.ListInfo
import io.github.grapedjuice.ytmrs.player.transfer.SpotifyPlaylist
import io.github.grapedjuice.ytmrs.player.transfer.SpotifySignIn
import io.github.grapedjuice.ytmrs.player.transfer.WantedSong
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.ConfirmAsk
import io.github.grapedjuice.ytmrs.ui.GlassHeader
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LineBones
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.NameAsk
import io.github.grapedjuice.ytmrs.ui.PageTitle
import io.github.grapedjuice.ytmrs.ui.PickMark
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SectionTitle
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.Skeleton
import io.github.grapedjuice.ytmrs.ui.TitleBone
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.headerScroll
import io.github.grapedjuice.ytmrs.ui.pageEndPadding
import io.github.grapedjuice.ytmrs.ui.pluralString
import io.github.grapedjuice.ytmrs.ui.settings.Divider
import io.github.grapedjuice.ytmrs.ui.settings.Group
import io.github.grapedjuice.ytmrs.ui.settings.NavRow
import io.github.grapedjuice.ytmrs.ui.settings.Note
import io.github.grapedjuice.ytmrs.ui.settings.Panel
import io.github.grapedjuice.ytmrs.ui.settings.Radio
import io.github.grapedjuice.ytmrs.ui.settings.pick
import io.github.grapedjuice.ytmrs.ui.statusTop
import io.github.grapedjuice.ytmrs.ui.tight
import java.io.IOException

/**
 * Bringing playlists in from other services, one step after the other: what to read, which of
 * its playlists and where to, the search, the songs that aren't certain, and how it went. The
 * [Importer] does the work, whether or not this page is up.
 */
@Composable
internal fun ImportPage(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val app = context.applicationContext
    val importer = model.importer
    val s = importer.state.collectAsState().value
    val account by model.account.state.collectAsState()
    val signedIn = account is AccountState.SignedIn
    val spotify by model.spotify.state.collectAsState()
    val signInToSpotify = { context.startActivity(SignInActivity.intent(context, SignInSite.Spotify)) }
    LaunchedEffect(Unit) {
        model.spotify.load()
        model.services.accountLoaded.await()
        importer.load()
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { from ->
        if (from != null) importer.readFile({ fileName(app, from) }) { app.contentResolver.openInputStream(from) ?: throw IOException("nothing there") }
    }

    val title = stringResource(R.string.import_playlists)
    val list = rememberLazyListState()
    // Each step begins at its top; coming back to one is where it was left.
    var seen by rememberSaveable { mutableStateOf(s.step) }
    LaunchedEffect(s.step) {
        if (seen != s.step) list.scrollToItem(0)
        seen = s.step
    }
    val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
    val collapsed by remember { derivedStateOf { list.headerScroll() > 60f } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = pageEndPadding()) {
            item(key = "title") { PageTitle(title, Modifier.padding(top = statusTop() + 60.dp, bottom = 6.dp)) }
            when (s.step) {
                ImportStep.None -> item(key = "start") {
                    Start(
                        spotify, s.problem, signInToSpotify, openFile = { pick(ui, open, arrayOf("*/*")) },
                        readYours = { importer.readLibrary() },
                        askLink = {
                            ui.askName(
                                NameAsk(
                                    title = ui.string(R.string.import_link_title),
                                    initial = "",
                                    confirm = ui.string(R.string.import_link_read),
                                    hint = R.string.import_link_hint,
                                    maxLength = 2048,
                                    isUrl = true,
                                ) { link ->
                                    if (SpotifyPlaylist.isLink(link)) importer.readLink(link) else ui.toast(ui.string(R.string.import_error_not_a_link))
                                },
                            )
                        },
                        signOut = {
                            model.spotify.signOut()
                            ui.toast(ui.string(R.string.toast_signed_out))
                        },
                        code = s.code,
                    )
                }
                ImportStep.Reading -> item(key = "reading") { ReadingStep(s) { importer.drop() } }
                ImportStep.Picking -> picking(importer, s, signInToSpotify)
                ImportStep.Choosing -> choosing(importer, s, signedIn)
                ImportStep.Searching, ImportStep.Checking, ImportStep.Saving -> item(key = "work") { Work(ui, importer, s) }
                ImportStep.Review -> review(ui, importer, s)
                ImportStep.Done -> done(ui, importer, s)
            }
        }
        GlassHeader(title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = null)
    }
}

// ------------------------------------------------------------------ the steps

/** Where the playlists come from; and why the last try did not work. */
@Composable
internal fun Start(
    spotify: SpotifySignIn.State, problem: ImportProblem?, signIn: () -> Unit, openFile: () -> Unit,
    readYours: () -> Unit, askLink: () -> Unit, signOut: () -> Unit, code: String? = null,
) {
    Column {
        if (problem != null) Words(problemWords(problem, code), strong = true)
        Group(stringResource(R.string.import_spotify)) {
            when {
                // Spotify can want a new sign-in while the old one is still kept.
                problem == ImportProblem.SpotifySignedOut || spotify == SpotifySignIn.State.SignedOut ->
                    NavRow(Icons.LogIn, stringResource(R.string.import_spotify_sign_in), stringResource(R.string.import_spotify_sign_in_detail), onClick = signIn)
                // As high as the row that comes in its place.
                spotify == SpotifySignIn.State.Loading -> Skeleton(Modifier.heightIn(min = 56.dp)) { LineBones(0, Modifier.padding(start = 60.dp, end = 12.dp, top = 13.dp, bottom = 13.dp)) }
                else -> NavRow(Icons.ListMusic, stringResource(R.string.import_spotify_yours), stringResource(R.string.import_spotify_yours_detail), onClick = readYours)
            }
            Divider()
            NavRow(Icons.Link, stringResource(R.string.import_from_spotify), stringResource(R.string.import_from_spotify_detail), onClick = askLink)
            if (spotify == SpotifySignIn.State.SignedIn) {
                Divider()
                NavRow(Icons.LogOut, stringResource(R.string.import_spotify_sign_out), stringResource(R.string.sign_out_detail), chevron = false, onClick = signOut)
            }
        }
        Group(stringResource(R.string.import_files)) {
            NavRow(Icons.Drive, stringResource(R.string.import_from_file), stringResource(R.string.import_from_file_detail), onClick = openFile)
        }
        Note(stringResource(R.string.import_files_note))
    }
}

/** The source being read: its playlists as bones until it is known how many there are. */
@Composable
internal fun ReadingStep(s: ImportState, onCancel: () -> Unit) {
    Column {
        if (s.total > 0) {
            Progress(stringResource(R.string.import_reading_spotify), s.done, s.total)
        } else {
            // Its playlists to pick from, as they will stand here.
            Skeleton {
                TitleBone(Modifier.padding(top = 6.dp, bottom = 4.dp))
                repeat(4) { i -> LineBones(i, Modifier.padding(horizontal = 16.dp, vertical = 13.dp)) }
            }
            Words(stringResource(R.string.import_reading))
        }
        Buttons { SheetButton(stringResource(R.string.cancel), filled = false, enabled = true, onClick = onCancel) }
    }
}

/** The listener's own playlists on Spotify, to pick the ones to read. */
internal fun LazyListScope.picking(importer: Importer, s: ImportState, signIn: () -> Unit) {
    val problem = s.problem
    val again = if (problem == ImportProblem.SpotifySignedOut) signIn else null
    val any = s.picks.any { it.on }
    item(key = "pick") {
        Column {
            if (problem != null) Words(problemWords(problem, s.code), strong = true)
            SectionTitle(stringResource(R.string.import_pick), Modifier.padding(top = 6.dp, bottom = 4.dp), size = 18.sp)
            val who = s.who
            if (!who.isNullOrEmpty()) Words(stringResource(R.string.import_spotify_as, who))
            // At the end of a long list too, but nobody has to go there for them.
            if (again != null || s.picks.size > SCREENFUL) PickButtons(importer, any, again)
            if (s.picks.isEmpty()) {
                Words(stringResource(R.string.import_pick_empty))
            } else {
                val every = s.picks.all { it.on }
                Buttons { SheetButton(stringResource(if (every) R.string.import_pick_none else R.string.import_pick_all), filled = false, enabled = true) { importer.pickAll(!every) } }
            }
        }
    }
    items(s.picks.size, key = { "p:${s.picks[it].list.id}" }) { i ->
        val l = s.picks[i].list
        val count = l.songs?.let { pluralString(R.plurals.songs_count, it, it) }
        ListRow(l.name, listOfNotNull(count, l.owner?.ifEmpty { null }).joinToString(" · "), s.picks[i].on) { importer.pick(l.id) }
    }
    item(key = "picked") { Column(Modifier.padding(top = 14.dp)) { PickButtons(importer, any, again) } }
}

/** Out of the picking, or on with it; [again] signs in once more when Spotify wants that first. */
@Composable
private fun PickButtons(importer: Importer, any: Boolean, again: (() -> Unit)?) {
    Buttons {
        SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { importer.drop() }
        if (again != null) {
            SheetButton(stringResource(R.string.import_spotify_sign_in_again), filled = true, enabled = true, onClick = again)
        } else {
            SheetButton(stringResource(R.string.import_go_on), filled = true, enabled = any) { importer.readPicks() }
        }
    }
}

internal fun LazyListScope.choosing(importer: Importer, s: ImportState, signedIn: Boolean) {
    item(key = "lists") { SectionTitle(stringResource(R.string.import_choose), Modifier.padding(top = 6.dp, bottom = 4.dp), size = 18.sp) }
    items(s.lists.size, key = { "l$it" }) { i ->
        val l = s.lists[i]
        val count = pluralString(R.plurals.songs_count, l.songs, l.songs)
        ListRow(l.name, if (l.whole) stringResource(R.string.import_whole, count) else count, l.chosen) { importer.tick(i) }
    }
    item(key = "to") {
        Column(Modifier.padding(top = 14.dp)) {
            if (signedIn) {
                Group(stringResource(R.string.import_to)) {
                    Radio(stringResource(R.string.import_to_account), stringResource(R.string.import_to_account_detail), s.to == ImportTo.Account, enabled = true) { importer.put(ImportTo.Account) }
                    Divider()
                    Radio(stringResource(R.string.this_phone), stringResource(R.string.import_to_phone_detail), s.to == ImportTo.Phone, enabled = true) { importer.put(ImportTo.Phone) }
                }
            } else {
                Words(stringResource(R.string.import_signed_out))
            }
            Unread(s)
            if (s.songs > 0) Words(stringResource(R.string.import_time, pluralString(R.plurals.songs_count, s.songs, s.songs), minutes(s.songs)))
            Buttons {
                SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { importer.drop() }
                SheetButton(stringResource(R.string.import_find), filled = true, enabled = s.songs > 0) { importer.start() }
            }
        }
    }
}

/** A playlist to import or not: the whole row ticks it. With no [detail] it is the name alone. */
@Composable
private fun ListRow(name: String, detail: String, on: Boolean, onChange: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(on, role = Role.Checkbox) { onChange() }.padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, color = Ytm.dim, fontSize = 12.5.sp)
        }
        Spacer(Modifier.width(12.dp))
        PickMark(on)
    }
}

/** Songs that are in the source and not here, said plainly. */
@Composable
private fun Unread(s: ImportState) {
    if (s.unread == SpotifyPlaylist.UNKNOWN) Words(stringResource(R.string.import_unread), strong = true)
    if (s.unread > 0) Words(stringResource(R.string.import_unread_some, pluralString(R.plurals.songs_count, s.unread, s.unread)), strong = true)
    if (s.missed > 0) Words(pluralString(R.plurals.import_missed, s.missed, number(s.missed)), strong = true)
    if (s.others > 0) Words(pluralString(R.plurals.import_others, s.others, number(s.others)))
    if (s.skipped > 0) Words(pluralString(R.plurals.import_skipped, s.skipped, number(s.skipped)))
}

/** At work, or stopped in the middle of it. */
@Composable
private fun Work(ui: Ui, importer: Importer, s: ImportState) {
    val problem = s.problem
    Column {
        val what = when (s.step) {
            ImportStep.Checking -> R.string.import_checking
            ImportStep.Saving -> R.string.import_saving
            else -> R.string.import_searching
        }
        Progress(stringResource(what), s.done, s.total)
        if (!s.running) Words(if (problem != null) problemWords(problem, s.code) else stringResource(R.string.import_stopped), strong = problem != null)
        Buttons {
            SheetButton(stringResource(R.string.import_drop), filled = false, enabled = true) { askToDrop(ui, importer) }
            if (s.running) {
                SheetButton(stringResource(R.string.import_stop), filled = false, enabled = true) { importer.pause() }
            } else {
                SheetButton(stringResource(R.string.import_go_on), filled = true, enabled = true) { importer.goOn() }
            }
        }
    }
}

private fun LazyListScope.review(ui: Ui, importer: Importer, s: ImportState) {
    item(key = "check") {
        Column {
            SectionTitle(pluralString(R.plurals.import_to_check, s.doubtful.size, number(s.doubtful.size)), Modifier.padding(top = 6.dp, bottom = 4.dp), size = 18.sp)
            Words(stringResource(R.string.import_check_detail))
            if (s.doubtful.any { it.answer.decision == null && it.answer.match != null }) {
                Buttons { SheetButton(stringResource(R.string.import_use_all), filled = false, enabled = true) { importer.useLikeliest() } }
            }
        }
    }
    items(s.doubtful.size, key = { "d${s.doubtful[it].place}" }) { i ->
        val d = s.doubtful[i]
        DoubtRow(d) { ui.openSheet { DoubtSheet(ui, importer, d) } }
    }
    songs(s.missing)
    item(key = "save") {
        Column(Modifier.padding(top = 14.dp)) {
            Buttons {
                SheetButton(stringResource(R.string.import_drop), filled = false, enabled = true) { askToDrop(ui, importer) }
                SheetButton(pluralString(R.plurals.import_save_songs, s.found, number(s.found)), filled = true, enabled = s.found > 0) { importer.save() }
            }
        }
    }
}

private fun LazyListScope.done(ui: Ui, importer: Importer, s: ImportState) {
    item(key = "done") {
        Column {
            SectionTitle(stringResource(R.string.import_done), Modifier.padding(top = 6.dp, bottom = 10.dp), size = 18.sp)
            Unread(s)
        }
    }
    val lists = s.lists.filter { it.chosen }
    items(lists.size, key = { "m$it" }) { i -> Made(ui, lists[i]) }
    songs(s.doubtful.filter { it.answer.track == null }.map { it.song } + s.missing)
    item(key = "again") {
        Column(Modifier.padding(top = 14.dp)) {
            Buttons {
                SheetButton(stringResource(R.string.import_another), filled = false, enabled = true) { importer.drop() }
                SheetButton(stringResource(R.string.done), filled = true, enabled = true) {
                    ui.nav.pop()
                    importer.drop()
                }
            }
        }
    }
}

/** One list and the playlist it became; a very long one became several. */
@Composable
private fun Made(ui: Ui, l: ListInfo) {
    Panel(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        val count = pluralString(R.plurals.import_found_of, l.songs, number(l.found), number(l.songs))
        if (l.made.isEmpty()) {
            Column(Modifier.padding(14.dp)) {
                Text(l.name, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
                Text(stringResource(R.string.import_none_found), color = Ytm.dim, fontSize = 12.5.sp)
            }
        }
        l.made.forEachIndexed { n, id ->
            if (n > 0) Divider()
            val name = if (l.made.size > 1) "${l.name} (${n + 1})" else l.name
            NavRow(Icons.ListMusic, name, count) { ui.go(if (id.startsWith("local-")) Route.LocalPlaylist(id) else Route.Playlist(id, name)) }
        }
    }
}

/** Songs that are not in the playlists: to look for by hand. */
private fun LazyListScope.songs(left: List<WantedSong>) {
    if (left.isEmpty()) return
    item(key = "left") { SectionTitle("${stringResource(R.string.import_not_in)} · ${number(left.size)}", Modifier.padding(top = 18.dp, bottom = 4.dp), size = 18.sp) }
    items(left.size, key = { "n$it" }) { i ->
        Text(
            listOf(left[i].title, left[i].artistLine).filter { it.isNotEmpty() }.joinToString(" · "), color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.35.em,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        )
    }
}

private fun askToDrop(ui: Ui, importer: Importer) =
    ui.ask(ConfirmAsk(ui.string(R.string.import_drop_title), ui.string(R.string.import_drop_body), ui.string(R.string.import_drop)) { importer.drop() })

/** More playlists than this don't fit on a phone's screen at once. */
private const val SCREENFUL = 8

/** About how long looking for [songs] takes: a search or so each, a little apart. */
private fun minutes(songs: Int): Int = ((songs + 119) / 120).coerceAtLeast(1)

// ------------------------------------------------------------------ the parts

@Composable
private fun Words(text: String, strong: Boolean = false) {
    Text(
        text, color = if (strong) Ytm.text else Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.4.em, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
    )
}

/** Buttons at the end of a row; with large text, on more than one. */
@Composable
private fun Buttons(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun Progress(what: String, done: Int, total: Int) {
    val part = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp).semantics(mergeDescendants = true) { progressBarRangeInfo = ProgressBarRangeInfo(part, 0f..1f) }) {
        Text(what, color = Ytm.text, style = tight(15.sp, FontWeight.SemiBold))
        Box(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(6.dp).clip(Ytm.corners.button(3)).background(Ytm.surface2)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(part).background(Ytm.accent))
        }
        Text(stringResource(R.string.import_done_of, number(done), number(total)), color = Ytm.dim, fontSize = 12.5.sp)
    }
}
