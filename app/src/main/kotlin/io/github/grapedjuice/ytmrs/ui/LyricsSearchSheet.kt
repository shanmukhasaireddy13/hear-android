package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsFile
import io.github.grapedjuice.ytmrs.innertube.LyricsLength
import io.github.grapedjuice.ytmrs.innertube.TitleClean
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Looks lyrics up by hand for [track]. */
fun Ui.openLyricsSearch(track: Track) = openSheet { LyricsSearchSheet(this@openLyricsSearch, track) }

/** [track]'s lyrics are these from now on; the toast can take that back. */
internal fun Ui.useLyrics(videoId: String, found: Lyrics) {
    val undo = lyrics.use(videoId, found)
    toast(string(R.string.lyrics_saved), undo)
}

/** The song's length in ms: its own, or the player's while it is the one playing; 0 when not known. */
private fun Ui.lengthMs(track: Track): Int =
    track.duration?.let { it * 1000 } ?: player.state.value.takeIf { it.mediaId == track.id && it.durationMs > 0 }?.durationMs?.toInt() ?: 0

/** Opens the phone's file picker; the lyrics in the file go to [onLyrics], and a file without any says why. */
@Composable
internal fun rememberLyricsFile(ui: Ui, track: Track, onLyrics: (Lyrics) -> Unit): () -> Unit {
    val done by rememberUpdatedState(onLyrics)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        ui.scope.launch {
            when (val r = ui.lyrics.readFile(uri, ui.lengthMs(track))) {
                null -> ui.toast(ui.string(R.string.lyrics_file_unreadable))
                is LyricsFile.Result.Read -> done(r.lyrics)
                is LyricsFile.Result.Failed -> ui.toast(
                    ui.string(
                        when (r.problem) {
                            LyricsFile.Problem.TooLarge -> R.string.lyrics_file_too_large
                            LyricsFile.Problem.NotText -> R.string.lyrics_file_not_text
                            LyricsFile.Problem.Empty -> R.string.lyrics_file_empty
                        },
                    ),
                )
            }
        }
    }
    return {
        try {
            // Phones know no type for .lrc, so every file can be picked.
            launcher.launch(arrayOf("*/*"))
        } catch (_: ActivityNotFoundException) {
            ui.toast(ui.string(R.string.lyrics_no_file_picker))
        }
    }
}

/** What a search has come to. */
private sealed interface Found {
    data object Idle : Found
    data object Busy : Found
    class Failed(val message: Int) : Found
    class Ready(val lyrics: List<Lyrics>) : Found
}

/**
 * Search lyrics: a title and artist to look for (the song's own to start with), album and length
 * if they help, and what every source has for them. A tap on a result makes it the song's lyrics.
 */
@Composable
private fun LyricsSearchSheet(ui: Ui, track: Track) {
    val (bare, main) = remember(track.id) { TitleClean.lyricsNames(track) }
    val title = rememberTextFieldState(bare)
    val artist = rememberTextFieldState(main)
    val album = rememberTextFieldState(track.album?.name.orEmpty())
    val length = rememberTextFieldState(ui.lengthMs(track).takeIf { it > 0 }?.let { LyricsLength.format(it / 1000) }.orEmpty())
    var found by remember { mutableStateOf<Found>(Found.Idle) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val job = remember { arrayOfNulls<Job>(1) }
    val typedLength = length.text.toString().trim()
    val seconds = LyricsLength.parse(typedLength)
    val ok = title.text.isNotBlank() && (typedLength.isEmpty() || seconds != null)

    fun use(l: Lyrics) {
        ui.closeSheet()
        ui.useLyrics(track.id, l)
    }

    fun search() {
        if (!ok) return
        keyboard?.hide()
        job[0]?.cancel()
        job[0] = scope.launch {
            found = Found.Busy
            found = try {
                Found.Ready(ui.lyrics.search(track.id, title.text.toString(), artist.text.toString(), album.text.toString(), seconds))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Found.Failed(R.string.lyrics_search_failed)
            }
        }
    }

    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.lyrics_search))
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(title, stringResource(R.string.lyrics_search_title), ::search)
            Field(artist, stringResource(R.string.lyrics_search_artist), ::search)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(album, stringResource(R.string.lyrics_search_album), ::search, Modifier.weight(1.6f))
                Field(length, stringResource(R.string.lyrics_search_length), ::search, Modifier.weight(1f), number = true, wrong = typedLength.isNotEmpty() && seconds == null)
            }
        }
        val openFile = rememberLyricsFile(ui, track) { use(it) }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            SheetButton(stringResource(R.string.lyrics_open_file), filled = false, enabled = true, onClick = openFile)
            SheetButton(stringResource(R.string.lyrics_search_go), filled = true, enabled = ok && found != Found.Busy) { search() }
        }
        when (val f = found) {
            Found.Idle -> {}
            Found.Busy -> Row(Modifier.fillMaxWidth().padding(vertical = 22.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                BusyRing(Ytm.dim, 18.dp)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.lyrics_searching), color = Ytm.dim, fontSize = 14.sp)
            }
            is Found.Failed -> SearchNote(stringResource(f.message))
            is Found.Ready -> {
                if (f.lyrics.isEmpty()) SearchNote(stringResource(R.string.lyrics_search_none))
                for (l in f.lyrics) ResultRow(l) { use(l) }
            }
        }
    }
}

@Composable
private fun SearchNote(text: String) {
    Text(text, color = Ytm.dim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp))
}

/** A result: where it is from and how it is timed, and its first lines, to tell whether it is the right song. */
@Composable
private fun ResultRow(lyrics: Lyrics, onClick: () -> Unit) {
    val sung = remember(lyrics) { lyrics.lines.filter { !it.instrumental && it.text.isNotBlank() } }
    Column(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.lyrics_use), onClick = onClick).padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(lyrics.provider.family()), color = Ytm.text, style = tight(15.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(pluralStringResource(R.plurals.lyrics_lines, sung.size, sung.size), color = Ytm.dim, fontSize = 12.5.sp)
            Spacer(Modifier.width(8.dp))
            SyncBadge(lyrics.sync, lyrics.provider, Ytm.text)
        }
        Text(
            sung.take(3).joinToString("\n") { LyricsTiming.lineText(it) }, color = Ytm.dim, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

/** A text field of the search sheet: its name shows in it while it is empty. */
@Composable
private fun Field(state: TextFieldState, name: String, onDone: () -> Unit, modifier: Modifier = Modifier, number: Boolean = false, wrong: Boolean = false) {
    Box(
        modifier.fillMaxWidth().sheetField(Ytm.corners.button(24), high = 48.dp, side = 18.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (state.text.isEmpty()) Text(name, color = Ytm.dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = TextStyle(fontFamily = uiFont, color = if (wrong) Ytm.error else Ytm.text, fontSize = 15.sp),
            cursorBrush = SolidColor(Ytm.accent),
            // A length has a colon in it, which a number pad may not have.
            keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Ascii else KeyboardType.Text, imeAction = ImeAction.Search),
            onKeyboardAction = { onDone() },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = name },
        )
    }
}
