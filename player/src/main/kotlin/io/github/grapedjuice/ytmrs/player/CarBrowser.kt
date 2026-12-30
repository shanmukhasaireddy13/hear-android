package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionError
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The media session's library, for Android Auto and whatever else browses it: what is in a
 * node, a search, and what a press or a spoken request plays. Who may ask at all is decided
 * when they connect ([SessionButtons.onConnect]). Everything comes in on the main thread and is
 * answered from [scope].
 */
@OptIn(UnstableApi::class)
internal class CarBrowser(
    context: Context,
    private val services: YtmServices,
    private val scope: CoroutineScope,
    private val main: Handler,
    /** Done once the saved queue is back in the player. */
    private val restored: CompletableDeferred<Unit>,
    /** Where it plays while a computer is picked. */
    private val outside: OutsideStarts,
) {
    private val library = CarLibrary(context, services, scope)
    private val voice = CarVoice(context, services, library)
    private var session: MediaLibrarySession? = null

    /** Counts what was asked to play: only the last one does, however long the ones before it take to be found. */
    private var asked = 0

    /** Pictures side by side for what opens, rows for songs. */
    private val style: LibraryParams = LibraryParams.Builder().setExtras(
        Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        },
    ).build()

    /** Tells whoever has a node open when what is in it changes, until [detach]. Nothing is loaded for it until it is asked for again. */
    fun attach(session: MediaLibrarySession) {
        this.session = session
        services.library?.let { l ->
            follow(l.likedListChanges, CarIds.LIKED)
            follow(l.playlistChanges, CarIds.PLAYLISTS)
            follow(l.accountChanges, CarIds.HOME, CarIds.LIBRARY, CarIds.LIKED, CarIds.PLAYLISTS, CarIds.ALBUMS, CarIds.ARTISTS) { library.forget() }
        }
        follow(services.offline.index.entries.map { all -> all.count { it.size > 0 } }.distinctUntilChanged(), CarIds.DOWNLOADS)
        follow(services.online, CarIds.HOME)
    }

    fun detach() {
        session = null
    }

    private fun follow(changes: Flow<*>, vararg nodes: String, first: () -> Unit = {}) {
        scope.launch {
            changes.drop(1).collectLatest {
                // Several changes at once are one, and the account needs a moment to list a new like.
                delay(SETTLE_MS)
                first()
                nodes.forEach { library.forget(it) }
                main.post { nodes.forEach { session?.notifyChildrenChanged(it, Int.MAX_VALUE, null) } }
            }
        }
    }

    // ------------------------------------------------------------------ browsing

    fun root(): ListenableFuture<LibraryResult<MediaItem>> = answer { LibraryResult.ofItem(library.node(CarIds.ROOT), style) }

    fun item(id: String): ListenableFuture<LibraryResult<MediaItem>> = answer {
        val item = if (CarIds.isNode(id)) library.node(id) else CarIds.play(id)?.let { p -> p.song?.let { library.song(p.list, it) } }
        if (item == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) else LibraryResult.ofItem(item, null)
    }

    fun children(node: String, page: Int, size: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = answer {
        if (CarIds.isNode(node)) LibraryResult.ofItemList(CarPages.page(library.children(node), page, size), params) else LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
    }

    /** Looks for [query] and says how much there is; [found] then has it. */
    fun search(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> {
        scope.launch {
            val count = try {
                library.found(query).size
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "the car's search failed: ${e.javaClass.simpleName}")
                0
            }
            main.post { if (this@CarBrowser.session === session) session.notifySearchResultChanged(browser, query, count, params) }
        }
        return Futures.immediateFuture(LibraryResult.ofVoid(params))
    }

    fun found(query: String, page: Int, size: Int, params: LibraryParams?): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
        answer { LibraryResult.ofItemList(CarPages.page(library.found(query), page, size), params) }

    private fun <T : Any> answer(find: suspend () -> LibraryResult<T>): ListenableFuture<LibraryResult<T>> {
        val result = SettableFuture.create<LibraryResult<T>>()
        scope.launch {
            try {
                result.set(find())
            } catch (e: CancellationException) {
                result.cancel(false)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "a list for the car did not load: ${e.javaClass.simpleName}")
                result.set(LibraryResult.ofError(SessionError.ERROR_IO))
            }
        }
        return result
    }

    // ------------------------------------------------------------------ playing

    /**
     * What [items] play when they come from the car or a spoken request, or null when they are
     * songs as the app itself sends them. [queue] makes the player's queue of what was found.
     * The answer fails when there is nothing to put in the player's place, which leaves it as it is:
     * nothing was found, or a computer that is picked plays it.
     */
    fun play(
        player: Player,
        items: List<MediaItem>,
        index: Int,
        queue: (List<MediaItem>, Int) -> MediaSession.MediaItemsWithStartPosition,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition>? {
        val item = items.getOrNull(index) ?: items.firstOrNull()
        val number = ++asked
        val press = item?.let { CarIds.play(it.mediaId) }
        if (item == null || (press == null && item.mediaId.isNotEmpty())) return null
        val request = item.requestMetadata
        val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        if (press == null && request.mediaUri != null) {
            result.setException(UnsupportedOperationException("an address is not played"))
            return result
        }
        // A computer that is picked is connected to while the songs are looked for.
        if (outside.picked) scope.launch(Dispatchers.Main.immediate) { outside.reach() }
        scope.launch {
            try {
                val found = try {
                    if (press != null) library.pressed(press) else spoken(player, request)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "what the car asked for did not load: ${e.javaClass.simpleName}")
                    null
                }
                withContext(Dispatchers.Main) {
                    val there = found != null && outside.reach()
                    val wanted = found?.takeIf { number == asked }
                    if (there && wanted != null) {
                        outside.play(wanted)
                        result.setException(UnsupportedOperationException("the computer plays"))
                    } else {
                        start(player, wanted, result, queue)
                    }
                }
            } catch (e: CancellationException) {
                result.cancel(false)
                throw e
            }
        }
        return result
    }

    /**
     * The command for "play X" that the phone's assistant opened the app with. The app's screens
     * send it and not a song without a name, which they would show until the real one is found.
     */
    fun command(queue: (List<MediaItem>, Int) -> MediaSession.MediaItemsWithStartPosition) = SessionButton(
        SessionActions.PLAY_SPOKEN,
        press = { player, args ->
            val request = MediaItem.RequestMetadata.Builder().setSearchQuery(args.getString(SessionActions.WORDS).orEmpty()).setExtras(args).build()
            val answer = play(player, listOf(MediaItem.Builder().setRequestMetadata(request).build()), 0, queue)
            answer?.addListener({
                // Answered on the main thread. With nothing found the queue stays as it is.
                runCatching { answer.get() }.getOrNull()?.let {
                    player.setMediaItems(it.mediaItems, it.startIndex, it.startPositionMs)
                    player.prepare()
                    player.play()
                }
            }, Runnable::run)
        },
    )

    /** What was asked for by voice. "Play some music" goes on with the queue there is, and then finds nothing to put in its place. */
    private suspend fun spoken(player: Player, request: MediaItem.RequestMetadata): CarFound? {
        val r = VoiceRequest.of(request.searchQuery.orEmpty(), request.extras)
        if (r.anything) {
            restored.await()
            if (withContext(Dispatchers.Main) { if (outside.reach()) outside.goOn() else goOn(player) }) return null
        }
        return voice.find(r)
    }

    /** Plays the queue there is; false when there is none. */
    private fun goOn(player: Player): Boolean {
        if (player.mediaItemCount == 0) return false
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        if (player.playbackState == Player.STATE_ENDED) player.seekToDefaultPosition()
        player.play()
        return true
    }

    /** Puts [found] in the queue's place by answering [result], as the app's own screens do ([PlayerController.play]). */
    private fun start(
        player: Player,
        found: CarFound?,
        result: SettableFuture<MediaSession.MediaItemsWithStartPosition>,
        queue: (List<MediaItem>, Int) -> MediaSession.MediaItemsWithStartPosition,
    ) {
        val jam = services.jam
        val picked = found?.tracks?.getOrNull(found.index)
        if (found == null || picked == null) {
            result.setException(UnsupportedOperationException("nothing to play"))
            return
        }
        // A guest asks the host for the song; a whole list is not theirs to put on.
        if (jam.guest) {
            if (found.whole) jam.addOne() else jam.guestPlay(picked, card = found.radio)
            result.setException(UnsupportedOperationException("the host plays"))
            return
        }
        if (found.radio) {
            // Hosting, what people queued stays after the song, and no radio takes its place.
            if (jam.host && player.mediaItemCount > 0) {
                playInJam(player, picked)
                result.setException(UnsupportedOperationException("in the jam's queue"))
                return
            }
            services.queueSettings.source.value = found.source
            services.hidden.playing(emptyList(), null)
            services.hidden.picked = picked.id
            QueueStarts.next()
            jam.queueReplaced()
            result.set(queue(listOf(picked.toMediaItem(radio = true)), 0))
            return
        }
        val (list, from) = QueuePlan.withoutExplicit(found.tracks, found.index, services.playbackPrefs.hideExplicit.value)
        if (list.isEmpty()) {
            result.setException(UnsupportedOperationException("nothing left to play"))
            return
        }
        val queued = jam.toCome(player)
        QueueStarts.next()
        jam.queueReplaced()
        services.queueSettings.source.value = found.source
        services.hidden.playing(found.tracks, found.source)
        val at = if (found.whole) list.indexOfFirst { !services.hidden.skips(it, Origin.Context) }.coerceAtLeast(0) else from
        val first = list[at].id
        services.hidden.picked = first
        val songs = list.map { it.toMediaItem() }
        result.set(queue(songs.take(at + 1) + queued + songs.drop(at + 1), at))
        // A new list gets a fresh shuffle that starts with its song, so every other one still
        // plays after it. The session has put the list in by the time this runs.
        main.post {
            if (player.shuffleModeEnabled && player.currentMediaItem?.goesBy(first) == true) {
                player.shuffleModeEnabled = false
                player.shuffleModeEnabled = true
            }
        }
    }

    private fun playInJam(player: Player, track: Track) {
        if (player.currentMediaItem?.mediaId == track.id || track.uploaded) return
        val at = player.currentMediaItemIndex + 1
        services.hidden.picked = track.id
        player.addMediaItem(at, services.jam.hostEntry(track.toMediaItem(origin = Origin.User), false))
        player.seekTo(at, 0)
        player.prepare()
        player.play()
    }

    private companion object {
        const val TAG = "aeri"

        /** How long a change waits for the next one. */
        const val SETTLE_MS = 1_500L
    }
}

/** The session's callback, with the library's questions passed on to [library]. The service answers the rest. */
@OptIn(UnstableApi::class)
internal abstract class CarCallback(private val library: CarBrowser) : MediaLibrarySession.Callback {
    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> =
        library.root()

    override fun onGetItem(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, mediaId: String): ListenableFuture<LibraryResult<MediaItem>> =
        library.item(mediaId)

    override fun onGetChildren(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = library.children(parentId, page, pageSize, params)

    override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> =
        library.search(session, browser, query, params)

    override fun onGetSearchResult(
        session: MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = library.found(query, page, pageSize, params)
}
