/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import io.github.grapedjuice.ytmrs.cast.CastDevice
import io.github.grapedjuice.ytmrs.cast.CastLinkException
import io.github.grapedjuice.ytmrs.cast.CastProtocol
import io.github.grapedjuice.ytmrs.cast.CastServer
import io.github.grapedjuice.ytmrs.cast.CastVolume
import io.github.grapedjuice.ytmrs.cast.ChromecastLink
import io.github.grapedjuice.ytmrs.cast.DlnaLink
import io.github.grapedjuice.ytmrs.cast.FCastLink
import io.github.grapedjuice.ytmrs.cast.IdleCountdown
import io.github.grapedjuice.ytmrs.cast.LanHttp
import io.github.grapedjuice.ytmrs.cast.LinkProblem
import io.github.grapedjuice.ytmrs.cast.ReceiverLink
import io.github.grapedjuice.ytmrs.cast.RecentReceivers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import javax.net.SocketFactory

/** Where the music plays. */
sealed interface CastState {
    /** The speaker or TV, or null on the phone. */
    val device: CastDevice?

    data object Off : CastState {
        override val device: CastDevice? get() = null
    }

    /** Being connected to: the phone plays on meanwhile. */
    data class Connecting(override val device: CastDevice) : CastState
    data class On(override val device: CastDevice) : CastState
}

/** Something about casting to say in a toast; the app has the words. */
sealed interface CastNote {
    /** The phone is not on a Wi-Fi. */
    data object NoWifi : CastNote

    /** Listen together is on: everyone hears it on their own phone. */
    data object InJam : CastNote

    /** [name] could not be connected to: the phone plays on. */
    data class Failed(val name: String, val problem: LinkProblem) : CastNote

    /** [name] went away: the music is back on the phone, paused. */
    data class Lost(val name: String, val problem: LinkProblem) : CastNote

    /** Nothing had played on [name] for a while: back on the phone, paused. */
    data class Idle(val name: String) : CastNote
}

/**
 * Playing on speakers and TVs, one at a time: looking for them, connecting, handing the music
 * over, and taking it back.
 *
 * [castTo] connects first, and only once the speaker answers does the music move there, so one
 * that can't be reached leaves it playing on the phone. [stop] brings it back at the song and
 * place it got to, playing if it was. A speaker that goes away brings it back paused, rather
 * than out loud from wherever the phone is.
 *
 * For as long as a cast lasts the phone stays awake and on the Wi-Fi: the speaker fetches every
 * song from it ([CastServer]), whenever it likes. One with nothing playing for ten minutes ends.
 *
 * Lives in [YtmServices]; the playback service lends it the player ([attach]). Main thread.
 */
@OptIn(UnstableApi::class)
class Casting internal constructor(private val context: Context, private val services: YtmServices) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Never cancelled, so a speaker left is still told to stop. */
    private val closing = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val network = CastNetwork(context)
    private val search = CastSearch(context, scope, network)
    private val locks by lazy { StayAwake(context) }
    private val prefs by lazy { context.getSharedPreferences("casting", Context.MODE_PRIVATE) }

    private val _state = MutableStateFlow<CastState>(CastState.Off)
    val state: StateFlow<CastState> = _state.asStateFlow()

    /** The music plays on a speaker or TV, or is about to. */
    val active: Boolean get() = _state.value != CastState.Off

    private val _notes = MutableSharedFlow<CastNote>(extraBufferCapacity = 8)
    val notes: SharedFlow<CastNote> = _notes.asSharedFlow()

    private val _volume = MutableStateFlow<Int?>(null)

    /** The speaker's own volume, 0 to [CastVolume.MAX]; null on the phone, and on one whose volume only its remote sets. */
    val volume: StateFlow<Int?> = _volume.asStateFlow()

    private var player: SwapPlayer? = null
    private var connecting: Job? = null
    private var session: Session? = null

    /** Speakers still being told to stop, and what does it. */
    private val stopping = mutableListOf<Pair<CastDevice, Job>>()

    /** A cast that is on. */
    private class Session(val link: ReceiverLink, val server: CastServer, val cast: CastPlayer, val unwatch: () -> Unit, val awake: Job)

    private val idle = IdleCountdown(
        IdleCountdown.TIMEOUT_MS,
        schedule = { delayMs, action ->
            val job = scope.launch {
                delay(delayMs)
                action()
            }
            ({ job.cancel() })
        },
        onTimeout = { giveUp(CastEnd.IDLE) { CastNote.Idle(it) } },
    )
    private val idleWatch = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            countIdle()
            showVolume()
        }
    }

    private fun countIdle() {
        val cast = session?.cast ?: return
        idle.update(cast.playWhenReady, cast.phase)
    }

    private fun showVolume() {
        _volume.value = session?.takeIf { it.link.caps.hasVolume }?.cast?.deviceVolume
    }

    /** Turns the speaker itself to [steps], 0 to [CastVolume.MAX]. */
    fun setVolume(steps: Int) {
        val on = session?.takeIf { it.link.caps.hasVolume } ?: return
        on.cast.setDeviceVolume(steps.coerceIn(0, CastVolume.MAX), 0)
        showVolume()
    }

    private fun note(n: CastNote) {
        _notes.tryEmit(n)
    }

    // ------------------------------------------------------------------ the player

    /** The playback service is up, with [player], which the session it makes is given to control. */
    internal fun attach(player: SwapPlayer) {
        this.player = player
    }

    /** It ends: so does the cast, paused where it got to. */
    internal fun detach() {
        end(CastEnd.SHUT)
        player = null
    }

    // ------------------------------------------------------------------ casting

    /**
     * Plays the queue on [device], from where it is now. From another speaker, the phone holds it
     * paused in between. [playing] says whether it is to play there, when that is not simply
     * whether it does here.
     */
    fun castTo(device: CastDevice, playing: Boolean? = null) {
        val player = player ?: return
        if (services.jam.active) return note(CastNote.InJam)
        _state.value.device?.let { if (it.protocol == device.protocol && it.id == device.id) return }
        val play = playing ?: session?.cast?.playWhenReady
        end(CastEnd.MOVED)
        _state.value = CastState.Connecting(device)
        connecting = scope.launch { connect(player, device, play) }
    }

    private suspend fun connect(player: SwapPlayer, device: CastDevice, play: Boolean?) {
        val wifi = withContext(Dispatchers.IO) { network.wifi() } ?: return failed(CastNote.NoWifi)
        val link = linkTo(device, wifi)
        var server: CastServer? = null
        var on = false
        try {
            // Straight back to a speaker just left: its stop must not land after the new song.
            stopping.filter { (left, _) -> left.protocol == device.protocol && left.host == device.host }.forEach { (_, job) -> job.join() }
            link.connect()
            val songs = CastSongs(services)
            val peers = withContext(Dispatchers.IO) { addressesOf(link.device) + addressesOf(device) }
            val songServer = CastServer(songs, wifi.address, answers = { it in peers })
            server = songServer
            withContext(Dispatchers.IO) { songServer.start() }
            handOver(player, wifi, link, songServer, songs, play)
            on = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not cast: ${e.javaClass.simpleName}: ${(e as? CastLinkException)?.problem}")
            failed(CastNote.Failed(link.device.name, (e as? CastLinkException)?.problem ?: LinkProblem.UNREACHABLE))
        } finally {
            if (!on) {
                val started = server
                closing.launch {
                    link.close()
                    started?.stop()
                }
            }
        }
    }

    private fun failed(why: CastNote) {
        connecting = null
        _state.value = CastState.Off
        note(why)
    }

    /** The speaker answered: the music moves there. */
    private fun handOver(player: SwapPlayer, wifi: CastNetwork.Wifi, link: ReceiverLink, server: CastServer, songs: CastSongs, play: Boolean?) {
        // At the end of its queue the phone stands at the last song's end: Play starts that over.
        val ended = player.playbackState == Player.STATE_ENDED
        val cast = CastPlayer(
            player.active, link, server, songs,
            startMs = if (ended) 0 else player.currentPosition,
            play = (play ?: player.playWhenReady) && !ended,
            stopsAtEnd = { player.pauseAtEndOfMediaItems },
            onLost = { status -> giveUp(CastEnd.LOST) { CastNote.Lost(it, status.problem ?: LinkProblem.LOST) } },
        )
        cast.prepare()
        player.playElsewhere(cast)
        session = Session(
            link, server, cast,
            unwatch = network.watch(wifi) {
                scope.launch { if (session?.link === link) giveUp(CastEnd.LOST) { CastNote.Lost(it, LinkProblem.LOST) } }
            },
            awake = scope.launch {
                while (true) {
                    locks.hold()
                    delay(StayAwake.RENEW_MS)
                }
            },
        )
        connecting = null
        player.addListener(idleWatch)
        countIdle()
        showVolume()
        _state.value = CastState.On(link.device)
        remember(link.device)
    }

    /** Back to the phone, going on there if it plays; or gives up connecting. */
    fun stop() = end(CastEnd.ASKED)

    /** The cast ends by itself: back to the phone, paused, with a word on why. */
    private fun giveUp(why: CastEnd, say: (name: String) -> CastNote) {
        val name = session?.link?.device?.name ?: return
        end(why)
        note(say(name))
    }

    private fun end(why: CastEnd) {
        connecting?.cancel()
        connecting = null
        val ended = session
        session = null
        idle.stop()
        if (ended != null) {
            ended.unwatch()
            ended.awake.cancel()
            player?.removeListener(idleWatch)
            if (why == CastEnd.LOST) ended.cast.lost()
            player?.playHere(play = why.playsOn(ended.cast.playWhenReady), load = why.loads)
            ended.cast.release()
            // Told to stop before the link closes, and given a while: a slow TV may still be
            // answering something else. Not for ever, since one that is gone never answers.
            val job = closing.launch {
                withTimeoutOrNull(STOP_TIMEOUT_MS) {
                    try {
                        ended.link.stop()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                ended.link.close()
                ended.server.stop()
            }
            stopping.removeAll { it.second.isCompleted }
            stopping += ended.link.device to job
            locks.release()
        }
        showVolume()
        _state.value = CastState.Off
    }

    /** What connects to [device], in the protocol it speaks and over the Wi-Fi alone. It lives in [closing], to be told to stop when the cast is over. */
    private fun linkTo(device: CastDevice, wifi: CastNetwork.Wifi): ReceiverLink {
        val sockets = wifi.network.socketFactory
        return when (device.protocol) {
            CastProtocol.DLNA -> DlnaLink(device, closing, LanHttp(sockets))
            CastProtocol.FCAST -> FCastLink(device, closing, FCastLink.Sender(APP_NAME, APP_NAME, YtmServices.build.version), sockets)
            CastProtocol.CHROMECAST -> ChromecastLink(device, closing, sockets, userAgent = APP_NAME)
        }
    }

    /** Where [device] may fetch the songs from: the address connected to, and those it announced. */
    private fun addressesOf(device: CastDevice): Set<InetAddress> = (device.addresses + device.host).flatMapTo(HashSet()) { host ->
        runCatching { InetAddress.getAllByName(host).asList() }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------------ speakers and TVs around

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())

    /** The speakers and TVs there are now, while [look]ing. */
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private var looking: Job? = null

    /** How many sheets look: one slides away while the next is opened. */
    private var lookers = 0

    /** Cast to before, the latest first: asked directly, as some never answer a search. Null until read. */
    private var recent: List<CastDevice>? = null

    /** Looks for speakers and TVs until [stopLooking], which every call of this needs. */
    fun look() {
        lookers++
        if (looking != null) return
        search.start()
        looking = scope.launch {
            var answered = emptySet<CastDevice>()
            var silent = emptySet<CastDevice>()
            fun show() {
                _devices.value = RecentReceivers.listed(search.devices.value, recent.orEmpty(), answered, silent)
            }
            launch { search.devices.collect { show() } }
            var asked = recents()
            while (true) {
                // What the search found has just answered it: only asked again the next time round.
                val there = answering(asked)
                answered = there
                silent = asked.toSet() - there
                show()
                delay(RecentReceivers.RECHECK_MS)
                asked = (recents() + search.devices.value).distinct()
            }
        }
    }

    fun stopLooking() {
        if (--lookers > 0) return
        looking?.cancel()
        looking = null
        search.stop()
        _devices.value = emptyList()
    }

    /** Those of [asked] that take a connection now. */
    private suspend fun answering(asked: List<CastDevice>): Set<CastDevice> = coroutineScope {
        val sockets = withContext(Dispatchers.IO) { network.wifi() }?.network?.socketFactory ?: SocketFactory.getDefault()
        asked.map { device ->
            async(Dispatchers.IO) { device.takeIf { RecentReceivers.answers(it, sockets = sockets) } }
        }.awaitAll().filterNotNullTo(HashSet())
    }

    private suspend fun recents(): List<CastDevice> = recent ?: withContext(Dispatchers.IO) {
        RecentReceivers.decode(prefs.getString(RECENT, null))
    }.also { if (recent == null) recent = it }

    private fun remember(device: CastDevice) {
        scope.launch {
            val list = RecentReceivers.remember(recents(), device)
            recent = list
            withContext(Dispatchers.IO) { prefs.edit { putString(RECENT, RecentReceivers.encode(list)) } }
        }
    }

    /** The phone's part of staying reachable: its processor on and the Wi-Fi at full power, as while it plays from the network itself. */
    private class StayAwake(context: Context) {
        private val wake = context.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aeri:cast")
            ?.apply { setReferenceCounted(false) }

        @Suppress("DEPRECATION")
        private val wifi = context.getSystemService(WifiManager::class.java)
            ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "aeri:cast")
            ?.apply { setReferenceCounted(false) }

        /** Takes both, or the first again: it lets go by itself after [HOLD_MS]. A phone may refuse them; the cast goes on. */
        fun hold() {
            runCatching { wake?.acquire(HOLD_MS) }
            runCatching { wifi?.takeIf { !it.isHeld }?.acquire() }
        }

        fun release() {
            runCatching { wake?.takeIf { it.isHeld }?.release() }
            runCatching { wifi?.takeIf { it.isHeld }?.release() }
        }

        companion object {
            const val HOLD_MS = 2 * 60 * 60 * 1000L
            const val RENEW_MS = 60 * 60 * 1000L
        }
    }

    private companion object {
        const val TAG = "aeri"
        const val APP_NAME = "Aeri"
        const val RECENT = "recent"
        const val STOP_TIMEOUT_MS = 15_000L
    }
}
