package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.NotSignedIn
import io.github.grapedjuice.ytmrs.innertube.OtherAccount
import io.github.grapedjuice.ytmrs.innertube.Session
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Uploads
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * How the account's library loads again: after "Try again", when a network is back, and for
 * another account or language. The model is the app's own; what answers it is made up, and
 * nothing gets out to the network.
 */
@RunWith(RobolectricTestRunner::class)
class LibraryReloadTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val direct = ProxySelector.getDefault()
    private val server = MadeUpServer()
    private lateinit var model: AppModel

    private val library get() = model.library
    private val remote get() = model.library.remote.value
    private val uploads get() = model.library.uploads.value
    private val likes get() = Likes.get(context)

    /** The app's single instances go, so that a test never gets one that an earlier test started. */
    private fun forgetApp() {
        for (c in listOf(AppModel::class.java, Likes::class.java, YtmServices::class.java)) c.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    private fun field(of: Any, name: String) = of.javaClass.getDeclaredField(name).apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(of: Any, name: String) = field(of, name).get(of) as MutableStateFlow<T>

    private fun scopeOf(of: Any) = field(of, "scope").get(of) as CoroutineScope

    @Before
    fun noNetwork() {
        forgetApp()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 1)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, e: IOException?) = Unit
        })
    }

    @After
    fun reset() {
        server.releaseAll()
        if (::model.isInitialized) {
            scopeOf(model).cancel()
            scopeOf(likes).cancel()
        }
        ProxySelector.setDefault(direct)
        forgetApp()
    }

    // ------------------------------------------------------------------ the app

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!done()) {
            check(System.currentTimeMillis() < end) { "$what; asked: ${server.asked}" }
            Thread.sleep(5)
            shadowOf(Looper.getMainLooper()).idle()
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** The app, its requests answered by [server]. Signed in, it asks for the library by itself. */
    private fun open(signedIn: Boolean = true) {
        val services = YtmServices.get(context)
        until("The saved session was not read") { services.accountLoaded.isCompleted }
        val api = InnerTube(server.client)
        field(services, "api").set(services, api)
        if (signedIn) api.account = Session(cookie = "SAPISID=made-up")
        model = AppModel.get(context)
        until("No account state") { model.account.state.value != AccountState.Loading }
        // Home is asked for once the app listens for another account or language.
        val feed = field(model, "feed").get(model)!!
        until("The app did not start") { field(feed, "job").get(feed) != null }
    }

    private fun job(name: String) = field(library, name).get(library) as Job?

    /** Waits for the loads kept in [jobs] to end. */
    private fun loaded(vararg jobs: String) {
        for (name in jobs) until("$name did not end") { job(name)?.isCompleted == true }
    }

    private fun openLoaded() {
        open()
        loaded("remoteJob")
    }

    private fun loadPodcasts(again: Boolean = false) {
        library.loadPodcasts(again)
        loaded("podcastsJob")
    }

    private fun loadUploads() {
        library.loadUploads()
        loaded("uploadsJob")
    }

    private fun loads() = listOf(job("remoteJob"), job("podcastsJob"), job("uploadsJob"))

    /** The coroutines [start] sets going in [scope]. */
    private fun started(scope: CoroutineScope, start: () -> Unit): List<Job> {
        val before = scope.coroutineContext.job.children.toSet()
        start()
        return scope.coroutineContext.job.children.filter { it !in before }.toList()
    }

    private fun ended(jobs: List<Job>) = until("Not all ended") { jobs.all { it.isCompleted } }

    /** A network is back, and the moment the app gives it has passed. */
    private fun networkBack() {
        flow<Int>(model.services, "_networkReturns").value++
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
    }

    /** Acts as the account's other channel, "two", from now on. */
    private fun switchChannel() {
        val before = model.account.epoch.value
        model.account.switchChannel("two")
        until("The channel was not switched") { model.account.epoch.value != before }
    }

    /** The liked songs kept on the phone for offline, once what was to be written is. */
    private fun keptLiked(): List<String> {
        val kept = model.services.offline.likedIds
        runBlocking { kept.loaded() }
        return kept.ids.value
    }

    private fun titles(part: Load<List<Card>>) = (part as? Load.Ready)?.value?.map { it.title }

    private fun ids(part: Load<List<Track>>?) = (part as? Load.Ready)?.value?.map { it.id }

    // ------------------------------------------------------------------ the parts by themselves

    private val failed = Load.Failed(1)

    private val kept = listOf(Card("Kept", "", emptyList(), Target.Album("MPRE1"), round = false))

    @Test
    fun loadedPartsStayWhileARetryRunsAndWhenItFails() = runBlocking {
        val ready = Load.Ready(kept)
        val lib = MutableStateFlow(
            RemoteLibrary(liked = failed, playlists = ready, albums = failed, artists = ready, history = failed, podcasts = ready).retrying(),
        )
        val gate = CompletableDeferred<Unit>()
        val job = launch {
            loadRemoteParts(
                lib,
                liked = { gate.await(); failed },
                playlists = { error("The playlists are there already") },
                albums = { gate.await(); failed },
                artists = { error("The artists are there already") },
                history = { gate.await(); failed },
            )
        }
        yield()
        assertEquals(RemoteLibrary(playlists = ready, artists = ready, podcasts = ready), lib.value)
        gate.complete(Unit)
        job.join()
        assertEquals(RemoteLibrary(liked = failed, playlists = ready, albums = failed, artists = ready, history = failed, podcasts = ready), lib.value)
    }

    @Test
    fun aReturningNetworkAsksOnlyForWhatFailed() {
        val none = Load.Ready(emptyList<Card>())
        val there = RemoteLibrary(Load.Ready(emptyList()), none, none, none, Load.Ready(emptyList()), none)
        val songs: Load<List<Track>> = Load.Ready(emptyList())
        assertEquals(RetryPlan(library = false, podcasts = false, uploads = false), retryPlan(true, true, there, songs))
        assertEquals(RetryPlan(library = true, podcasts = false, uploads = false), retryPlan(true, true, there.copy(albums = failed), songs))
        assertEquals(RetryPlan(library = false, podcasts = true, uploads = false), retryPlan(true, true, there.copy(podcasts = failed), songs))
        assertEquals(RetryPlan(library = false, podcasts = false, uploads = true), retryPlan(true, true, there, failed))
        // Podcasts and uploads nobody looked at are not asked for.
        assertEquals(RetryPlan(library = true, podcasts = false, uploads = false), retryPlan(true, true, there.copy(liked = failed, podcasts = Load.Loading), null))
    }

    @Test
    fun nothingIsAskedForSignedOutOrBeforeTheLibraryWasOpened() {
        val all = RemoteLibrary(failed, failed, failed, failed, failed, failed)
        val nothing = RetryPlan(library = false, podcasts = false, uploads = false)
        assertEquals(nothing, retryPlan(false, true, all, failed))
        assertEquals(nothing, retryPlan(true, false, all, failed))
    }

    // ------------------------------------------------------------------ Try again

    @Test
    fun tryAgainReplacesTheFailedPartsAndKeepsTheRest() {
        server.refused += "albums"
        openLoaded()
        assertTrue(remote.albums is Load.Failed)
        val playlists = listOf("one first playlist")
        assertEquals(playlists, titles(remote.playlists))

        // Again with no luck: the refused part is asked for, and nothing loaded goes.
        server.refused += listOf("playlists", "liked")
        server.hold("albums/one")
        library.loadRemote()
        assertEquals(playlists, titles(remote.playlists))
        assertEquals(listOf("one-first-liked"), ids(remote.liked))
        assertEquals(Load.Loading, remote.albums)
        server.release("albums/one")
        loaded("remoteJob")
        assertTrue(remote.albums is Load.Failed)
        assertEquals(playlists, titles(remote.playlists))
        assertEquals(listOf("one-first-liked"), ids(remote.liked))

        server.refused.clear()
        library.loadRemote()
        loaded("remoteJob")
        assertEquals(listOf("one first album"), titles(remote.albums))
        assertEquals(1, server.times("playlists/one"))
        assertEquals(1, server.times("liked/one"))
        assertEquals(3, server.times("albums/one"))
    }

    @Test
    fun podcastsAskedForAgainStayWhileTheyLoadAndWhenThatFails() {
        openLoaded()
        loadPodcasts()
        val shows = listOf("one first show")
        assertEquals(shows, titles(remote.podcasts))

        server.hold("podcasts/one")
        server.refused += "podcasts"
        library.loadPodcasts(again = true)
        assertEquals(shows, titles(remote.podcasts))
        server.release("podcasts/one")
        loaded("podcastsJob")
        assertEquals(shows, titles(remote.podcasts))
    }

    @Test
    fun uploadsAskedForAgainStayWhileTheyLoadAndWhenThatFails() {
        openLoaded()
        loadUploads()
        val songs = listOf("one-first-upload")
        assertEquals(songs, ids(uploads))

        server.hold("uploads/one")
        server.refused += "uploads"
        library.loadUploads(again = true)
        assertEquals("while they load", songs, ids(uploads))
        server.release("uploads/one")
        loaded("uploadsJob")
        assertEquals("after that failed", songs, ids(uploads))
    }

    @Test
    fun anEmptyUploadsListAskedForAgainShowsTheLoadingAndTheError() {
        openLoaded()
        loadUploads()
        flow<Load<List<Track>>?>(library, "_uploads").value = Load.Ready(emptyList())

        server.hold("uploads/one")
        server.refused += "uploads"
        library.loadUploads(again = true)
        assertEquals("while it loads", Load.Loading, uploads)
        server.release("uploads/one")
        loaded("uploadsJob")
        assertTrue("after that failed", uploads is Load.Failed)
    }

    @Test
    fun podcastsAndUploadsAskedForAgainAreReplacedByTheNewOnes() {
        openLoaded()
        loadPodcasts()
        loadUploads()

        server.edition = "second"
        loadPodcasts(again = true)
        library.loadUploads(again = true)
        loaded("uploadsJob")
        assertEquals(listOf("one second show"), titles(remote.podcasts))
        assertEquals(listOf("one-second-upload"), ids(uploads))
    }

    // ------------------------------------------------------------------ deleting uploads

    /** Deletes [songs], which are what Library › Uploads lists and are on the phone too, and waits for the answer: how many went. [meanwhile] runs once the second is asked for. */
    private fun delete(vararg songs: Track, meanwhile: (() -> Unit)? = null): Int {
        flow<Load<List<Track>>?>(library, "_uploads").value = Load.Ready(songs.toList())
        val index = model.services.offline.index
        runBlocking { index.loaded() }
        for (t in songs) index.add(t, null, 1)
        if (meanwhile != null) server.hold("delete entity-b/one")
        var gone: Int? = null
        library.deleteUploads(songs.toList()) { gone = it }
        if (meanwhile != null) {
            until("The second was not asked for") { "delete entity-b/one" in server.asked }
            meanwhile()
            server.release("delete entity-b/one")
        }
        until("The delete did not end") { gone != null }
        assertNull(library.deletion.value)
        return gone!!
    }

    private fun upload(id: String) = Track(id, id, uploadEntity = "entity-$id")

    private fun deletes() = server.asked.filter { it.startsWith("delete") }

    private fun onPhone() = model.services.offline.index.entries.value.map { it.track.id }.sorted()

    @Test
    fun severalUploadsAreDeletedEachByItsOwnEntity() {
        openLoaded()
        assertEquals(2, delete(upload("a"), upload("b")))
        assertEquals(listOf("delete entity-a/one", "delete entity-b/one"), deletes())
        assertEquals(emptyList<String>(), ids(uploads))
        assertEquals(emptyList<String>(), onPhone())
    }

    @Test
    fun anUploadThatIsRefusedStaysAndTheRestStillGo() {
        openLoaded()
        server.refused += "delete entity-b"
        assertEquals(2, delete(upload("a"), upload("b"), upload("c")))
        assertEquals(listOf("b"), ids(uploads))
        assertEquals(listOf("b"), onPhone())
    }

    @Test
    fun aDownloadGoesWithItsSongAndTheProgressSaysHowFarItIs() {
        openLoaded()
        delete(upload("a"), upload("b"), upload("c")) {
            assertEquals(listOf("b", "c"), onPhone())
            assertEquals(1, library.deletion.value?.done?.value)
            assertEquals(3, library.deletion.value?.total)
        }
    }

    @Test
    fun withoutANetworkTheRestAreNotTried() {
        openLoaded()
        server.broken += "delete entity-b"
        assertEquals(1, delete(upload("a"), upload("b"), upload("c")))
        assertEquals(listOf("delete entity-a/one", "delete entity-b/one"), deletes())
        assertEquals(listOf("b", "c"), ids(uploads))
        assertEquals(listOf("b", "c"), onPhone())
    }

    @Test
    fun stopLeavesTheSongsAfterTheOneBeingDeleted() {
        openLoaded()
        assertEquals(2, delete(upload("a"), upload("b"), upload("c")) { library.stopDeleting() })
        assertEquals(listOf("c"), ids(uploads))
        assertEquals(listOf("c"), onPhone())
    }

    @Test
    fun anotherChannelEndsTheDeleting() {
        openLoaded()
        assertEquals(2, delete(upload("a"), upload("b"), upload("c")) { switchChannel() })
        assertEquals(listOf("delete entity-a/one", "delete entity-b/one"), deletes())
    }

    @Test
    fun signingOutEndsTheDeleting() {
        openLoaded()
        assertEquals(2, delete(upload("a"), upload("b"), upload("c")) {
            val before = model.account.epoch.value
            model.account.signOut()
            until("Not signed out") { model.account.epoch.value != before }
        })
        assertEquals(listOf("delete entity-a/one", "delete entity-b/one"), deletes())
    }

    /** A 429 and a timeout are first asked again for some seconds: here only what follows. */
    @Test
    fun onlyWhatTheOthersWouldRunIntoEndsTheDeleting() {
        for (e in listOf(ApiError(429, ""), SocketTimeoutException(), UnknownHostException(), NotSignedIn(), OtherAccount(), ApiError(401, ""))) assertTrue("$e", endsDeleting(e))
        for (e in listOf(ApiError(404, ""), ApiError(400, ""), ApiError(500, ""))) assertFalse("$e", endsDeleting(e))
    }

    // ------------------------------------------------------------------ a network is back

    @Test
    fun aReturningNetworkLoadsTheFailedPartsAndLeavesTheOthers() {
        server.refused += listOf("albums", "history")
        openLoaded()
        assertTrue(remote.failed)

        server.refused.clear()
        server.edition = "second"
        networkBack()
        loaded("remoteJob")
        assertEquals(listOf("one second album"), titles(remote.albums))
        assertTrue(remote.history is Load.Ready)
        assertEquals(listOf("one first playlist"), titles(remote.playlists))
        assertEquals(listOf("one-first-liked"), ids(remote.liked))
        for (part in listOf("albums", "history")) assertEquals(part, 2, server.times("$part/one"))
        for (part in listOf("liked", "playlists", "artists")) assertEquals(part, 1, server.times("$part/one"))
        // Nobody looked at these.
        assertEquals(0, server.times("podcasts/one"))
        assertEquals(0, server.times("uploads/one"))
        assertNull(uploads)
    }

    @Test
    fun aReturningNetworkLoadsThePodcastsThatFailedAlongWithTheRest() {
        server.refused += listOf("albums", "podcasts")
        openLoaded()
        loadPodcasts()
        loadUploads()
        assertTrue(remote.podcasts is Load.Failed)

        server.refused.clear()
        networkBack()
        until("The podcasts did not load") { remote.podcasts is Load.Ready && remote.albums is Load.Ready }
        assertEquals(listOf("one first show"), titles(remote.podcasts))
        assertEquals(1, server.times("uploads/one"))
        assertEquals(1, server.times("playlists/one"))
    }

    @Test
    fun aReturningNetworkLoadsTheUploadsThatFailed() {
        server.refused += "uploads"
        openLoaded()
        loadPodcasts()
        loadUploads()
        assertTrue(uploads is Load.Failed)

        server.refused.clear()
        networkBack()
        until("The uploads did not load") { uploads is Load.Ready }
        assertEquals(listOf("one-first-upload"), ids(uploads))
        assertEquals(1, server.times("podcasts/one"))
        assertEquals(1, server.times("playlists/one"))
    }

    @Test
    fun aReturningNetworkAsksForNothingSignedOut() {
        open(signedIn = false)
        flow<RemoteLibrary>(library, "_remote").value = RemoteLibrary(failed, failed, failed, failed, failed, failed)
        flow<Load<List<Track>>?>(library, "_uploads").value = failed
        val before = loads()
        networkBack()
        assertEquals(before, loads())
        assertEquals(emptyList<String>(), server.asked.toList())
    }

    @Test
    fun aReturningNetworkAsksForNothingWhileTheLibraryWasNeverAskedFor() {
        openLoaded()
        // As it is before the first load.
        field(library, "remoteLoaded").set(library, false)
        flow<RemoteLibrary>(library, "_remote").value = RemoteLibrary(failed, failed, failed, failed, failed, failed)
        val before = loads()
        val asked = server.asked.toList()
        networkBack()
        assertEquals(before, loads())
        assertEquals(asked, server.asked.toList())
    }

    // ------------------------------------------------------------------ another account or language

    @Test
    fun anotherChannelClearsEveryPartAtOnce() {
        openLoaded()
        loadPodcasts()
        loadUploads()

        server.hold("liked/two", "playlists/two", "albums/two", "artists/two", "history/two")
        switchChannel()
        assertEquals(RemoteLibrary(), remote)
        assertNull(uploads)
        assertEquals(emptySet<String>(), likes.onAccount.value)
    }

    @Test
    fun signingOutClearsEveryPart() {
        openLoaded()
        loadPodcasts()
        loadUploads()

        val before = model.account.epoch.value
        model.account.signOut()
        until("Not signed out") { model.account.epoch.value != before }
        assertEquals(RemoteLibrary(), remote)
        assertNull(uploads)
        assertEquals(emptySet<String>(), likes.onAccount.value)
        assertEquals(emptyList<String>(), keptLiked())
    }

    @Test
    fun aLateAnswerForTheOldAccountIsNotShownToTheNewOne() {
        val old = arrayOf("liked/one", "playlists/one", "podcasts/one", "uploads/one")
        server.hold(*old)
        open()
        library.loadPodcasts()
        library.loadUploads()
        until("Not all asked for") { old.all { server.times(it) == 1 } }
        val first = loads().filterNotNull()

        switchChannel()
        loaded("remoteJob")
        loadPodcasts()
        loadUploads()
        server.release(*old)
        ended(first)

        assertEquals(listOf("two-first-liked"), ids(remote.liked))
        assertEquals(listOf("two first playlist"), titles(remote.playlists))
        assertEquals(listOf("two first show"), titles(remote.podcasts))
        assertEquals(listOf("two-first-upload"), ids(uploads))
        assertEquals(setOf("two-first-liked"), likes.onAccount.value)
        assertEquals(listOf("two-first-liked"), keptLiked())
    }

    @Test
    fun aLateQuietReloadForTheOldAccountIsNotShownToTheNewOne() {
        openLoaded()
        server.hold("playlists/one", "albums/one")
        val reloads = started(scopeOf(model)) {
            library.reloadPlaylists()
            library.reloadAlbums()
        }
        until("Not asked for") { server.times("playlists/one") == 2 && server.times("albums/one") == 2 }

        switchChannel()
        loaded("remoteJob")
        server.release("playlists/one", "albums/one")
        ended(reloads)

        assertEquals(listOf("two first playlist"), titles(remote.playlists))
        assertEquals(listOf("two first album"), titles(remote.albums))
    }

    // ------------------------------------------------------------------ liked songs

    @Test
    fun likedSongsShowBeforeTheLastPageAndRetryWhereTheyStopped() {
        server.paged = true
        server.hold("more/one")
        server.refused += "more"
        open()
        until("No continuation") { server.times("more/one") == 1 }
        model.services.offline.likedIds.set(listOf("kept"))
        assertEquals(Load.Loading, remote.liked)
        assertEquals(listOf("one-first-liked"), remote.likedPreview?.map { it.id })
        assertTrue(likes.isLiked("one-first-liked"))
        assertEquals(false, field(likes, "listed").get(likes))
        server.release("more/one")
        loaded("remoteJob")
        assertTrue(remote.liked is Load.Failed)
        assertEquals(listOf("kept"), keptLiked())
        assertEquals(listOf("one-first-liked"), remote.likedPreview?.map { it.id })

        server.refused -= "more"
        library.retryFailed()
        loaded("remoteJob")
        val all = listOf("one-first-liked", "one-first-last")
        assertEquals(all, ids(remote.liked))
        assertEquals(all, keptLiked())
        assertNull(remote.likedPreview)
        assertEquals(1, server.times("liked/one"))
        assertEquals(2, server.times("more/one"))
    }

    @Test
    fun confirmedEditsWinOverALateLikedPage() {
        server.paged = true
        server.hold("more/one")
        open()
        until("No continuation") { server.times("more/one") == 1 }
        ended(started(scopeOf(likes)) { library.toggleLike(Track("one-first-liked", "Old")) {} })
        ended(started(scopeOf(likes)) { library.toggleLike(Track("new", "New")) {} })
        until("Edits missing") { remote.likedPreview?.map { it.id } == listOf("new") }
        server.release("more/one")
        loaded("remoteJob")
        val all = listOf("new", "one-first-last")
        assertEquals(all, ids(remote.liked))
        assertEquals(all.toSet(), likes.onAccount.value)
        assertEquals(all, keptLiked())
    }

    @Test
    fun aLikedPageOverridesAnEarlierNegativeLookup() {
        server.paged = true
        server.hold("liked/one", "more/one")
        open()
        val id = "one-first-liked"
        ended(started(scopeOf(likes)) { likes.lookUpLike(id) })
        assertEquals(1, server.times("lookup/one"))
        assertTrue(!likes.isLiked(id))
        server.release("liked/one")
        until("No continuation") { server.times("more/one") == 1 }
        assertTrue(likes.isLiked(id))
        server.releaseAll()
        loaded("remoteJob")
        assertTrue(likes.isLiked(id))
    }

    @Test
    fun aDislikeDuringTheReadStaysOutOfTheListAndOfflineIds() {
        server.paged = true
        server.hold("more/one")
        open()
        until("No continuation") { server.times("more/one") == 1 }
        val song = remote.likedPreview!!.single()
        ended(started(scopeOf(likes)) { library.toggleDislike(song, {}) })
        assertEquals(1, server.times("dislike/one"))
        assertTrue(remote.likedPreview!!.isEmpty())
        server.releaseAll()
        loaded("remoteJob")
        assertEquals(listOf("one-first-last"), ids(remote.liked))
        assertEquals(listOf("one-first-last"), keptLiked())
        assertTrue(!likes.isLiked(song.id) && likes.isDisliked(song.id))
    }

    @Test
    fun aLongListContinuesPastFiftyContinuationsWithoutRetry() {
        server.paged = true
        server.extraPages = InnerTube.MAX_PLAYLIST_PAGES
        openLoaded()
        assertEquals(InnerTube.MAX_PLAYLIST_PAGES + 1, server.times("more/one"))
        assertEquals(InnerTube.MAX_PLAYLIST_PAGES + 2, ids(remote.liked)?.size)
        assertEquals(ids(remote.liked), keptLiked())
    }

    @Test
    fun aRefusedLikeLetsTheNextPageSetTheHeart() {
        server.paged = true
        server.hold("more/one")
        open()
        until("No continuation") { server.times("more/one") == 1 }
        val song = Track("one-first-last", "Last")
        server.refused += "like"
        ended(started(scopeOf(likes)) { library.toggleLike(song) {} })
        assertTrue(!likes.isLiked(song.id))
        server.releaseAll()
        loaded("remoteJob")
        assertTrue(likes.isLiked(song.id))
    }

    @Test
    fun twoRefusedEditsRestoreTheLastConfirmedState() {
        openLoaded()
        val song = Track("new", "New")
        server.refused += "like"
        server.hold("like/one")
        val edits = started(scopeOf(likes)) {
            library.toggleLike(song) {}
            library.toggleLike(song) {}
        }
        server.releaseAll()
        ended(edits)
        assertTrue(!likes.isLiked(song.id))
        likes.accountPage(listOf(song.id))
        assertTrue(likes.isLiked(song.id))
    }

    @Test
    fun aFailedLikeCannotUndoANewerDislikeOrLetAPageOverrideIt() {
        openLoaded()
        val song = Track("new", "New")
        server.refused += "like"
        server.hold("like/one", "dislike/one")
        val edits = started(scopeOf(likes)) {
            library.toggleLike(song) {}
            library.toggleDislike(song, {})
        }
        server.release("like/one")
        until("No dislike") { server.times("dislike/one") == 1 }
        likes.accountPage(listOf(song.id))
        assertTrue(likes.isDisliked(song.id) && !likes.isLiked(song.id))
        server.releaseAll()
        ended(edits)
        likes.accountPage(listOf(song.id))
        assertTrue(likes.isDisliked(song.id) && !likes.isLiked(song.id))
    }

    @Test
    fun aChannelSwitchCancelsTheContinuationAndDropsThePreview() {
        server.paged = true
        server.hold("more/one", "liked/two")
        open()
        until("No continuation") { server.times("more/one") == 1 }
        val old = job("remoteJob")!!
        switchChannel()
        assertTrue(old.isCancelled)
        assertNull(remote.likedPreview)
        server.paged = false
        server.releaseAll()
        loaded("remoteJob")
        ended(listOf(old))
        assertEquals(listOf("two-first-liked"), ids(remote.liked))
        assertEquals(listOf("two-first-liked"), keptLiked())
        assertEquals(setOf("two-first-liked"), likes.onAccount.value)
    }

    @Test
    fun aSavedSessionReadLateKeepsTheLikedIds() {
        open(signedIn = false)
        model.services.offline.likedIds.set(listOf("kept-liked"))
        assertEquals(listOf("kept-liked"), keptLiked())

        // Nothing is answered about the likes, so what is kept is what the phone had.
        server.refused += "liked"
        val before = model.account.epoch.value
        model.services.api.account = Session(cookie = "SAPISID=made-up")
        flow<Int>(model.services, "_accountFound").value++
        until("The session was not taken up") { model.account.epoch.value != before && job("remoteJob") != null }
        loaded("remoteJob")
        assertEquals(listOf("kept-liked"), keptLiked())
    }

    @Test
    fun likedIdsAreNotCarriedToTheNextAccount() {
        openLoaded()
        assertEquals(setOf("one-first-liked"), likes.onAccount.value)
        assertEquals(listOf("one-first-liked"), keptLiked())

        // The next account's Liked list can't be read: it has none of the last one's either.
        server.refused += "liked"
        switchChannel()
        loaded("remoteJob")
        assertEquals(emptySet<String>(), likes.onAccount.value)
        assertEquals(emptyList<String>(), keptLiked())
    }

    /** The songs disliked here, once what was to be written is. */
    private fun keptDisliked(): List<String> {
        val kept = model.services.offline.dislikedIds
        runBlocking { kept.loaded() }
        return kept.ids.value
    }

    @Test
    fun aDislikeIsKeptUntilItIsTakenBack() {
        openLoaded()
        val (a, b, c) = listOf("a", "b", "c").map { Track(it, it) }
        fun rate(change: () -> Unit) = ended(started(scopeOf(likes)) { change() })
        for (t in listOf(a, b, c)) rate { library.toggleDislike(t, {}) }
        assertEquals(setOf("a", "b", "c"), keptDisliked().toSet())
        rate { library.toggleDislike(a, {}) }
        rate { library.toggleLike(b) {} }
        assertEquals(listOf("c"), keptDisliked())
        switchChannel()
        assertEquals(emptyList<String>(), keptDisliked())
        assertTrue(!likes.isDisliked("c"))
    }

    @Test
    fun dislikesFromBeforeAreThereAfterAStart() {
        YtmServices.get(context).offline.dislikedIds.set(listOf("before"))
        openLoaded()
        until("The dislike was forgotten") { likes.isDisliked("before") }
        // Liked since, on another device.
        likes.accountPage(listOf("before"))
        assertTrue(!likes.isDisliked("before"))
        assertEquals(emptyList<String>(), keptDisliked())
    }

    @Test
    fun aLikeTakenLateIsNotTheNextAccounts() {
        openLoaded()
        server.hold("like/one")
        val sent = started(scopeOf(likes)) { library.toggleLike(Track("late", "Late")) {} }
        until("The like was not sent") { server.times("like/one") == 1 }

        switchChannel()
        loaded("remoteJob")
        server.release("like/one")
        ended(sent)

        assertEquals(listOf("two-first-liked"), ids(remote.liked))
        assertEquals(setOf("two-first-liked"), likes.onAccount.value)
        assertEquals(listOf("two-first-liked"), keptLiked())
    }

    @Test
    fun anUnlikeRefusedLateIsNotTheNextAccounts() {
        openLoaded()
        server.hold("like/one")
        val sent = started(scopeOf(likes)) { library.toggleLike(Track("one-first-liked", "Liked")) {} }
        until("The unlike was not sent") { server.times("like/one") == 1 }

        switchChannel()
        loaded("remoteJob")
        server.refused += "like"
        server.release("like/one")
        ended(sent)

        assertEquals(setOf("two-first-liked"), likes.onAccount.value)
    }
}

/**
 * Answers the app's requests in place of the network, with lists named after the channel asking
 * ("one", the account's own, or "two") and [edition]. What it was asked for is in [asked] as
 * "part/channel".
 */
internal class MadeUpServer : Interceptor {
    val asked = CopyOnWriteArrayList<String>()

    /** Parts that are turned down while in here. */
    val refused: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Parts whose request doesn't get through while in here. */
    val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile var paged = false
    @Volatile var offline = false
    @Volatile var extraPages = 0
    @Volatile var edition = "first"

    private val gates = ConcurrentHashMap<String, CountDownLatch>()

    // Held requests wait in here: none of them may keep another from being sent.
    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(this)
        .dispatcher(Dispatcher().apply { maxRequestsPerHost = 64 })
        .build()

    /** Keeps the answers to [keys] back until [release]. */
    fun hold(vararg keys: String) {
        for (k in keys) gates[k] = CountDownLatch(1)
    }

    fun release(vararg keys: String) {
        for (k in keys) gates.remove(k)?.countDown()
    }

    fun releaseAll() = release(*gates.keys.toTypedArray())

    fun times(key: String) = asked.count { it == key }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val who = request.header("X-Goog-PageId") ?: "one"
        val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
        val part = part(request.url.encodedPath, body)
        if (part != null) {
            val gate = gates["$part/$who"]
            asked += "$part/$who"
            gate?.await(10, TimeUnit.SECONDS)
            if (part in broken) throw UnknownHostException("made up")
        }
        if (part == "more" && offline) throw java.net.ConnectException()
        val text = when {
            part == "more" && times("more/$who") <= extraPages -> {
                val n = times("more/$who")
                """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[${row("song-$n")}],"continuations":[{"nextContinuationData":{"continuation":"liked-more-$n"}}]}}}"""
            }
            part != null -> answer(part, "$who $edition")
            request.url.host == "music.youtube.com" && request.url.encodedPath == "/" -> PAGE
            else -> "{}"
        }
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            // Not one of the refusals that are tried again after a wait.
            .code(if (part != null && part in refused) 404 else 200)
            .message("made up")
            .body(text.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun part(path: String, body: String): String? = when {
        path.endsWith("/next") && "one-first-liked" in body -> "lookup"
        path.endsWith("/like/dislike") -> "dislike"
        path.endsWith("/like/like") || path.endsWith("/like/removelike") -> "like"
        path.endsWith("/delete_privately_owned_entity") -> "delete " + body.substringAfter("\"entityId\":\"").substringBefore('"')
        !path.endsWith("/browse") -> null
        "4qmFsgIrEhdGRW11c2ljX2xpa2VkX3BsYXlsaXN0cx" in body -> "playlists"
        "4qmFsgIoEhRGRW11c2ljX2xpa2VkX2FsYnVtcx" in body -> "albums"
        "\"VLLM\"" in body -> "liked"
        "liked-more" in body -> "more"
        "\"FEmusic_library_corpus_artists\"" in body -> "artists"
        "\"FEmusic_history\"" in body -> "history"
        "\"${Uploads.TRACKS}\"" in body -> "uploads"
        "\"FEmusic_library_non_music_audio_list\"" in body -> "podcasts"
        else -> null
    }

    /** [from] is the channel and the edition, as in "one first". */
    private fun answer(part: String, from: String): String {
        val id = from.replace(' ', '-')
        val next = if (paged) ""","continuations":[{"nextContinuationData":{"continuation":"liked-more"}}]""" else ""
        return when (part) {
            "lookup" -> """{"playerOverlays":{"playerOverlayRenderer":{"actions":[{"likeButtonRenderer":{"target":{"videoId":"one-first-liked"},"likeStatus":"INDIFFERENT"}}]}}}"""
            "more" -> """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[${row("$id-liked")},${row("$id-last")}]}}}"""
            "liked" -> """{"contents":{"twoColumnBrowseResultsRenderer":{""" +
                tabs("""{"musicResponsiveHeaderRenderer":{"title":${runs("Liked Music")}}}""") +
                ""","secondaryContents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${row("$id-liked")}]$next}}]}}}}}"""
            "playlists", "albums" -> """{"continuationContents":{"sectionListContinuation":{"contents":[""" +
                """{"gridRenderer":{"items":[${card("$from ${part.removeSuffix("s")}")}]}}]}}}"""
            "uploads" -> """{"contents":{"singleColumnBrowseResultsRenderer":{""" +
                tabs("""{"musicShelfRenderer":{"contents":[${row("$id-upload")}]}}""") + "}}}"
            "podcasts" -> """{"continuationContents":{"gridContinuation":{"items":[${card("$from show")}]}}}"""
            // No artists, no history.
            else -> "{}"
        }
    }

    private fun runs(text: String) = """{"runs":[{"text":"$text"}]}"""

    private fun tabs(content: String) = """"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[$content]}}}}]"""

    private fun row(id: String) = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},""" +
        """"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":${runs(id)}}}]}}"""

    private fun card(title: String) = """{"musicTwoRowItemRenderer":{"title":${runs(title)},""" +
        """"navigationEndpoint":{"watchPlaylistEndpoint":{"playlistId":"PL $title"}}}}"""

    private companion object {
        /** As much of the website's page as is read from it. */
        const val PAGE = """{"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"made-up","INNERTUBE_CLIENT_VERSION":"1.0"}"""
    }
}
