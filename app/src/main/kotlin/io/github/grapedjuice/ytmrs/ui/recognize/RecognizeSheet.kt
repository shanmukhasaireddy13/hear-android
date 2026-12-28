package io.github.grapedjuice.ytmrs.ui.recognize

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.recognize.Phase
import io.github.grapedjuice.ytmrs.innertube.recognize.Trouble
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.BusyRing
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.SearchFilter
import io.github.grapedjuice.ytmrs.ui.SectionTitle
import io.github.grapedjuice.ytmrs.ui.SheetButton
import io.github.grapedjuice.ytmrs.ui.SheetTitle
import io.github.grapedjuice.ytmrs.ui.SongRow
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.sheetBottom
import io.github.grapedjuice.ytmrs.ui.showTab
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What the Quick Settings tile starts the app with, to recognize a song. */
internal const val RECOGNIZE_ACTION = "io.github.grapedjuice.ytmrs.RECOGNIZE"

/** The sheet that recognizes the song around the phone. */
fun Ui.openRecognize(app: AppModel) = openSheet { RecognizeSheet(this@openRecognize, app) }

/** The Quick Settings tile was tapped: the sheet opens, once the app is on screen. */
@Composable
internal fun OpenRecognize(app: AppModel, ui: Ui) {
    LaunchedEffect(Unit) {
        app.openRecognize.collect { open ->
            // A sheet that is up already listens again by itself.
            if (!open || app.recognize.shown) return@collect
            app.openRecognize.value = false
            ui.closeAll()
            ui.openRecognize(app)
        }
    }
}

/** The app's own song, paused while the microphone listens for another. */
private class OwnSong(private val player: PlayerController) {
    private var held: String? = null

    /** Pauses it; true when there was something to pause. In a jam it plays on: it is everyone's. */
    fun hold(): Boolean {
        val s = player.state.value
        if (!s.playWhenReady || player.jam.state.value.active) return false
        held = s.mediaId
        player.togglePlayPause()
        return true
    }

    /** It goes on where it was, unless something else was played since. */
    fun letGo() {
        val id = held ?: return
        held = null
        val s = player.state.value
        if (!s.playWhenReady && s.mediaId == id) player.togglePlayPause()
    }

    /** Another song was picked: this one stays as it is. */
    fun drop() {
        held = null
    }
}

/**
 * Recognize a song: what the microphone is for and the button to allow it, then the listen, which
 * starts by itself, what came of it, and the songs found before.
 */
@Composable
private fun RecognizeSheet(ui: Ui, app: AppModel) {
    val model = app.recognize
    val context = LocalContext.current
    val phase by model.phase.collectAsState()
    val found by model.found.collectAsState()
    val state by ui.player.state.collectAsState()
    val mic = rememberMicrophoneAccess()
    val own = remember { OwnSong(ui.player) }
    val listen = { model.start(skipMs = if (own.hold()) OWN_SONG_MS else 0) }
    val play = { t: Track ->
        own.drop()
        ui.closeSheet()
        ui.player.play(t)
    }
    val search = { title: String, artist: String -> ui.searchFor(app, "$title $artist".trim()) }

    DisposableEffect(model) {
        model.shown = true
        onDispose {
            model.shown = false
            model.close()
            own.letGo()
        }
    }
    LaunchedEffect(mic.allowed) {
        if (!mic.allowed) return@LaunchedEffect
        // The app may have only just opened: whether its own song plays is known once it is connected.
        withTimeoutOrNull(CONNECT_MS) { ui.player.state.first { it.connected } }
        listen()
    }
    // The tile again, with this sheet up.
    LaunchedEffect(Unit) {
        app.openRecognize.collect { again ->
            if (!again) return@collect
            app.openRecognize.value = false
            if (mayUseMicrophone(context)) listen()
        }
    }
    // Out of the app, the microphone goes off.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.stop() }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.recognize))
        if (!mic.allowed) {
            Text(
                stringResource(R.string.recognize_why), color = Ytm.dim, fontSize = 14.sp, lineHeight = 1.4.em,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.End) {
                SheetButton(stringResource(R.string.recognize_allow), filled = true, enabled = true, onClick = mic.ask)
            }
        } else {
            Column(
                Modifier.fillMaxWidth().heightIn(min = 172.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (val p = phase) {
                    Phase.Idle -> {
                        Status(stringResource(R.string.recognize_hint))
                        Buttons { SheetButton(stringResource(R.string.recognize_listen), filled = true, enabled = true, onClick = listen) }
                    }
                    Phase.Listening -> {
                        LevelBars(model.bars)
                        Status(stringResource(R.string.recognize_listening))
                        Buttons { SheetButton(stringResource(R.string.recognize_stop), filled = false, enabled = true) { model.stop() } }
                    }
                    Phase.Identifying -> {
                        Box(Modifier.height(BARS_HIGH), contentAlignment = Alignment.Center) { BusyRing(Ytm.accentText, 28.dp, 3.dp) }
                        Status(stringResource(R.string.recognize_asking))
                        Buttons { SheetButton(stringResource(R.string.recognize_stop), filled = false, enabled = true) { model.stop() } }
                    }
                    is Phase.Found -> {
                        Status(stringResource(R.string.recognize_found))
                        SongRow(p.track, p.track.id == state.mediaId, onClick = { play(p.track) })
                        Buttons {
                            SheetButton(stringResource(R.string.recognize_again), filled = false, enabled = true, onClick = listen)
                            SheetButton(stringResource(R.string.play), filled = true, enabled = true) { play(p.track) }
                        }
                    }
                    is Phase.Unsure -> {
                        Text(
                            p.heard.title, color = Ytm.text, style = tight(18.sp, FontWeight.Bold), textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 28.dp),
                        )
                        if (p.heard.artist.isNotEmpty()) {
                            Text(
                                p.heard.artist, color = Ytm.dim, fontSize = 14.sp, textAlign = TextAlign.Center,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 2.dp, bottom = 10.dp),
                            )
                        }
                        Status(stringResource(R.string.recognize_unsure))
                        Buttons {
                            SheetButton(stringResource(R.string.recognize_again), filled = false, enabled = true, onClick = listen)
                            SheetButton(stringResource(R.string.search_title), filled = true, enabled = true) { search(p.heard.title, p.heard.artist) }
                        }
                    }
                    Phase.NoMatch -> {
                        Status(stringResource(R.string.recognize_no_match))
                        Buttons { TryAgain(model, listen) }
                    }
                    is Phase.Failed -> {
                        Status(stringResource(words(p.trouble)))
                        Buttons { TryAgain(model, listen) }
                    }
                }
            }
        }
        // The one just found is above already.
        val now = when (val p = phase) {
            is Phase.Found -> Recognized(p.heard.title, p.heard.artist, p.track)
            is Phase.Unsure -> Recognized(p.heard.title, p.heard.artist)
            else -> null
        }
        val before = found.filter { now == null || !it.sameSong(now) }
        if (before.isNotEmpty()) {
            SectionTitle(
                stringResource(R.string.recognize_before), Modifier.padding(top = 14.dp, bottom = 2.dp), size = 17.sp,
                trailing = { PillButton(stringResource(R.string.clear), onClick = model::clear) },
            )
            for (r in before) key(r.title, r.artist) {
                val t = r.track
                if (t != null) {
                    SongRow(t, t.id == state.mediaId, onClick = { play(t) }, onRemove = { model.forget(r) })
                } else {
                    NamedRow(r) { search(r.title, r.artist) }
                }
            }
        }
    }
}

/** What is going on, said by a screen reader as it changes. */
@Composable
private fun Status(text: String) {
    Text(
        text, color = Ytm.dim, fontSize = 14.sp, lineHeight = 1.4.em, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Buttons(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
    ) { content() }
}

/** Listens again; while Shazam is to be left alone, it says for how long instead. */
@Composable
private fun TryAgain(model: RecognizeModel, onListen: () -> Unit) {
    val left by produceState(model.restSeconds()) {
        while (value > 0) {
            delay(250)
            value = model.restSeconds()
        }
    }
    SheetButton(if (left > 0) stringResource(R.string.recognize_retry_in, left) else stringResource(R.string.retry), filled = left == 0, enabled = left == 0, onClick = onListen)
}

/** The level of what the microphone hears. */
@Composable
private fun LevelBars(bars: StateFlow<FloatArray>) {
    val level by bars.collectAsState()
    val color = Ytm.accent
    // Read only while drawing: nothing else changes 25 times a second.
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 48.dp).height(BARS_HIGH).padding(bottom = 12.dp)) {
        val step = size.width / level.size
        val wide = step * 0.5f
        level.forEachIndexed { i, v ->
            val high = wide + (size.height - wide) * v
            drawRoundRect(color, Offset(i * step + (step - wide) / 2, (size.height - high) / 2), Size(wide, high), CornerRadius(wide / 2))
        }
    }
}

/** A song found before that YouTube Music doesn't surely have: a tap searches for it. */
@Composable
private fun NamedRow(song: Recognized, onSearch: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = stringResource(R.string.search_title), role = Role.Button, onClick = onSearch).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(Ytm.corners.thumb(12)).background(Ytm.surface2), contentAlignment = Alignment.Center) {
            Icon(Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, color = Ytm.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(15.sp, FontWeight.SemiBold, (-0.005).em))
            if (song.artist.isNotEmpty()) Text(song.artist, color = Ytm.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, style = tight(13.sp, FontWeight.Normal))
        }
    }
}

@StringRes
private fun words(trouble: Trouble): Int = when (trouble) {
    Trouble.Microphone -> R.string.recognize_no_microphone
    Trouble.Silent -> R.string.recognize_silent
    Trouble.TooQuiet -> R.string.recognize_too_quiet
    Trouble.Offline -> R.string.recognize_offline
    Trouble.NoAnswer -> R.string.recognize_no_answer
    Trouble.Resting -> R.string.recognize_resting
}

/** Shows what the Search tab has for [query]. */
internal fun Ui.searchFor(app: AppModel, query: String) {
    showTab(Tab.Search)
    app.clearResults()
    app.setFilter(SearchFilter.All)
    app.searchField.setTextAndPlaceCursorAtEnd(query)
    app.search(query)
}

/** How long the app's own song is still heard after it is paused: its fade, and the sound on its way out. */
private const val OWN_SONG_MS = 400
private const val CONNECT_MS = 2_000L

private val BARS_HIGH = 84.dp
