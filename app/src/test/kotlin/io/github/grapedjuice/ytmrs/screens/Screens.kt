package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.UploadProblem
import io.github.grapedjuice.ytmrs.player.UploadItem
import io.github.grapedjuice.ytmrs.player.UploadList
import io.github.grapedjuice.ytmrs.player.UploadState
import io.github.grapedjuice.ytmrs.player.transfer.Importer
import io.github.grapedjuice.ytmrs.player.transfer.PlaylistMaker
import io.github.grapedjuice.ytmrs.player.transfer.ReadLists
import io.github.grapedjuice.ytmrs.player.transfer.SongSearch
import io.github.grapedjuice.ytmrs.player.transfer.SpotifyLibrary
import io.github.grapedjuice.ytmrs.player.transfer.SpotifyList
import io.github.grapedjuice.ytmrs.player.transfer.SpotifyReader
import io.github.grapedjuice.ytmrs.player.transfer.SpotifySongs
import io.github.grapedjuice.ytmrs.player.transfer.WantedList
import io.github.grapedjuice.ytmrs.player.transfer.WantedSong
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookPrefs
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.PageTitle
import io.github.grapedjuice.ytmrs.ui.Palette
import io.github.grapedjuice.ytmrs.ui.WithLook
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.YtmTheme
import io.github.grapedjuice.ytmrs.ui.pageEndPadding
import io.github.grapedjuice.ytmrs.ui.statusTop
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import java.io.File

/** A phone held upright, as most are; then a narrow one, and one on its side. */
internal const val PHONE = "w411dp-h891dp-420dpi"
internal const val SMALL = "w320dp-h640dp-xhdpi"
internal const val LANDSCAPE = "w891dp-h411dp-land-420dpi"

/** The saved look, read, with [style] as its choice. */
internal fun savedLook(style: LookStyle = LookStyle.Aeri): LookPrefs {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.getSharedPreferences("look", Context.MODE_PRIVATE).edit().putString("style", style.id).commit()
    val prefs = LookPrefs(context)
    // Read off the main thread, a few ms.
    val until = System.currentTimeMillis() + 5_000
    while (prefs.look.value == null) {
        check(System.currentTimeMillis() < until) { "The look was not read" }
        Thread.sleep(5)
    }
    return prefs
}

/**
 * Draws [content] as the app does in [style]: its saved choice, its spec, colors and type, on the
 * page color. Without a cover playing, so the accent is the one the app has then. The page's own
 * background (washes, the blurred cover) is not drawn. A test that changes the look gives its own [prefs].
 */
internal fun ComposeContentTestRule.show(style: LookStyle = LookStyle.Aeri, prefs: LookPrefs = savedLook(style), content: @Composable () -> Unit) {
    setContent {
        WithLook(prefs) {
            val spec = LocalSpec.current
            YtmTheme(remember(spec) { Palette.tokens(null, spec) }) {
                Box(Modifier.fillMaxSize().background(Ytm.bg)) { content() }
            }
        }
    }
}

/** A page's list, with the room it leaves at its end. */
@Composable
internal fun Page(content: LazyListScope.() -> Unit) = LazyColumn(Modifier.fillMaxSize(), contentPadding = pageEndPadding(), content = content)

/** The import page's title over [content], placed as the page places it. The page's floating header is not here. */
@Composable
internal fun ImportScreen(content: LazyListScope.() -> Unit) {
    val title = stringResource(R.string.import_playlists)
    Page {
        item(key = "title") { PageTitle(title, Modifier.padding(top = statusTop() + 60.dp, bottom = 6.dp)) }
        content()
    }
}

// ------------------------------------------------------------------ made-up uploads

internal fun upload(id: Long, name: String, state: UploadState) = UploadItem(id, "content://made-up/$id", name, 4_000_000, state, null)

internal fun failed(id: Long, name: String, problem: UploadProblem) = upload(id, name, UploadState.Failed(problem))

/** The second of seven is on its way, five more wait: one more than has a row. */
internal val sending = UploadList(
    items = listOf(upload(2, "Harbor Lights at Seven.mp3", UploadState.Sending(0.42f))) +
        listOf(
            "Paper Kite Parade.flac", "A Very Long Name For A Song That Surely Does Not Fit On One Line Of A Phone (Remastered Edition).m4a",
            "Teapot Weather.ogg", "Nine Green Ladders.mp3", "Slow Ferry.mp3",
        ).mapIndexed { i, name -> upload(3L + i, name, UploadState.Waiting) },
    total = 7,
    ended = 1,
)

// ------------------------------------------------------------------ made-up Spotify and importer

internal fun playlists(count: Int): List<SpotifyList> {
    val names = listOf(
        "Morning Commute", "Rainy Window", "Kitchen Dancing", "A playlist with a very long name that goes on and on past the end of the line, twice over",
        "Study Hall", "Road Trip North", "Sunday Chores", "Campfire", "Late Shift", "Garden", "Gym Days", "Sleep",
    )
    return List(count) { i -> SpotifyList("list-$i", names[i % names.size], owner = "Sam Example", songs = 12 + i * 7) }
}

internal fun songs(count: Int) = SpotifySongs(List(count) { WantedSong("Made-up song ${it + 1}", listOf("Nobody")) })

/** What Spotify would say. By default every list's songs never come, so the reading stays where it is. */
internal class FakeSpotify(
    private val lists: List<SpotifyList>,
    var read: suspend (SpotifyList) -> SpotifySongs? = { CompletableDeferred<SpotifySongs?>().await() },
) : SpotifyReader {
    override suspend fun library() = SpotifyLibrary("account", "Sam Example", lists)
    override suspend fun songs(list: SpotifyList) = read(list)
    override suspend fun forget() {}
}

/** The app's own importer, with nothing real behind it: no network, a file in the test's cache. */
internal fun importer(spotify: SpotifyReader = FakeSpotify(emptyList()), account: String? = null, link: ReadLists = twoLists): Importer {
    val file = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "import-test.jsonl")
    file.delete()
    val search = object : SongSearch {
        override val signedIn = false
        override suspend fun songs(query: String, asAccount: Boolean): List<Track> = error("No search in these tests")
        override suspend fun videos(query: String): List<Track> = error("No search in these tests")
        override suspend fun byId(ids: List<String>): List<Track> = error("No search in these tests")
    }
    val maker = object : PlaylistMaker {
        override val account = account
        override suspend fun create(name: String, ids: List<String>): String = error("Nothing is made in these tests")
        override suspend fun add(id: String, ids: List<String>) = error("Nothing is made in these tests")
        override suspend fun onPhone(name: String, tracks: List<Track>): String = error("Nothing is made in these tests")
    }
    return Importer({ file }, search, { link }, spotify, maker, flowOf(true), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
}

internal val twoLists = ReadLists(
    listOf(
        WantedList("Morning Commute", songs(24).songs),
        WantedList("Rainy Window", List(130) { WantedSong("Another made-up song ${it + 1}", listOf("No one")) }),
    ),
    skipped = 2,
)

/** The importer's state as the page reads it. */
@Composable
internal fun Importer.collected() = state.collectAsState().value
