package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import androidx.media3.session.MediaSession
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkState
import io.github.grapedjuice.ytmrs.player.link.Computer
import io.github.grapedjuice.ytmrs.player.link.ComputerState
import io.github.grapedjuice.ytmrs.player.link.Kept
import io.github.grapedjuice.ytmrs.player.link.LinkNow
import io.github.grapedjuice.ytmrs.player.link.LinkRemote
import io.github.grapedjuice.ytmrs.player.link.LinkSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.robolectric.Shadows.shadowOf
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.time.Duration

/**
 * The app's services with one paired computer, for tests. There is no network: the computer's
 * state is put where its connection would put it, with the real [LinkRemote], and what that
 * would send is kept in [sent]. Every other request goes to a port nobody listens on.
 */
internal class LinkedPhone(context: Context) {
    private val proxies = ProxySelector.getDefault()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val messages = ArrayList<JsonObject>()

    val services: YtmServices
    val link: LinkSession get() = services.link
    private val now: MutableStateFlow<LinkNow>
    private val remote: LinkRemote

    /** What the computer was asked for, by name. */
    val sent: List<String> get() = messages.mapNotNull { it["k"]?.jsonPrimitive?.content }

    init {
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 9)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
        forget()
        services = YtmServices.get(context)
        @Suppress("UNCHECKED_CAST")
        now = field(link, "_now").get(link) as MutableStateFlow<LinkNow>
        val computer = Computer(ID, "Desk", emptyList())
        // Nothing of the store: without a Keystore it would put an empty list in the place of this one.
        field(link, "read").set(link, true)
        field(link, "kept").set(link, listOf(Kept(computer, ByteArray(32))))
        now.value = LinkNow(ready = true, computers = listOf(ComputerState(computer)))
        remote = LinkRemote(scope, SystemClock::elapsedRealtime, out = { messages += it }, computer = ID) { view ->
            change { it.copy(remote = view) }
        }
        val line = Class.forName("${LinkSession::class.java.name}\$Line")
        val made = line.getDeclaredConstructor(LinkSession::class.java, String::class.java).apply { isAccessible = true }.newInstance(link, ID)
        field(made, "remote").set(made, remote)
        @Suppress("UNCHECKED_CAST")
        (field(link, "lines").get(link) as MutableMap<String, Any>)[ID] = made
    }

    private fun change(with: (ComputerState) -> ComputerState) = now.update { n -> n.copy(computers = n.computers.map(with)) }

    fun connect(on: Boolean = true) {
        // Gone, what it played stays in view standing still, as the session keeps it.
        change { it.copy(on = on, remote = if (on) it.remote else it.remote.held(SystemClock.elapsedRealtime())) }
        idle()
    }

    /** The computer says what it plays. */
    fun says(state: LinkState = SONG) {
        remote.hear(LinkIn.State(state))
        idle()
    }

    fun pick(id: String? = ID) {
        link.pick(id)
        idle()
    }

    /** Picked, connected and playing [state]. */
    fun playsThere(state: LinkState = SONG) {
        connect()
        says(state)
        pick()
    }

    fun forgetSent() = messages.clear()

    fun idle() = shadowOf(Looper.getMainLooper()).idle()
    fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    fun close() {
        scope.cancel()
        forget()
        ProxySelector.setDefault(proxies)
    }

    /** The process's services are made once; each test has its own. */
    private fun forget() = field(YtmServices::class.java, "instance").set(null, null)

    companion object {
        const val ID = "computer-1"
        val SONG = LinkState(track = Track("aaaaaaaaaaa", "Song"), index = 1, count = 3, playing = true, dur = 200_000, volume = 0.5f)

        private fun field(of: Class<*>, name: String) = of.getDeclaredField(name).apply { isAccessible = true }
        fun field(of: Any, name: String) = field(of.javaClass, name)

        /** Where the system sends a session's media buttons. Media3 keeps it to itself. */
        fun uri(session: MediaSession): Uri {
            val impl = MediaSession::class.java.getDeclaredMethod("getImpl").apply { isAccessible = true }.invoke(session)
            return generateSequence<Class<*>>(impl.javaClass) { it.superclass }.flatMap { it.declaredMethods.asSequence() }
                .first { it.name == "getUri" && it.parameterCount == 0 }.apply { isAccessible = true }.invoke(impl) as Uri
        }
    }
}
