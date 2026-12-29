package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.defaultHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Two members in a room on the real relay: a host and a guest. Runs only with
 * `-Dytm.live=true` (`gradlew :jam:test -Dytm.live=true --tests "*JamLiveTest*"`).
 */
class JamLiveTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private class Member(scope: CoroutineScope, code: String, create: Boolean, name: String) {
        val events = LinkedBlockingQueue<JamEvent>()
        val conn = JamConnection(defaultHttpClient(), code, create, name, scope, now = { System.nanoTime() / 1_000_000 }, log = { println("$name: $it") }) { events.put(it) }

        inline fun <reified T : JamEvent> await(ms: Long = 15_000, test: (T) -> Boolean = { true }): T {
            val until = System.currentTimeMillis() + ms
            while (true) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) fail("no ${T::class.simpleName}")
                val e = events.poll(left, TimeUnit.MILLISECONDS) ?: fail("no ${T::class.simpleName}")
                if (e is T && test(e)) return e
            }
        }
    }

    @Test
    fun aHostAndAGuestInARoom() {
        assumeTrue(System.getProperty("ytm.live") == "true")
        try {
            val code = JamCodes.new()
            val host = Member(scope, code, true, "Phone host")
            val hw = host.await<JamEvent.Welcome>()
            assertEquals(hw.you, hw.host)
            val song = Track(id = "dQw4w9WgXcQ", title = "Never Gonna Give You Up")
            val state = HostSender.roomState(listOf(HostRow(song, null)), 0, Tick(song.id, 30_000, true))
            host.conn.send(JamWire.state(state))

            val guest = Member(scope, code, false, "Phone guest")
            val gw = guest.await<JamEvent.Welcome>()
            assertEquals(hw.you, gw.host)
            assertEquals(2, gw.members.size)
            // The relay hands a joiner the host's last state, stamped.
            val gs = guest.await<JamEvent.State>()
            assertEquals(listOf(song.id), gs.state.queue.map { it.id })
            host.await<JamEvent.Members> { it.members.size == 2 }

            guest.conn.send(JamWire.request(Cmd.Add(song.copy(id = "kJQP7kiw5Fk"))))
            val req = host.await<JamEvent.Req>()
            assertEquals(gw.you, req.from)
            assertEquals("Phone guest", req.name)
            assertIs<Cmd.Add>(req.cmd)

            // Control is off by default: the relay turns a guest's toggle down.
            guest.conn.send(JamWire.request(Cmd.Toggle))
            val n = guest.await<JamEvent.Notice>()
            assertEquals(JamReason.HostOnlyPlayback, n.reason)

            host.conn.send(JamWire.tick(Tick(song.id, 45_000, false)))
            val t = guest.await<JamEvent.Tick>()
            assertEquals(45_000, t.tick.pos)

            // The host ends it: the guest hears so.
            host.conn.send(JamWire.END)
            host.conn.leave()
            val closed = guest.await<JamEvent.Closed>()
            assertEquals(JamReason.HostEnded, closed.reason)

            // The room is gone: joining it fails.
            val late = Member(scope, code, false, "Late")
            val refused = late.await<JamEvent.Closed>(20_000)
            assertTrue(refused.reason == JamReason.NotFound || refused.reason == JamReason.HostEnded, refused.reason.toString())
            assertNotNull(refused)
        } finally {
            scope.cancel()
        }
    }
}
