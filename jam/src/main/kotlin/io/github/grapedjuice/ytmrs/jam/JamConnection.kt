package io.github.grapedjuice.ytmrs.jam

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Why the room told us no, or why we left it; the app puts these in its own words. */
sealed interface JamReason {
    data object HostEnded : JamReason
    data object ConnectionLost : JamReason
    data object NotFound : JamReason
    data object Taken : JamReason
    data object Full : JamReason
    data object HostOnlyPlayback : JamReason
    data object AddingOff : JamReason
    data object HostOnly : JamReason
    data object SlowDown : JamReason
    /** The relay's own words, shown as they are. */
    data class Text(val text: String) : JamReason
}

/** What the connection reports. Times ([State.at], [Tick.at]) are local ms, on the caller's clock. */
sealed interface JamEvent {
    /** Joined, or joined again after the connection dropped. */
    data class Welcome(val you: String, val host: String, val control: Boolean, val queue: Boolean, val members: List<Member>) : JamEvent
    data class Members(val host: String, val members: List<Member>) : JamEvent
    /** What guests may do: control playback ([on]) and add songs ([queue]). */
    data class Control(val on: Boolean, val queue: Boolean) : JamEvent
    /** The host's state; playback was at its `pos` at [at]. */
    data class State(val state: RoomState, val at: Long) : JamEvent
    data class Tick(val tick: io.github.grapedjuice.ytmrs.jam.Tick, val at: Long) : JamEvent
    /** For the host: a member's request. */
    data class Req(val from: String, val name: String, val cmd: Cmd) : JamEvent
    /** Something the relay turned down (`denied`, `rate`); the room goes on. */
    data class Notice(val reason: JamReason) : JamEvent
    /** The connection is gone for good. */
    data class Closed(val reason: JamReason) : JamEvent
    data object Reconnecting : JamEvent
}

/**
 * One member's connection to room [code] on the relay: a WebSocket of JSON text frames.
 * A dropped connection is joined again after 2, 4 ... 12 s (six tries; a session that
 * lasted two minutes starts the count over); a refusal is final. [onEvent] runs on the
 * connection's own coroutine.
 */
class JamConnection(
    http: OkHttpClient,
    val code: String,
    create: Boolean,
    private val name: String,
    scope: CoroutineScope,
    /** The clock the events' times are on: the caller's own. */
    private val now: () -> Long,
    private val base: String = JamCodes.SERVER,
    private val wall: () -> Long = System::currentTimeMillis,
    private val mono: () -> Long = { System.nanoTime() / 1_000_000 },
    private val log: (String) -> Unit = {},
    private val onEvent: (JamEvent) -> Unit,
) {
    // The shared client's read timeout and protocol pings would end an idle room: the text
    // keepalive below is what keeps it, as it does on the desktop.
    private val client = http.newBuilder()
        .pingInterval(0, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .connectTimeout(CONNECT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .build()
    private val out = Channel<Out>(Channel.UNLIMITED)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var create = create
    val clock = JamClock()
    private val job: Job = scope.launch { run() }

    private sealed interface Out {
        class Text(val text: String) : Out
        data object Leave : Out
    }

    private sealed interface WsIn {
        data object Open : WsIn
        class Text(val text: String) : WsIn
        data object Other : WsIn
        class Gone(val why: String) : WsIn
    }

    private sealed interface End {
        class Done(val reason: JamReason?) : End
        class Refused(val reason: JamReason) : End
        class Dropped(val why: String) : End
    }

    fun send(text: String) {
        out.trySend(Out.Text(text))
    }

    /** Says bye and closes; nothing more is reported. */
    fun leave() {
        out.trySend(Out.Leave)
    }

    /** The network is back: a wait before joining again ends now, and the count starts over. */
    fun retryNow() {
        wake.trySend(Unit)
    }

    /** Stops at once, without a bye (tests). */
    fun cancel() = job.cancel()

    private fun emit(e: JamEvent) = onEvent(e)

    private suspend fun run() {
        var retries = 0
        while (true) {
            val started = mono()
            val end = session()
            // Drops spread over a long jam should not add up to giving up.
            if (mono() - started > RESET_AFTER_MS) retries = 0
            when (end) {
                is End.Done -> {
                    end.reason?.let { emit(JamEvent.Closed(it)) }
                    return
                }
                is End.Refused -> {
                    emit(JamEvent.Closed(end.reason))
                    return
                }
                is End.Dropped -> {
                    log("connection dropped: ${end.why}")
                    // The room outlives an empty minute or five on the relay: join it again.
                    create = false
                    retries++
                    if (retries > MAX_RETRIES) {
                        emit(JamEvent.Closed(JamReason.ConnectionLost))
                        return
                    }
                    emit(JamEvent.Reconnecting)
                    when (backoff(2000L * retries)) {
                        Wait.Left -> return
                        Wait.Woken -> retries = 0
                        Wait.Elapsed -> {}
                    }
                }
            }
        }
    }

    private enum class Wait { Elapsed, Left, Woken }

    /** Waits [ms]; leaving ends it, and so does the network coming back. Text sent meanwhile is stale and dropped. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun backoff(ms: Long): Wait {
        val until = mono() + ms
        while (true) {
            val left = until - mono()
            if (left <= 0) return Wait.Elapsed
            val w = select<Wait?> {
                out.onReceive { if (it is Out.Leave) Wait.Left else null }
                wake.onReceive { Wait.Woken }
                onTimeout(left) { Wait.Elapsed }
            }
            if (w != null) return w
        }
    }

    private fun url(): String {
        // The encoding by its name: the version that takes a Charset is only on Android 13 and later.
        val q = "create=${if (create) "1" else "0"}&name=${URLEncoder.encode(name, "UTF-8")}&v=1"
        return "${base.trimEnd('/')}/jam/$code?$q"
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun session(): End {
        // Anything still in it is from a dropped connection.
        while (wake.tryReceive().isSuccess) Unit
        val inbox = Channel<WsIn>(Channel.UNLIMITED)
        val ws = client.newWebSocket(
            Request.Builder().url(url()).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    inbox.trySend(WsIn.Open)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    inbox.trySend(WsIn.Text(text))
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    inbox.trySend(WsIn.Other)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    inbox.trySend(WsIn.Gone("closed by the server ($code)"))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    inbox.trySend(WsIn.Gone(t.javaClass.simpleName + (response?.code?.let { " $it" } ?: "")))
                }
            },
        )
        var closed = false
        try {
            val open = withTimeoutOrNull(CONNECT_MS) {
                when (val m = inbox.receive()) {
                    WsIn.Open -> ""
                    is WsIn.Gone -> m.why
                    else -> "unexpected frame"
                }
            } ?: "timed out"
            if (open.isNotEmpty()) return End.Dropped(open)
            var lastRx = mono()
            var nextKeepalive = mono() + KEEPALIVE_MS
            var pingsLeft = 0
            var nextSync = 0L
            while (true) {
                val now = mono()
                val deadline = if (pingsLeft > 0) minOf(nextKeepalive, nextSync) else nextKeepalive
                val step: End? = select {
                    out.onReceive { o ->
                        when (o) {
                            is Out.Text -> if (ws.send(o.text)) null else End.Dropped("send failed")
                            Out.Leave -> {
                                ws.send(JamWire.BYE)
                                ws.close(1000, null)
                                closed = true
                                End.Done(null)
                            }
                        }
                    }
                    inbox.onReceive { m ->
                        when (m) {
                            WsIn.Open, WsIn.Other -> {
                                lastRx = mono()
                                null
                            }
                            is WsIn.Gone -> End.Dropped(m.why)
                            is WsIn.Text -> {
                                lastRx = mono()
                                handle(m.text) { pingsLeft = 5; nextSync = mono() }
                            }
                        }
                    }
                    onTimeout((deadline - now).coerceAtLeast(0)) { null }
                }
                if (step != null) {
                    if (step is End.Done || step is End.Refused) {
                        if (!closed) ws.close(1000, null)
                        closed = true
                    }
                    return step
                }
                val t = mono()
                if (t >= nextKeepalive) {
                    // The relay answers every ping: silence means the connection is dead.
                    if (t - lastRx > DEAD_MS) return End.Dropped("no reply from the server")
                    if (!ws.send(JamWire.KEEPALIVE)) return End.Dropped("send failed")
                    nextKeepalive = t + KEEPALIVE_MS
                }
                if (pingsLeft > 0 && t >= nextSync) {
                    pingsLeft--
                    ws.send(JamWire.ping(wall()))
                    nextSync = t + SYNC_EVERY_MS
                }
            }
        } finally {
            if (!closed) ws.cancel()
        }
    }

    /** Handles one text frame: an [End] when it ends the connection. [welcomed] starts the clock pings. */
    private fun handle(text: String, welcomed: () -> Unit): End? {
        if (text == JamWire.KEEPALIVE_REPLY) return null
        val m = JamWire.decode(text)
        if (m == null) {
            // Unreadable, or a song in it is not a YouTube video: dropped whole.
            log("dropped a message it could not use")
            return null
        }
        when (m) {
            is InMsg.Welcome -> {
                // A first guess until the pings answer.
                clock.welcome(m.now, wall())
                welcomed()
                create = false
                emit(JamEvent.Welcome(m.you, m.host, m.control, m.queue, m.members))
                val (state, stateTs, tick) = m.replay()
                state?.let { emit(JamEvent.State(it, at(stateTs))) }
                tick?.let { emit(JamEvent.Tick(it, at(m.tickTs))) }
            }
            is InMsg.Members -> emit(JamEvent.Members(m.host, m.members))
            is InMsg.Control -> emit(JamEvent.Control(m.on, m.queue))
            is InMsg.State -> emit(JamEvent.State(m.state, at(m.ts)))
            is InMsg.TickMsg -> emit(JamEvent.Tick(m.tick, at(m.ts)))
            is InMsg.Req -> emit(JamEvent.Req(m.from, m.name, m.cmd))
            is InMsg.Pong -> clock.pong(m.c, m.s, wall())
            is InMsg.Error -> {
                val reason = reasonFor(m.code, m.msg)
                if (m.code == "denied" || m.code == "rate") emit(JamEvent.Notice(reason)) else return End.Refused(reason)
            }
            InMsg.Ended -> return End.Done(JamReason.HostEnded)
        }
        return null
    }

    /** When (on the caller's clock, [now]) the server time [ts] was. */
    private fun at(ts: Long): Long = now() - clock.age(ts, wall())

    companion object {
        const val CONNECT_MS = 10_000L
        const val KEEPALIVE_MS = 25_000L
        const val DEAD_MS = 60_000L
        const val SYNC_EVERY_MS = 200L
        const val MAX_RETRIES = 6
        const val RESET_AFTER_MS = 120_000L

        /** The relay's error, in reasons the app has words for (the relay says why in English). */
        fun reasonFor(code: String, msg: String?): JamReason = when (code) {
            "not_found" -> JamReason.NotFound
            "taken" -> JamReason.Taken
            "full" -> JamReason.Full
            "denied" -> when {
                msg == "Only the host can control playback" -> JamReason.HostOnlyPlayback
                msg == "The host turned off adding songs" -> JamReason.AddingOff
                msg != null && !msg.equals("only the host can do that", ignoreCase = true) -> JamReason.Text(msg)
                else -> JamReason.HostOnly
            }
            "rate" -> JamReason.SlowDown
            else -> JamReason.Text(msg ?: code)
        }
    }
}
