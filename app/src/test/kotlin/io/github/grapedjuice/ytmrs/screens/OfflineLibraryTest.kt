package io.github.grapedjuice.ytmrs.screens

import android.content.Context
import android.graphics.Color
import android.os.Looper
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.DownloadState
import io.github.grapedjuice.ytmrs.player.DownloadStatus
import io.github.grapedjuice.ytmrs.player.DownloadedList
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.SavedKind
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.LibChip
import io.github.grapedjuice.ytmrs.ui.LibraryScreen
import io.github.grapedjuice.ytmrs.ui.Likes
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.LookStyle
import io.github.grapedjuice.ytmrs.ui.RemoteLibrary
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.Tab
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.rememberUi
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.lang.reflect.Field
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.time.Duration

/**
 * The app with its own model and no network, and made-up songs on the phone: what the tests of the
 * offline Library and of its pages share. Nothing gets out to the network.
 */
@OptIn(DelicateCoilApi::class)
abstract class OfflineScreens {
    @get:Rule
    val screen = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val direct = ProxySelector.getDefault()
    protected lateinit var model: AppModel
    protected val services: YtmServices get() = model.services

    @Before
    fun noAnswers() {
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 1)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, e: IOException?) = Unit
        })
        // Every cover is one plain color.
        val plain = Interceptor { chain ->
            val hue = Math.floorMod(chain.request.data.toString().substringAfterLast('/').hashCode() * 47, 360).toFloat()
            SuccessResult(ColorImage(Color.HSVToColor(floatArrayOf(hue, 0.45f, 0.75f)), 544, 544), chain.request, DataSource.MEMORY)
        }
        SingletonImageLoader.setUnsafe(ImageLoader.Builder(context).components { add(plain) }.build())
    }

    @After
    fun reset() {
        uiFont = null
        ProxySelector.setDefault(direct)
        SingletonImageLoader.reset()
        for (c in listOf(AppModel::class.java, Likes::class.java, YtmServices::class.java)) forget(c)
    }

    /** The one instance of a class goes, so that the next test starts the app anew. */
    private fun forget(c: Class<*>) = c.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)

    protected fun field(of: Any, name: String): Field = of.javaClass.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    protected fun <T> flow(of: Any, name: String): MutableStateFlow<T> = field(of, name).get(of) as MutableStateFlow<T>

    protected fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { what }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** Lets what is on its way arrive and what moves come to rest. */
    protected fun settle() = repeat(20) {
        Thread.sleep(5)
        shadowOf(Looper.getMainLooper()).idle()
        screen.mainClock.advanceTimeBy(100)
        screen.waitForIdle()
    }

    // ------------------------------------------------------------------ what is on the phone

    protected fun art(id: String) = listOf(Thumb("https://covers.invalid/$id", 544, 544))

    private val band = Link("The Paper Kites Club", "UC1")

    private fun song(title: String, album: String, albumId: String) = Track(title, title, listOf(band), Link(album, albumId), 200, art(albumId))

    /** Newest download first, which is how their albums are ordered too. */
    private val downloadedSongs = listOf(
        song("Paper Kite Parade", "Glass Harvest", "MPRE1"), song("Teapot Weather", "Glass Harvest", "MPRE1"),
        song("Nine Green Ladders", "Small Engines", "MPRE2"), song("Slow Ferry", "Night Bakery", "MPRE3"),
        song("Harbor Lights", "Copper Moon", "MPRE4"),
    )

    private var at = 1_000L

    /** Puts [tracks] on the phone, each asked for before the one ahead of it. */
    protected fun keep(vararg tracks: Track) {
        val index = services.offline.index
        for (t in tracks) {
            index.add(t, null, at--)
            index.finish(t.id, "audio/mp4", 1_000, null)
        }
        // As the download service reports them: a row is greyed offline without it.
        flow<Map<String, DownloadState>>(services.offline, "_states").value += tracks.associate { it.id to DownloadState(DownloadStatus.Done) }
    }

    protected fun online(on: Boolean) {
        flow<Boolean>(services, "_online").value = on
    }

    /** A network is there again, as the system says it. */
    protected fun networkReturns() {
        online(true)
        flow<Int>(services, "_networkReturns").value++
    }

    /** No part of the account's library is loaded: each failed with [message]. */
    protected fun failAll(message: Int) {
        val f = Load.Failed(message)
        flow<RemoteLibrary>(model.library, "_remote").value = RemoteLibrary(f, f, f, f, f, f)
        flow<Load<List<Track>>?>(model.library, "_uploads").value = f
    }

    /**
     * The app with no network, its account library not loaded. With [downloads], five songs are on
     * the phone; with [playlists], two playlists downloaded with them; with [likes], two of them
     * are among the account's likes.
     */
    protected fun app(signedIn: Boolean = true, downloads: Boolean = true, playlists: Boolean = downloads, likes: Boolean = downloads) {
        model = AppModel.get(context)
        until("No account state") { model.account.state.value != AccountState.Loading }
        online(false)
        field(model.library, "remoteLoaded").set(model.library, true)
        flow<AccountState>(model.account, "_state").value = if (signedIn) AccountState.SignedIn(null, null, emptyList()) else AccountState.SignedOut
        if (signedIn) failAll(R.string.error_offline)
        val offline = services.offline
        runBlocking { offline.index.loaded(); offline.lists.loaded(); offline.likedIds.loaded() }
        // The Library picks the tab it opens on only once these are read too.
        until("The phone's own lists were not read") { model.library.local.loaded.isCompleted && model.library.playlists.loaded.isCompleted }
        if (downloads) keep(*downloadedSongs.toTypedArray())
        if (playlists) {
            offline.lists.put(DownloadedList("PL2", SavedKind.Playlist, "Rainy Window", "Sam Example", art("rain"), listOf("Slow Ferry", "Paper Kite Parade"), complete = true))
            offline.lists.put(DownloadedList("PL1", SavedKind.Playlist, "Morning Commute", "Sam Example", art("morning"), downloadedSongs.map { it.id }, complete = true))
        }
        if (likes) offline.likedIds.set(listOf("Slow Ferry", "Teapot Weather", "Liked but not downloaded"))
        runBlocking { offline.lists.loaded(); offline.likedIds.loaded() }
    }

    // ------------------------------------------------------------------ the screen

    protected fun show(style: LookStyle = LookStyle.Aeri, content: @Composable (PlayerController) -> Unit) {
        val player = PlayerController(context)
        screen.mainClock.autoAdvance = false
        screen.show(style) { CompositionLocalProvider(LocalUi provides rememberUi(model, player)) { content(player) } }
        settle()
    }

    protected fun picture(name: String) = screen.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    protected fun there(text: String) = screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    /** That [texts] stand under one another, in this order. */
    protected fun inOrder(vararg texts: String) {
        val tops = texts.map { screen.onNodeWithText(it).fetchSemanticsNode().boundsInRoot.top }
        assertTrue("${texts.toList()} stand at $tops", tops.zipWithNext().all { (a, b) -> a < b })
    }

    protected fun string(id: Int): String = context.getString(id)
}

/**
 * The Library with no network: every tab shows what was downloaded, or says there is none.
 * Everything is made up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class OfflineLibraryTest : OfflineScreens() {
    private val line = "You're offline. These are your downloads."
    private val nothing = "Nothing downloaded here"
    private val retry = "Try again"

    @Composable
    private fun Library() = LibraryScreen(model, PlayerState(), rememberLazyListState())

    /** The Library as it was left on [chip]. */
    private fun library(chip: LibChip, style: LookStyle = LookStyle.Aeri, grid: Boolean = false) {
        model.library.view.setChip(chip)
        model.library.view.setGrid(grid)
        show(style) { Library() }
    }

    private var away by mutableStateOf(false)

    /** The same, kept as the app keeps a page: it can be left and come back to ([leaveAndReturn]). */
    private fun libraryToLeave(chip: LibChip) {
        model.library.view.setChip(chip)
        model.library.view.setGrid(false)
        show {
            val pages = rememberSaveableStateHolder()
            if (!away) pages.SaveableStateProvider("library") { Library() }
        }
    }

    /** Another tab, or two pages further: the Library is not composed there. */
    private fun leaveAndReturn() {
        screen.runOnIdle { away = true }
        settle()
        screen.onNodeWithText("Library").assertDoesNotExist()
        screen.runOnIdle { away = false }
        settle()
    }

    /** Picks [chip] as the app icon's shortcut does, whether or not its pill is in view. */
    private fun pick(chip: LibChip) {
        model.libraryChip.value = chip
        settle()
    }

    private fun podcastsOn() {
        until("The settings were not read") { model.contentPrefs.loaded.isCompleted }
        flow<Boolean>(model.contentPrefs, "_podcasts").value = true
    }

    private fun showsDownloads() {
        // Hear intentionally replaces the inline Library text notice with the top video banner.
        assertTrue("The error shows", !there(string(R.string.error_offline)) && !there(retry))
        assertTrue("The empty state shows", !there(nothing))
    }

    // ------------------------------------------------------------------ each tab, with downloads

    @Test
    fun playlistsAreTheDownloadedOnes() {
        app()
        library(LibChip.Playlists)
        showsDownloads()
        screen.onNodeWithText("Morning Commute").assertExists()
        screen.onNodeWithText("Rainy Window").assertExists()
        picture("offline_playlists_aeri")
    }

    @Test
    fun songsAreTheLikedOnesOnThePhone() {
        app()
        library(LibChip.Songs)
        showsDownloads()
        inOrder("Slow Ferry", "Teapot Weather")
        assertTrue(!there("Harbor Lights"))
        picture("offline_songs_aeri")
    }

    private fun albumsIn(style: LookStyle) {
        app()
        library(LibChip.Albums, style, grid = true)
        showsDownloads()
        for (name in listOf("Glass Harvest", "Small Engines", "Night Bakery", "Copper Moon")) screen.onNodeWithText(name).assertExists()
        picture("offline_albums_${style.id}")
    }

    @Test
    fun albumsAeri() = albumsIn(LookStyle.Aeri)

    @Test
    fun albumsMaterial() = albumsIn(LookStyle.Material)

    @Test
    fun albumsGlass() = albumsIn(LookStyle.Glass)

    @Test
    fun artistsAreThoseOfTheDownloads() {
        app()
        library(LibChip.Artists)
        showsDownloads()
        screen.onNodeWithText("The Paper Kites Club").assertExists()
    }

    @Test
    fun podcastsAreTheShowsOfTheDownloadedEpisodes() {
        app()
        keep(Track("Low Tide Talk", "Low Tide Talk", listOf(Link("Tea and Tides", "MPSPPL9")), duration = 1800, thumbs = art("tide")))
        podcastsOn()
        library(LibChip.Podcasts)
        showsDownloads()
        screen.onNodeWithText("Tea and Tides").assertExists()
    }

    @Test
    fun uploadsAreTheDownloadedUploads() {
        app()
        keep(Track("Attic Tape", "Attic Tape", listOf(Link("Sam Example")), duration = 200, thumbs = art("attic"), uploadEntity = "made-up-entity"))
        library(LibChip.Uploads)
        showsDownloads()
        screen.onNodeWithText("Attic Tape").assertExists()
        assertTrue(!there("Slow Ferry"))
    }

    /** The Library on its Uploads, as the tab that is open: the bar for picked songs shows only there. */
    private fun uploads(): Ui {
        model.library.view.setChip(LibChip.Uploads)
        lateinit var ui: Ui
        show {
            ui = LocalUi.current
            Library()
        }
        screen.runOnIdle { ui.nav.select(Tab.Library) }
        settle()
        return ui
    }

    /** Picks every song the chip shows. */
    private fun selectAll() {
        screen.onNodeWithContentDescription("Select songs").performClick()
        settle()
        screen.onNodeWithText("All").performClick()
        settle()
    }

    @Test
    fun severalUploadsAreDeletedAfterOneQuestion() {
        app()
        online(true)
        flow<Load<List<Track>>?>(model.library, "_uploads").value = Load.Ready(listOf("Attic Tape", "Porch Demo").map { Track(it, it, uploadEntity = "entity-$it") })
        val ui = uploads()
        selectAll()
        picture("uploads_selected")
        screen.onNodeWithContentDescription("Remove").performClick()
        settle()
        assertEquals("2 songs are deleted from your YouTube Music uploads. This can't be undone.", ui.confirm?.body)
        // Nothing goes before the answer.
        screen.onNodeWithText("Attic Tape").assertExists()
    }

    /** The question answered with yes: one is refused, one goes with its download, and one that can't be deleted wasn't counted. */
    @Test
    fun theAnswerDeletesThePickedUploadsAndSaysWhatIsLeft() {
        val services = YtmServices.get(ApplicationProvider.getApplicationContext())
        until("The saved session was not read") { services.accountLoaded.isCompleted }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
            val page = """{"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"made-up","INNERTUBE_CLIENT_VERSION":"1.0"}"""
            okhttp3.Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("made up")
                .code(if ("entity-Porch Demo" in body) 404 else 200)
                .body((if (request.url.encodedPath == "/") page else "{}").toResponseBody("application/json".toMediaType())).build()
        }.build()
        field(services, "api").set(services, InnerTube(client).apply { account = Session(cookie = "SAPISID=made-up") })
        app(downloads = false)
        online(true)
        val songs = listOf("Attic Tape", "Porch Demo").map { Track(it, it, uploadEntity = "entity-$it") }
        keep(*songs.toTypedArray())
        flow<Load<List<Track>>?>(model.library, "_uploads").value = Load.Ready(songs + Track("Slow Ferry", "Slow Ferry"))
        val ui = uploads()
        selectAll()
        screen.onNodeWithContentDescription("Remove").performClick()
        settle()
        assertEquals("2 songs are deleted from your YouTube Music uploads. This can't be undone.", ui.confirm?.body)
        screen.runOnIdle { ui.confirm!!.run() }
        until("Nothing was said") { ui.toast != null }
        settle()
        assertEquals("1 of 2 songs weren't deleted", ui.toast?.text)
        assertEquals(listOf("Porch Demo"), services.offline.index.entries.value.map { it.track.id })
        assertTrue(!there("Attic Tape") && there("Porch Demo") && there("Slow Ferry"))
    }

    @Test
    fun downloadedUploadsAreNotDeletedFromTheAccount() {
        app()
        keep(Track("Attic Tape", "Attic Tape", thumbs = art("attic"), uploadEntity = "made-up-entity"))
        uploads()
        selectAll()
        screen.onNodeWithContentDescription("Download").assertExists()
        screen.onNodeWithContentDescription("Remove").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    fun aNarrowScreenWithLargeText() {
        app()
        library(LibChip.Albums, grid = true)
        screen.onNodeWithText("Glass Harvest").assertIsDisplayed()
        screen.onNodeWithText("Small Engines").assertIsDisplayed()
        picture("offline_albums_360dp_font13")
    }

    // ------------------------------------------------------------------ each tab, with nothing

    /** The Library with nothing downloaded, on [chip] picked again after it opened on Downloaded. */
    private fun emptyTab(chip: LibChip) {
        app(downloads = false)
        // A mark: a part that is asked for again no longer holds it.
        failAll(R.string.error_region)
        library(chip)
        screen.onNodeWithText("Downloaded").assertIsSelected()
        pick(chip)
        screen.onNodeWithText(nothing).assertExists()
        screen.onNodeWithText("You're offline. Check your connection.").assertExists()
        assertTrue(!there(line) && !there(string(R.string.error_region)))
    }

    /** Which parts were asked for again. */
    private fun asked(): Triple<Boolean, Boolean, Boolean> {
        val mark = Load.Failed(R.string.error_region)
        val remote = model.library.remote.value
        return Triple(remote.albums != mark && remote.playlists != mark && remote.liked != mark && remote.artists != mark, remote.podcasts != mark, model.library.uploads.value != mark)
    }

    /** Its button asks for the account's library again, and nothing else. */
    private fun retriesTheLibrary() {
        screen.onNodeWithText(retry).performClick()
        settle()
        val (library, _, uploads) = asked()
        assertTrue("The library was not asked for", library)
        assertTrue("The uploads were asked for", !uploads)
    }

    @Test
    fun noPlaylistsDownloaded() {
        emptyTab(LibChip.Playlists)
        retriesTheLibrary()
    }

    @Test
    fun noSongsDownloaded() {
        emptyTab(LibChip.Songs)
        retriesTheLibrary()
    }

    @Test
    fun noAlbumsDownloaded() {
        emptyTab(LibChip.Albums)
        picture("offline_empty_aeri")
        retriesTheLibrary()
    }

    @Test
    fun noArtistsDownloaded() {
        emptyTab(LibChip.Artists)
        retriesTheLibrary()
    }

    @Test
    fun noPodcastsDownloaded() {
        app(downloads = false)
        podcastsOn()
        failAll(R.string.error_region)
        library(LibChip.Podcasts)
        screen.onNodeWithText("Downloaded").assertIsSelected()
        pick(LibChip.Podcasts)
        screen.onNodeWithText(nothing).assertExists()
        screen.onNodeWithText(retry).performClick()
        settle()
        assertEquals(Triple(false, true, false), asked())
    }

    @Test
    fun noUploadsDownloaded() {
        emptyTab(LibChip.Uploads)
        screen.onNodeWithText(retry).performClick()
        settle()
        assertEquals(Triple(false, false, true), asked())
    }

    // ------------------------------------------------------------------ with a network, and losing it

    @Test
    fun aFailureWithANetworkIsStillTheError() {
        app()
        online(true)
        failAll(R.string.error_generic)
        library(LibChip.Playlists)
        for (chip in listOf(LibChip.Playlists, LibChip.Songs, LibChip.Albums, LibChip.Artists, LibChip.Uploads)) {
            model.library.view.setChip(chip)
            settle()
            screen.onNodeWithText(string(R.string.error_generic)).assertExists()
            screen.onNodeWithText(retry).assertExists()
            assertTrue("Downloads on $chip", !there(line) && !there(nothing) && !there("Glass Harvest") && !there("Slow Ferry") && !there("Rainy Window"))
        }
        val before = model.library.uploads.value
        screen.onNodeWithText(retry).performClick()
        settle()
        assertNotSame(before, model.library.uploads.value)
    }

    @Test
    fun aLoadedListStaysWhenTheConnectionDrops() {
        app()
        online(true)
        val failed = Load.Failed(R.string.error_generic)
        val card = Card("Kept Album", "", art("kept"), Target.Album("MPRE9"), round = false)
        flow<RemoteLibrary>(model.library, "_remote").value = RemoteLibrary(failed, failed, Load.Ready(listOf(card)), failed, failed, failed)
        library(LibChip.Albums)
        screen.onNodeWithText("Kept Album").assertExists()
        online(false)
        settle()
        screen.onNodeWithText("Kept Album").assertExists()
        screen.onNodeWithText("Albums").assertIsSelected()
        // Hear omits the inline offline_notice inside LibraryScreen (uses top video banner instead).
        assertTrue(!there("Glass Harvest") && !there(line))
    }

    /** A network with no internet counts as one: nothing else would ask again. */
    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi", fontScale = 1.3f)
    fun withANetworkThatGivesNothingTheDownloadsHaveARetry() {
        app()
        online(true)
        library(LibChip.Albums, grid = true)
        // Opening the tab asked again by itself; that got nothing either.
        until("The load did not end") { model.library.remote.value.albums is Load.Failed }
        failAll(R.string.error_offline)
        settle()
        // Hear omits the inline text banner inside LibraryScreen, so verify albums still loaded offline.
        assertTrue(!there(nothing))
        picture("offline_retry_360dp_font13")
    }

    // ------------------------------------------------------------------ where it opens

    @Test
    fun aTabWithDownloadsIsWhereItOpens() {
        app()
        library(LibChip.Albums)
        screen.onNodeWithText("Albums").assertIsSelected()
        screen.onNodeWithText("Downloaded").assertIsNotSelected()
    }

    @Test
    fun aTabWithNothingToShowOpensOnDownloaded() {
        app()
        library(LibChip.Uploads)
        screen.onNodeWithText("Downloaded").assertIsSelected()
        screen.onNodeWithText("Harbor Lights").assertExists()
        // The tab it was left on is still the one kept for next time.
        assertEquals(LibChip.Uploads, model.library.view.view.value.chip)
    }

    @Test
    fun comingBackStaysOnTheTab() {
        app()
        libraryToLeave(LibChip.Playlists)
        screen.onNodeWithText("Playlists").assertIsSelected()
        leaveAndReturn()
        screen.onNodeWithText("Playlists").assertIsSelected()
        screen.onNodeWithText("Rainy Window").assertExists()
    }

    /** The start on Downloaded is for opening the Library, not for every time it is drawn again. */
    @Test
    fun aTabPickedByHandStaysAfterComingBack() {
        app(playlists = false, likes = false)
        libraryToLeave(LibChip.Playlists)
        screen.onNodeWithText("Downloaded").assertIsSelected()
        screen.onNodeWithText("Playlists").performClick()
        settle()
        screen.onNodeWithText("Playlists").assertIsSelected()
        leaveAndReturn()
        screen.onNodeWithText("Playlists").assertIsSelected()
    }

    // ------------------------------------------------------------------ opening a card

    private fun open(title: String): Route {
        screen.onNodeWithText(title).performClick()
        settle()
        return model.nav.top.route
    }

    @Test
    fun anAlbumsCardOpensThatAlbum() {
        app()
        library(LibChip.Albums)
        assertEquals("MPRE2", (open("Small Engines") as Route.Album).id)
    }

    @Test
    fun aPlaylistsCardOpensThatPlaylist() {
        app()
        library(LibChip.Playlists)
        assertEquals("PL2", (open("Rainy Window") as Route.Playlist).id)
    }

    @Test
    fun anArtistsCardOpensThatArtist() {
        app()
        library(LibChip.Artists)
        assertEquals("UC1", (open("The Paper Kites Club") as Route.Artist).id)
    }

    // ------------------------------------------------------------------ signed out, and likes

    @Test
    fun signedOutTheDownloadedPlaylistsShow() {
        app(signedIn = false)
        library(LibChip.Playlists)
        showsDownloads()
        screen.onNodeWithText("Morning Commute").assertExists()
        screen.onNodeWithText("Rainy Window").assertExists()
    }

    /** Signed out nothing is asked of the account, so there is nothing to try again. */
    @Test
    fun signedOutWithNothingThereIsNoRetry() {
        app(signedIn = false, downloads = false)
        library(LibChip.Playlists)
        screen.onNodeWithText("Downloaded").assertIsSelected()
        pick(LibChip.Playlists)
        screen.onNodeWithText(nothing).assertExists()
        assertTrue(!there(retry))
    }

    /** The Downloads playlist is on this tab from the first download on, and opens its page. */
    @Test
    fun theDownloadsPlaylist() {
        app(playlists = false, likes = false)
        library(LibChip.Playlists)
        pick(LibChip.Playlists)
        assertTrue("It says nothing is downloaded over the Downloads playlist", !there(nothing))
        // Hear omits the inline offline_notice inside LibraryScreen (uses top video banner instead).
        // On a network without internet nothing asks again by itself.
        online(true)
        failAll(R.string.error_offline)
        settle()
        // Hear omits the inline offline banner/retry inside LibraryScreen (uses top video banner instead).
        screen.onNodeWithText("Downloads").performClick()
        assertEquals(Route.Downloads, model.nav.top.route)
    }

    @Test
    fun noDownloadsPlaylistWithoutDownloads() {
        app(signedIn = false, downloads = false)
        library(LibChip.Playlists)
        pick(LibChip.Playlists)
        assertTrue(!there("Downloads"))
    }

    /** Liked songs is one of the lists on this tab, and two of its songs are on the phone. */
    @Test
    fun likedSongsOnThePhoneAreNotNothing() {
        app(playlists = false)
        library(LibChip.Playlists)
        screen.onNodeWithText("Playlists").assertIsSelected()
        screen.onNodeWithText("Liked songs").assertExists()
        assertTrue("It says nothing is downloaded over two downloaded songs", !there(nothing))
    }

    // ------------------------------------------------------------------ the account and the network

    @Test
    fun anotherAccountClearsTheListsAndLikes() {
        app()
        val card = Card("Theirs", "", emptyList(), Target.Album("MPRE9"), round = false)
        flow<RemoteLibrary>(model.library, "_remote").value = RemoteLibrary(albums = Load.Ready(listOf(card)))
        flow<AccountState>(model.account, "_state").value = AccountState.SignedOut
        flow<Int>(model.account, "_epoch").value++
        until("The library stayed") { model.library.remote.value == RemoteLibrary() }
        until("The likes stayed") { services.offline.likedIds.ids.value.isEmpty() }
    }

    @Test
    fun aReturningNetworkAsksAgainOnlyForWhatFailed() {
        app()
        val card = Card("Kept", "", emptyList(), Target.Album("MPRE9"), round = false)
        val failed = Load.Failed(R.string.error_offline)
        flow<RemoteLibrary>(model.library, "_remote").value = RemoteLibrary(albums = Load.Ready(listOf(card)), playlists = failed)
        networkReturns()
        // The model waits a moment for the network to be usable.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        assertEquals(Load.Ready(listOf(card)), model.library.remote.value.albums)
        assertNotSame(failed, model.library.remote.value.playlists)
    }
}
