package io.github.grapedjuice.ytmrs.player

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.Refused
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.player.link.LinkAhead
import io.github.grapedjuice.ytmrs.player.link.LinkControlPart
import io.github.grapedjuice.ytmrs.player.link.LinkPart
import io.github.grapedjuice.ytmrs.player.sources.SourcesAhead
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext

/**
 * Owns the player. Running as a media library service gives background play, the media
 * notification, lock screen and headset/Bluetooth buttons, and the car its lists ([CarBrowser]).
 */
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private lateinit var services: YtmServices
    private var radioJob: Job? = null

    /** What runs beside the player, in the order it hears the player's events: a feature adds its own. */
    private var parts: List<PlaybackPart> = emptyList()
    private lateinit var rules: QueueRules
    private lateinit var lastQueue: LastQueuePart
    private lateinit var staleStreams: StaleStreams

    /** The buttons the notification and the system's controls show besides Play and skip. */
    private lateinit var buttons: SessionButtons

    /** What the car browses and asks to play. */
    private lateinit var car: CarBrowser

    /** What is started outside the app's screens, for the computer when one is picked. */
    private lateinit var outside: OutsideStarts

    /** The picked computer's own media card. */
    private var computer: ComputerSession? = null

    /** Fade when pausing: turns the music down and up around a pause, and holds the song's normalized volume. */
    private lateinit var fader: PauseFader
    private lateinit var controls: Controls

    /**
     * The song whose radio could not be fetched (offline when it started): asked for again when
     * the network comes back, or as the song nears its end with nothing after it.
     */
    private var radioPending: String? = null
    private var radioTriedAt = 0L
    private val radioCheck = object : Runnable {
        override fun run() {
            val p = session?.player ?: return
            if (p.isPlaying) {
                val left = p.duration - p.currentPosition
                if (p.duration > 0 && left in 0..RADIO_RETRY_BEFORE_END_MS && !p.hasNextMediaItem()) retryRadio(lazy = true)
                main.postDelayed(this, RADIO_CHECK_MS)
            }
        }
    }

    /** The songs that failed: how often each is tried again, and when to stop rather than skip on. */
    private val failures = FailedSongs()

    /** Network failures retried in a row while online (a connection the network change cut). */
    private var netRetries = 0

    /** Playback stopped because the network went away; it starts again when it comes back. */
    private val networkWait = NetworkWait { publishWaiting() }
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** The queue on disk, put back when the service starts again. */
    private lateinit var store: QueueStore

    /** Done once the saved queue is back in the player (or there was none to put back). */
    private val restored = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val saveSoon = Runnable { saveQueue() }
    /** True after the app task is cleared so playback shifts into audio-only low-power mode. */
    private var lowPowerBackground = false

    private fun saveIntervalMs(): Long = if (lowPowerBackground) BACKGROUND_SAVE_EVERY_MS else SAVE_EVERY_MS

    /**
     * Switches between normal foreground mode and battery-focused audio-only background mode.
     * In background mode, hardware audio offload is enabled when no software DSP is required,
     * wake locks use local mode for cached/downloaded tracks, and periodic saves slow to 2 min.
     */
    @OptIn(UnstableApi::class)
    private fun setLowPowerBackground(enabled: Boolean) {
        if (lowPowerBackground == enabled) return
        lowPowerBackground = enabled
        val active = ((session?.player as? JamGuardPlayer)?.wrappedPlayer as? SwapPlayer)?.active ?: return
        val offloadMode = if (enabled && !services.playbackPrefs.eqOn.value && !services.playbackPrefs.tempoOn.value) {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        }
        val offload = TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(offloadMode)
            .setIsGaplessSupportRequired(false)
            .setIsSpeedChangeSupportRequired(false)
            .build()
        active.trackSelectionParameters = active.trackSelectionParameters.buildUpon()
            .setAudioOffloadPreferences(offload)
            .build()
        val isLocal = active.currentMediaItem?.localConfiguration?.uri?.scheme in listOf("file", "content")
        if (enabled && isLocal) {
            active.setWakeMode(C.WAKE_MODE_LOCAL)
        }
        if (active.isPlaying) {
            main.removeCallbacks(saveWhilePlaying)
            main.postDelayed(saveWhilePlaying, saveIntervalMs())
        }
        Log.d(TAG, "background low-power audio mode: $enabled (offload=$offloadMode)")
    }

    private val saveWhilePlaying = object : Runnable {
        override fun run() {
            saveQueue()
            if (session?.player?.isPlaying == true) {
                services.playbackPrefs.noteListened(System.currentTimeMillis() / 1000)
                main.postDelayed(this, saveIntervalMs())
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val notifications = DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_playback_wave) }
        setMediaNotificationProvider(ComputerNotifications(notifications, ::decidesForeground) { main.post { triggerNotificationUpdate() } })
        services = YtmServices.get(this)
        val player = SwapPlayer(newPlayer(handleAudioFocus = true), main)
        fader = PauseFader(player, main, enabled = { services.playbackPrefs.fadeWhenPausing.value && player.elsewhere == null }, onPause = networkWait::over)
        player.addListener(Recovery(player))
        watchNetwork(player)
        player.setShuffleOrder(QueueShuffleOrder(IntArray(0)))
        rules = QueueRules(services, main)
        lastQueue = LastQueuePart(services, { queueNow(player) }) { queue, play -> putBack(player, queue, play) }
        val plug = PlugPart(this, services, main)
        staleStreams = StaleStreams(services, main)
        parts = listOf(
            rules,
            lastQueue,
            Sound(services, main, fader),
            PlayLog(services, main, onPlay = rules::heard),
            HiddenSkip(services),
            ListenPart(services, main),
            ResumePart(services, main),
            RadioRefill(services, main) { rules.heardIds },
            RepeatPart(services, main),
            SkipPart(services, main),
            SongFade(services, main),
            GapPart(services, main),
            plug,
            Crossfader(services, main, fader) { newPlayer(handleAudioFocus = false) },
            staleStreams,
            LikeWatch(services, main),
            PlayingNowPart(applicationContext, services, main),
            SoundInfoPart(services),
            SourcesAhead(services, main),
            LinkPart(
                services.link,
                queueNow = { queueNow(player) },
                putBack = { queue, play -> putBack(player, queue, play) },
                mayStart = { !services.jam.active && mayStart() },
                hides = { services.playbackPrefs.hideExplicit.value },
            ) {
                fader.pause {
                    player.pause()
                    // Paused by now, so it comes back from a speaker without a sound.
                    if (services.casting.active) services.casting.stop()
                }
            },
            LinkAhead(services.link, services),
            LinkControlPart(applicationContext, services, inForeground = ::inForeground, mayStart = ::mayStart) { session?.player },
        )
        parts.forEach { it.attach(player, scope) }
        store = QueueStore { java.io.File(filesDir, "queue.json") }
        player.addListener(Saver())
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                main.removeCallbacks(radioCheck)
                if (isPlaying && radioPending != null) main.postDelayed(radioCheck, RADIO_CHECK_MS)
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED)) publishWaiting()
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    // Release the network wake lock when playing local/downloaded files to save battery.
                    val scheme = player.currentMediaItem?.localConfiguration?.uri?.scheme
                    val local = scheme == "content" || scheme == "file"
                    (player as? SwapPlayer)?.active?.setWakeMode(if (local) C.WAKE_MODE_LOCAL else C.WAKE_MODE_NETWORK)
                }
            }
        })
        restoreQueue(player)
        services.jam.attach(player)
        // While in a jam the service stays up, paused or not, so the room is kept.
        services.onJamChanged = { main.post { triggerNotificationUpdate() } }
        // And while it plays on a speaker, which fetches its songs from here.
        scope.launch(Dispatchers.Main) {
            services.casting.state.drop(1).collect {
                // Whatever waited for the network does not start by itself where the music is now.
                networkWait.over()
                triggerNotificationUpdate()
            }
        }
        services.sleepTimer.target = object : SleepTarget {
            override val playing: Boolean
                get() = player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)

            // Stopped for the headphones, it does not start again with them after its time either.
            override fun pause() = fader.pause {
                plug.calledOff()
                player.pause()
            }

            override fun pauseAtEndOfSong(on: Boolean) {
                player.pauseAtEndOfMediaItems = on
            }

            override fun fade(ms: Long) = fader.dim(ms)
            override fun unfade() = fader.undim()
        }

        // Cover art over the same HTTP stack as everything else; the app's image loader reads it
        // through its disk cache when it gives one, so downloaded songs show their covers offline.
        val network = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(services.http))
        val direct = DataSourceBitmapLoader.Builder(this).setDataSourceFactory(network).build()
        val artwork = YtmServices.artworkLoader?.invoke(this, direct) ?: direct
        val onMain = scope + Dispatchers.Main.immediate
        outside = OutsideStarts(PickedComputer(services, onMain), onMain) {
            main.post {
                // A card brought back is drawn once its session has told of it; drawn now, it would be taken away.
                if (computer?.outsideChanged() != true) triggerNotificationUpdate()
            }
        }
        car = CarBrowser(this, services, scope, main, restored, outside)
        val callback = Callback(car)
        val spoken = car.command { found, index -> callback.newQueue(found, index, 0) }
        controls = Controls(player)
        buttons = SessionButtons(sessionButtons(this, services, controls) + spoken, main) { isSystemApp(this, it) }
        val forSession = sessionPlayer(player)
        // Tapping the notification opens the app's launcher activity.
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { intent ->
            PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        // Before the phone's session is built, so it hears of the phone's player first ([ComputerSession]).
        computer = ComputerSession(
            this, services, outside, player, { session?.player }, artwork, open, main, onMain,
            redraw = { triggerNotificationUpdate() }, gone = ::computerGone,
        )
        val builder = MediaLibrarySession.Builder(this, forSession, callback)
            .setBitmapLoader(CacheBitmapLoader(artwork))
        open?.let(builder::setSessionActivity)
        session = builder.build().also {
            buttons.attach(it, scope)
            car.attach(it)
        }
    }

    /**
     * Whether music may start here by itself. From Android 12 on the system stops a service that
     * begins to play while the app is away, unless it was playing (or paused a moment ago) already.
     */
    private fun mayStart(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || inForeground()

    /** The app is in view, or this service is in the foreground. */
    private fun inForeground(): Boolean {
        val app = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        return app.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    }

    /** A player as the app uses them: the one it starts with, or one that takes over from it. Each has a sound chain of its own. */
    @OptIn(UnstableApi::class, ExperimentalApi::class)
    private fun newPlayer(handleAudioFocus: Boolean): ExoPlayer {
        val attributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        return ExoPlayer.Builder(this, AudioChain.renderers(this, services))
            .setAudioAttributes(attributes, handleAudioFocus)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // With it on, the position the player tells can be up to 0.2 s old, so lyrics lag and jump.
            // This can go with Media3 1.12, which fixes it.
            .experimentalSetDynamicSchedulingEnabled(false)
            .setMediaSourceFactory(ResolvingMediaSource.Factory(services, scope, ::startsAt))
            .build()
    }

    /**
     * What the media session is given to control: the only place that chooses it. A jam guest's
     * controls (the notification's, a headset's, the app's) become requests to the host, and Play,
     * Next and Previous are for the computer while one is picked. While casting, the speaker's
     * player stands in front of the phone's in [player], for the session and every part alike.
     */
    @OptIn(UnstableApi::class)
    private fun sessionPlayer(player: SwapPlayer): Player {
        services.casting.attach(player)
        return JamGuardPlayer(player, services.jam, fader, outside)
    }

    /** How far into [item] the player is to start it: 0 unless it is the current song, waiting to load. */
    private suspend fun startsAt(item: MediaItem): Long = withContext(Dispatchers.Main) {
        val p = session?.player
        if (p == null || p.currentMediaItem?.mediaId != item.mediaId || p.playbackState == Player.STATE_READY) 0 else p.currentPosition.coerceAtLeast(0)
    }

    /** What the notification's own buttons do to the service. */
    @OptIn(UnstableApi::class)
    private inner class Controls(private val player: SwapPlayer) : ServiceControls, Player.Listener {
        override fun radioAfter(seed: String) {
            radioJob?.cancel()
            rules.newQueue()
            rules.heard(seed)
            startRadio(seed)
        }

        // A stopped player keeps its notification, which is right after an error but not here: it
        // has to go even while the app's screens hold the service.
        override fun close() {
            // The computer's card goes too, and the computer plays on.
            computer?.dismiss()
            fader.pause {
                player.pause()
                services.casting.stop()
                setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
                player.addListener(this)
                player.stop()
                stopSelf()
            }
        }

        /** Played again after [close]: the notification stays through errors as before. */
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_IDLE) return
            player.removeListener(this)
            setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_AFTER_STOP_OR_ERROR)
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /**
     * The app was swiped away in recent apps. With Stop music when the app is closed on, that does
     * what the notification's Close does (which is not there in a jam). Otherwise, and until the
     * settings are read, music that plays goes on, and a computer's card that holds the service
     * stays. Media3 pauses every session's player as it stops: the computer's card is taken away
     * first, so that never reaches the computer.
     */
    @OptIn(UnstableApi::class)
    override fun onTaskRemoved(rootIntent: Intent?) {
        val card = computer
        when {
            (!services.playbackPrefs.backgroundPlay.value || services.playbackPrefs.stopWhenClosed.value) && !services.jam.active -> controls.close()
            card?.holds == true -> {}
            else -> {
                if (card?.shown == true) card.dismiss()
                if (services.playbackPrefs.backgroundPlay.value && session?.player?.isPlaying == true) {
                    setLowPowerBackground(true)
                }
                super.onTaskRemoved(rootIntent)
            }
        }
    }

    @OptIn(UnstableApi::class)
    override fun onDestroy() {
        // First, so the place it got to is what the parts see and what is saved.
        services.casting.detach()
        main.removeCallbacks(saveSoon)
        main.removeCallbacks(saveWhilePlaying)
        main.removeCallbacks(radioCheck)
        parts.forEach { it.detach() }
        buttons.detach()
        car.detach()
        computer?.release()
        computer = null
        saveQueue()
        networkCallback?.let { cb ->
            try {
                getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
            } catch (_: IllegalArgumentException) {
            }
        }
        networkCallback = null
        services.sleepTimer.target = null
        fader.release()
        services.onJamChanged = null
        session?.player?.let { (it as? JamGuardPlayer)?.wrappedPlayer?.let(services.jam::detach) }
        services.setWaitingForNetwork(false)
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    /** Items from the UI carry only an id and metadata; the stream is resolved when they play. */
    @OptIn(UnstableApi::class)
    private inner class Callback(car: CarBrowser) : CarCallback(car) {
        override fun onConnectAsync(session: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.ConnectionResult> {
            if (controller.packageName == packageName) main.post { setLowPowerBackground(false) }
            return Futures.immediateFuture(buttons.onConnect(session, controller))
        }

        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean =
            computer?.phoneButton(intent) == true

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> = buttons.onCustomCommand(session, customCommand, args)

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            // A jam host's own songs are its turn in the jam.
            Futures.immediateFuture(mediaItems.map { services.jam.stampHostAdd(playable(it)) }.toMutableList())

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            car.play(mediaSession.player, mediaItems, startIndex) { found, index -> newQueue(found, index, 0) }
                ?: Futures.immediateFuture(newQueue(mediaItems, startIndex, startPositionMs))

        /** Readies the service for a new queue of [mediaItems], which the session puts in the player. */
        fun newQueue(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): MediaSession.MediaItemsWithStartPosition {
            val items = mediaItems.map(::playable)
            lastQueue.replacing()
            radioJob?.cancel()
            radioPending = null
            rules.newQueue()
            val only = items.singleOrNull()
            if (only != null && only.requestMetadata.extras?.getBoolean(EXTRA_RADIO) == true && !services.jam.guest) startRadio(only.mediaId)
            return MediaSession.MediaItemsWithStartPosition(items, startIndex, startPositionMs)
        }

        /**
         * Play pressed with nothing queued (a headset or Bluetooth button after the app was
         * closed, or the system's media controls): the queue saved last time, where it stopped.
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            // A jam guest plays the host's queue, not one from before.
            if (services.jam.guest) {
                result.setException(UnsupportedOperationException("in a jam"))
                return result
            }
            scope.launch {
                // The service may only just have started: its own restore goes first, so the two never mix.
                restored.await()
                main.post {
                    val player = ownPlayer(mediaSession.player)
                    val queue = player?.let(::queueNow)?.takeIf { it.allowed(services.playbackPrefs.hideExplicit.value) }
                    if (player == null || queue == null) {
                        result.setException(UnsupportedOperationException("nothing to resume"))
                        return@post
                    }
                    if (isForPlayback) {
                        // The session sets the items again itself: into an empty player, so the
                        // shuffle order waiting there is the one they get.
                        player.clearMediaItems()
                        readyFor(player, queue)
                    }
                    val items = queue.mediaItems().map(::playable)
                    // Only shown, by the system's controls after a restart: those take covers from the app and not from the web.
                    result.set(MediaSession.MediaItemsWithStartPosition(if (isForPlayback) items else items.map(::withOwnCover), queue.index, queue.positionMs))
                }
            }
            return result
        }

        private fun withOwnCover(item: MediaItem): MediaItem = item.buildUpon().setMediaMetadata(
            item.mediaMetadata.buildUpon().setArtworkUri(CoverUris.of(this@PlaybackService, item.mediaMetadata.artworkUri?.toString())).build(),
        ).build()

        private fun playable(item: MediaItem): MediaItem = item.buildUpon().setUri(ChunkedDataSource.uriFor(item.mediaId)).build()
    }

    private fun SavedQueue.mediaItems(): List<MediaItem> = items.map { it.track.toMediaItem(origin = it.origin).withMixed(it.mixed) }

    /** The player itself, behind the one the session hands out ([JamGuardPlayer]). */
    @OptIn(UnstableApi::class)
    private fun ownPlayer(player: Player?): SwapPlayer? = (if (player is JamGuardPlayer) player.wrappedPlayer else player) as? SwapPlayer

    /** Puts the saved queue back, paused where it stopped, unless something was played meanwhile. */
    @OptIn(UnstableApi::class)
    private fun restoreQueue(player: SwapPlayer) {
        scope.launch {
            val saved = try {
                // Once the settings are read: until then hidden songs only look allowed.
                services.playbackPrefs.loaded.await()
                services.hidden.loaded.await()
                store.read()?.takeIf { it.allowed(services.playbackPrefs.hideExplicit.value) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            main.post {
                if (saved != null && player.mediaItemCount == 0) {
                    readyFor(player, saved)
                    // Not prepared: nothing loads until Play is pressed.
                    player.setMediaItems(saved.mediaItems(), saved.index, saved.positionMs)
                }
                restored.complete(Unit)
            }
        }
    }

    /**
     * Readies the empty [player] for the songs of [queue], set next: where they were played
     * from, the modes, and the shuffle order they had, so the songs after the current one (and
     * before it) stay where they were.
     */
    @OptIn(UnstableApi::class)
    private fun readyFor(player: SwapPlayer, queue: SavedQueue) {
        services.queueSettings.source.value = queue.source
        services.hidden.playing(queue.items.filter { it.origin == Origin.Context }.map { it.track }, queue.source)
        queue.shuffleOrder()?.let { player.setShuffleOrder(QueueShuffleOrder.restoring(it)) }
        player.shuffleModeEnabled = queue.shuffle
        player.repeatMode = queue.repeatMode
    }

    /** Puts [queue] in the place of whatever is there (Undo), playing on when [play]. */
    @OptIn(UnstableApi::class)
    private fun putBack(player: SwapPlayer, queue: SavedQueue, play: Boolean) {
        radioJob?.cancel()
        radioPending = null
        rules.newQueue()
        // A list still loading for the queue there was is not for this one.
        QueueStarts.next()
        // Into an empty player, so the shuffle order waiting there is the one the songs get.
        player.clearMediaItems()
        readyFor(player, queue)
        player.setMediaItems(queue.mediaItems(), queue.index, queue.positionMs)
        player.prepare()
        player.playWhenReady = play
    }

    /** The queue and the place in it as they are now, or null when it is empty. */
    private fun queueNow(p: Player): SavedQueue? {
        if (p.mediaItemCount == 0) return null
        // With the lengths the player has learned: after a restart nothing is loaded to tell them. Learning one changes the timeline, and that saves the queue.
        val timeline = p.currentTimeline
        val window = Timeline.Window()
        val items = (0 until p.mediaItemCount).map { i ->
            p.getMediaItemAt(i).let { SavedItem(it.toTrack().withLength(timeline.getWindow(i, window).durationMs), it.origin, it.mixed) }
        }
        return SavedQueue(
            items, p.currentMediaItemIndex.coerceAtLeast(0), p.currentPosition.coerceAtLeast(0),
            p.shuffleModeEnabled, p.repeatMode, services.queueSettings.source.value,
            order = if (p.shuffleModeEnabled) QueuePlan.playOrder(PlayerQueue(p)) else null,
        )
    }

    /** Saves the queue and the place in it as they are now (the file is written off the main thread). */
    private fun saveQueue() {
        store.save(queueNow(session?.player ?: return))
    }

    /** Saves the queue a moment after it changes, and every so often while it plays. */
    private inner class Saver : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(
                    Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                    Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED,
                )
            ) {
                main.removeCallbacks(saveSoon)
                main.postDelayed(saveSoon, 500)
            }
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
                main.removeCallbacks(saveWhilePlaying)
                if (player.isPlaying) main.postDelayed(saveWhilePlaying, saveIntervalMs())
            }
        }
    }

    /**
     * Appends the song's radio, so playback goes on after it, unless something else was played
     * meanwhile. When it cannot be fetched (offline), it is asked for again later ([retryRadio]).
     */
    private fun startRadio(seed: String) {
        radioPending = null
        radioTriedAt = android.os.SystemClock.elapsedRealtime()
        radioJob = scope.launch {
            val tracks = try {
                services.api.radio(seed)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "no radio for $seed: ${redact(e.toString())}")
                main.post {
                    if (radioQueue(seed)) {
                        radioPending = seed
                        if (session?.player?.isPlaying == true) {
                            main.removeCallbacks(radioCheck)
                            main.postDelayed(radioCheck, RADIO_CHECK_MS)
                        }
                    }
                }
                return@launch
            }
            val banned = services.queueSettings.banned.value
            val clean = services.playbackPrefs.hideExplicit.value
            val hidden = services.hidden.state.value
            main.post {
                val p = session?.player ?: return@post
                if (!radioQueue(seed)) return@post
                // Not the song itself, nor the one a music video plays as, nor one the person added meanwhile.
                val queued = (0 until p.mediaItemCount).flatMapTo(HashSet()) { i -> p.getMediaItemAt(i).let { listOf(it.mediaId, it.listedId) } }
                val fresh = RadioRules.fresh(tracks, queued) { it.isBannedBy(banned) || hidden.hides(it) || services.lists.leavesOut(it) || (clean && it.explicit) }
                p.addMediaItems(fresh.map { it.toMediaItem(origin = Origin.Auto) })
            }
        }
    }

    /** The queue is still [seed] and songs the person added: anything else played instead means its radio is not wanted. */
    private fun radioQueue(seed: String): Boolean {
        val p = session?.player ?: return false
        return p.mediaItemCount >= 1 && p.getMediaItemAt(0).goesBy(seed) &&
            (1 until p.mediaItemCount).all { p.getMediaItemAt(it).origin == Origin.User }
    }

    /**
     * Asks again for a radio that could not be fetched: when the network is back, or ([lazy])
     * as the song nears its end with nothing after it. Never while offline, never more than
     * every [RADIO_RETRY_GAP_MS] for the lazy one, and not for a jam guest (the host's queue plays).
     */
    private fun retryRadio(lazy: Boolean) {
        val seed = radioPending ?: return
        if (services.jam.guest || !online() || radioJob?.isActive == true) return
        if (lazy && android.os.SystemClock.elapsedRealtime() - radioTriedAt < RADIO_RETRY_GAP_MS) return
        if (!radioQueue(seed)) {
            radioPending = null
            return
        }
        startRadio(seed)
    }

    /**
     * While in a jam or casting the service stays in the foreground, paused too, so the room or
     * the speaker is not dropped; and for a moment while something goes to a computer to play.
     *
     * There is one notification, whichever session asked: the computer's while its card is shown
     * ([ComputerSession]), which keeps the foreground only as long as it holds, else the phone's.
     * With the computer's card put away, the empty computer session is drawn, and Media3 takes
     * the notification away.
     */
    @OptIn(UnstableApi::class)
    override fun onUpdateNotificationAsync(session: MediaSession, startInForegroundRequired: Boolean): ListenableFuture<Void> {
        val keep = services.jam.active || services.casting.active || outside.holds
        val card = computer
        val theirs = card?.session
        return when {
            theirs != null && card.drawn -> super.onUpdateNotificationAsync(theirs, keep || card.holds)
            // Put away, a start of a moment ago brings no other card up: a new one brings this one back.
            theirs != null && card.putAway && !services.jam.active && !services.casting.active -> super.onUpdateNotificationAsync(theirs, false)
            // Its card is on the way: what holds the service up now stays until it is there.
            theirs != null && card.shown -> super.onUpdateNotificationAsync(this.session ?: session, keep || startInForegroundRequired || card.holds)
            else -> super.onUpdateNotificationAsync(this.session ?: session, keep || (startInForegroundRequired && card?.computerPlayed != true))
        }
    }

    /** Whether it is this service that says if [of]'s card is in the foreground, and not Media3. */
    private fun decidesForeground(of: MediaSession): Boolean = computer?.let { of === it.session || it.computerPlayed } == true

    /** The computer's session is no more: the notification is the phone's again, or goes. */
    @OptIn(UnstableApi::class)
    private fun computerGone() {
        val phone = session ?: return
        // Not one of the service's sessions until something connects to it: Media3 then takes the notification away.
        if (isSessionAdded(phone)) triggerNotificationUpdate() else onUpdateNotificationAsync(phone, false)
    }

    /**
     * A stream that fails is resolved again (a fresh URL, or HLS once files are refused on
     * this network); a song that keeps failing is skipped. The song blamed is the one the
     * error belongs to, which near a song's end can be the next one.
     */
    @OptIn(UnstableApi::class)
    private inner class Recovery(private val player: SwapPlayer) : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY) {
                player.currentMediaItem?.let { failures.loaded(it.mediaId) }
                netRetries = 0
                networkWait.over()
                services.stops.over()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = failures.songChanged()

        override fun onPlayerErrorChanged(error: PlaybackException?) {
            if (error == null) services.stops.over()
        }

        /** The headphones came out while it waited for the network: it does not start out loud. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) networkWait.over()
        }

        /** Playback stands still on the song at [index], which YouTube turned down with [refusal] if it wants an account for it: the listener is told why. */
        private fun stopped(index: Int, refusal: Refused?) {
            // The music is on a computer: what fails here is for whoever moves it to say.
            if (services.link.now.value.picked != null) return
            val uploaded = player.getMediaItemAt(index).toTrack().uploaded
            services.stops.stopped(StopReason.of(online(), refusal, signedIn = services.api.account != null, uploaded))
        }

        /** Whether the song at [index] is worth a try with YouTube taking the phone for a bot ([BotCheck]). */
        private fun goesOnTo(index: Int): Boolean {
            if (index >= player.mediaItemCount) return false
            val next = player.getMediaItemAt(index)
            val id = next.mediaId
            return BotCheck.goesOn(
                signedIn = services.api.account != null,
                // A music video kept as its song is downloaded under the video's id.
                onPhone = listOfNotNull(id, services.offline.index.keeping(id)?.id).any { services.offline.states.value[it]?.status == DownloadStatus.Done } ||
                    id in services.songCache.playable.value,
                source = services.audio.mayHave(next.toTrack()),
                jam = services.jam.active,
            )
        }

        /** An audio provider's file that opened well and then couldn't be read or decoded, if that is what [error] is about. */
        private fun unplayable(id: String, index: Int, error: PlaybackException): ExternalFailed? {
            if (error.errorCode !in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) return null
            val audio = services.sounds[id]?.external ?: return null
            return ExternalFailed(player.getMediaItemAt(index).toTrack(), audio, error)
        }

        override fun onPlayerError(error: PlaybackException) {
            val causes = generateSequence(error as Throwable) { it.cause }.take(20).toList()
            val index = failedIndex(error, causes) ?: return
            val id = player.getMediaItemAt(index).mediaId
            // An audio provider's file that failed says nothing about the network or the song:
            // it goes on where it was, from another file or YouTube.
            val failed = causes.filterIsInstance<ExternalFailed>().firstOrNull() ?: unplayable(id, index, error)
            if (failed != null) {
                Log.w(TAG, "$id goes on from elsewhere: ${redact(causes.joinToString(" <- ") { it.toString() })}")
                services.songCache.distrust(id, causes)
                services.audio.failed(failed)
                if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                player.prepare()
                return
            }
            val refusal = causes.filterIsInstance<NeedsAccount>().firstOrNull()?.refused
            // Paused only until it goes on where a computer is with it: another address is looked for as if it played.
            val moving = !player.playWhenReady && services.link.now.value.moving != null
            // Being offline is not the song's fault: stay on it, paused, and play again once
            // the network is back, if it played (or when the person presses play).
            if (isNetworkError(error, causes) || !online() || !(player.playWhenReady || moving)) {
                // Paused, nothing is skipped either: Play tries the song again.
                Log.w(TAG, "playback stopped (offline or paused) on $id")
                if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                // Online again but the request still failed (a connection the switch cut): try
                // again shortly, a few times, before waiting for the network to come back.
                if (player.playWhenReady && online() && netRetries < MAX_NET_RETRIES) {
                    netRetries++
                    main.postDelayed({ if (player.playerError != null) player.prepare() }, NET_RETRY_MS)
                    return
                }
                networkWait.failed(playing = player.playWhenReady)
                player.pause()
                stopped(index, refusal)
                return
            }
            val refused = causes.filterIsInstance<StreamRefused>().firstOrNull()
            Log.w(TAG, "playback error on $id: ${redact(causes.joinToString(" <- ") { it.toString() })}")
            // Refused for the first time, the song goes on where it stopped, in the next stream there is.
            val otherStream = when {
                refused != null -> services.resolver.noteRefusal(refused.videoId, refused.source)
                // Only a real 403 on the HLS stream counts against it, not being offline.
                causes.any { it is HttpDataSource.InvalidResponseCodeException && it.responseCode == 403 } ->
                    services.resolver.noteRefusal(id, Source.VisionOsHls)
                else -> false
            }
            services.songCache.distrust(id, causes)
            // A speaker has been sent it in two forms already: once more, with it looked up afresh.
            if (failures.again(id, otherStream, most = if (player.elsewhere == null) MAX_RETRIES else 1) && refusal == null) {
                if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                player.prepare()
                return
            }
            // The computer plays on, and nothing is skipped for it here.
            if (moving) return stopped(index, refusal)
            // A jam guest does not skip ahead of the host: it waits on the song for the host's next word.
            if (services.jam.guest) {
                Log.w(TAG, "a jam guest's song would not play: waiting for the host")
                player.pause()
                stopped(index, refusal)
                return
            }
            // YouTube takes the phone for a bot, and would turn down every song after this one as
            // well: it stays here, and Play tries it again. An account is asked for each song by
            // itself, so with one the next may play.
            if (refusal?.botCheck == true && services.api.account == null && !goesOnTo(index + 1)) {
                Log.w(TAG, "playback stopped: YouTube wants a sign-in")
                failures.stopped()
                if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                player.pause()
                stopped(index, refusal)
                return
            }
            // A few songs in a row failing means something else is wrong: stop on this one.
            if (!failures.skip(next = index + 1 < player.mediaItemCount)) {
                Log.w(TAG, "playback stopped after ${FailedSongs.MAX_SKIPS} failed songs in a row")
                if (index != player.currentMediaItemIndex) player.seekTo(index, 0)
                player.pause()
                stopped(index, refusal)
                return
            }
            if (index + 1 < player.mediaItemCount) {
                player.seekTo(index + 1, 0)
                player.prepare()
            } else {
                stopped(index, refusal)
            }
        }

        /** The queue index of the song [error] belongs to: named by our own exceptions, else by the failed period, else the current one. */
        @OptIn(UnstableApi::class)
        private fun failedIndex(error: PlaybackException, causes: List<Throwable>): Int? {
            if (player.mediaItemCount == 0) return null
            val named = causes.filterIsInstance<SongIOException>().firstOrNull()?.videoId
            if (named != null) {
                val current = player.currentMediaItemIndex
                // The same song can be in the queue twice: prefer the current one, then the next ones.
                val order = (current until player.mediaItemCount) + (0 until current)
                order.firstOrNull { player.getMediaItemAt(it).mediaId == named }?.let { return it }
            }
            val period = (error as? ExoPlaybackException)?.mediaPeriodId
            if (period != null) {
                val timeline = player.currentTimeline
                val p = timeline.getIndexOfPeriod(period.periodUid)
                if (p != C.INDEX_UNSET) return timeline.getPeriod(p, Timeline.Period()).windowIndex
            }
            return player.currentMediaItemIndex
        }
    }

    /** Whether some network is up and reaches the internet. */
    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Tells the UI whether playback is held up by the network: stopped for it and starting again
     * once it is back, or wanting to play but stuck loading with no network.
     */
    private fun publishWaiting() {
        val p = session?.player
        val stalled = p != null && p.playWhenReady && p.playbackState == Player.STATE_BUFFERING && !online()
        services.setWaitingForNetwork(networkWait.on || stalled)
    }

    /** Starts the song again when the network comes back after playback stopped for it. */
    @OptIn(UnstableApi::class)
    private fun watchNetwork(player: SwapPlayer) {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.post {
                    staleStreams.networkChanged()
                    // A radio that could not be fetched offline is asked for now.
                    retryRadio(lazy = false)
                    // Played again since the song failed, without trying it again.
                    val asked = player.playWhenReady && player.playerError != null
                    if (!networkWait.back(asked)) return@post
                    // A computer was picked meanwhile: the music is there.
                    if (services.link.now.value.picked != null) return@post
                    player.currentMediaItem?.let { failures.loaded(it.mediaId) }
                    player.prepare()
                    player.play()
                }
            }

            override fun onLost(network: Network) {
                main.post {
                    staleStreams.networkChanged()
                    publishWaiting()
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                main.post { staleStreams.networkChanged() }
            }
        }
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        runCatching { cm.registerNetworkCallback(request, callback) }.onSuccess { networkCallback = callback }
    }

    private companion object {
        const val TAG = "aeri"
        const val MAX_RETRIES = 2
        const val MAX_NET_RETRIES = 5
        const val NET_RETRY_MS = 2000L

        /** How often the place in the song is saved while playing (longer in low-power background mode). */
        const val SAVE_EVERY_MS = 30_000L
        const val BACKGROUND_SAVE_EVERY_MS = 120_000L

        /** While a radio is owed: how often to look, how near the end to ask again, and how far apart the asks. */
        const val RADIO_CHECK_MS = 5_000L
        const val RADIO_RETRY_BEFORE_END_MS = 30_000L
        const val RADIO_RETRY_GAP_MS = 30_000L

        /**
         * A failure to reach the network at all (no route, no DNS, a timeout, a connection the
         * network change cut), not a refusal: the song stays and plays again once back online.
         */
        fun isNetworkError(error: PlaybackException, causes: List<Throwable>): Boolean =
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                causes.any {
                    it is UnknownHostException || it is ConnectException || it is java.io.InterruptedIOException ||
                        it is NoRouteToHostException || it is javax.net.ssl.SSLException ||
                        (it is java.io.IOException && it.message == "Canceled")
                }

        /** Error text without any URL in it: stream URLs are personal and expire anyway. */
        fun redact(text: String): String = text.replace(Regex("""https?://\S+"""), "<url>")
    }
}
