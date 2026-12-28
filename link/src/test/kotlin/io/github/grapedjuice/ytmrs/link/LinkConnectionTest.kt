package io.github.grapedjuice.ytmrs.link

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone's half against a computer's written on its own ([FakeDesktop]), over a real socket. */
class LinkConnectionTest {
    private val phone = "0011223344556677"
    private val sockets = SocketMaker { Socket() }
    private val me = LinkHello("mobile", "0.6.0", "Pixel 9", 1766500000000, setOf("remote", "play", "sound"))

    // Not on the test's own thread: the fake computer's calls block it, and the phone's need one meanwhile.
    private fun test(block: suspend CoroutineScope.(FakeDesktop) -> Unit) = FakeDesktop().use { d ->
        runBlocking(Dispatchers.Default) { withTimeout(60_000) { block(d) } }
    }

    private suspend fun FakeDesktop.pairUp(code: String = "123456"): Paired {
        this.code = "123456"
        return LinkPairing.pair(sockets, { listOf(address) }, phone, "Pixel 9", code)
    }

    private suspend fun FakeDesktop.open(c: Paired, timing: LinkConnection.Timing = LinkConnection.Timing()) =
        LinkConnection.open(sockets, listOf(address), phone, c, timing, me)

    private suspend fun failure(block: suspend () -> Any): LinkFail = assertFailsWith<LinkException> { block() }.why

    @Test
    fun pairsAndTalks() = test { d ->
        val c = d.pairUp()
        assertEquals(d.id, c.id)
        assertEquals("STUDIO-PC", c.name)
        assertContentEquals(d.phones[phone], c.key)

        val link = d.open(c)
        assertEquals("STUDIO-PC", link.hello.name)
        assertTrue("teleport" in link.hello.caps)
        val s = d.session()
        val hello = s.next("hello")
        assertEquals("Pixel 9", hello.text("name"))

        val heard = LinkedBlockingQueue<LinkIn>()
        val run = async { link.run { heard += it } }
        // Unknown messages and fields are left alone, and a wrong field costs only its message.
        s.send("""{"t":"somethingNew","x":1}""")
        s.send("""{"t":"tick","pos":"soon"}""")
        s.send("""{"t":"tick","pos":61250,"mood":"fine"}""")
        assertEquals(LinkIn.Tick(61250), heard.poll(10, TimeUnit.SECONDS))
        link.send(LinkWire.cmd(1, LinkCmd.Seek(5000)))
        assertEquals(5000, s.next("cmd").number("pos"))
        // Over many blocks, both ways.
        val name = "n".repeat(100_000)
        s.send("""{"t":"no","code":"$name"}""")
        assertEquals(LinkIn.No(null, name), heard.poll(10, TimeUnit.SECONDS))
        link.send(LinkWire.get("hidden", List(5000) { "s:$it-abcdefgh" })[0])
        assertEquals(5000, (s.next("get")["ids"] as kotlinx.serialization.json.JsonArray).size)
        link.close()
        assertEquals(LinkFail.Lost, run.await())
        assertTrue(s.awaitGone())
    }

    @Test
    fun connectsAgainWithNewKeys() = test { d ->
        val c = d.pairUp()
        val first = d.open(c)
        val one = d.session()
        one.next("hello")
        // What was sealed for the first session means nothing in the second.
        val recorded = one.seal(one.framed("""{"t":"tick","pos":1}"""))
        first.close()
        val second = d.open(c)
        val two = d.session()
        two.next("hello")
        val run = async { second.run {} }
        two.raw(recorded)
        assertEquals(LinkFail.NotProven, run.await())
        assertTrue(two.awaitGone())
        d.open(c).close()
    }

    @Test
    fun aWrongCodeIsTheComputersTry() = test { d ->
        assertEquals(LinkFail.WrongCode, failure { d.pairUp("123457") })
        assertEquals(1, d.tries)
        assertTrue(d.phones.isEmpty())
        repeat(4) { assertEquals(LinkFail.WrongCode, failure { d.pairUp("000000") }) }
        assertEquals(LinkFail.Tries, failure { d.pairUp() })
    }

    @Test
    fun aPairingTheComputerDoesNotConfirmIsNone() = test { d ->
        for (said in listOf("""{"t":"pair"}""", """{"t":"pair","ok":false}""", """{"t":"pair","ok":"true"}""", """{"t":"pair","ok":1}""", """{"t":"pair","ok":null}""", """{"t":"open","ok":true}""")) {
            d.saved = said
            assertEquals(LinkFail.NotProven, failure { d.pairUp() }, said)
        }
        d.saved = """{"t":"no","code":"busy"}"""
        assertEquals(LinkFail.Busy, failure { d.pairUp() })
        d.saved = null
        assertEquals(LinkFail.Lost, failure { d.pairUp() })
        // More than the phone knows of is fine, as anywhere.
        d.saved = """{"t":"pair","ok":true,"later":[1]}"""
        assertContentEquals(d.pairUp().key, d.phones[phone])
    }

    /** An address where nobody is. */
    private fun dead() = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { LinkAddress("127.0.0.1", it.localPort) }

    @Test
    fun aDeadAddressIsNotWaitedFor() = test { d ->
        d.code = "123456"
        // One that takes the connection and then says nothing.
        ServerSocket(0, 8, InetAddress.getLoopbackAddress()).use { silent ->
            val mute = LinkAddress("127.0.0.1", silent.localPort)
            val from = System.nanoTime()
            val c = LinkPairing.pair(sockets, { listOf(mute, dead(), d.address) }, phone, "Pixel 9", "123456")
            assertTrue(System.nanoTime() - from < 5_000_000_000, "it waited for the silent one")
            assertEquals(d.address, c.address)
            silent.accept().use { s ->
                s.soTimeout = 5_000
                assertEquals(LinkWire.MAGIC.size, s.getInputStream().readBytes().size, "greeted, and then closed")
            }
            val link = LinkConnection.open(sockets, listOf(mute, d.address), phone, c, hello = me)
            assertEquals(d.address, link.address)
            link.close()
        }
    }

    @Test
    fun theSlowerOneIsTheOneWhenItAloneAnswers() = test { d ->
        d.code = "123456"
        d.slowMs = 1_500
        assertEquals(d.address, LinkPairing.pair(sockets, { listOf(dead(), d.address) }, phone, "Pixel 9", "123456").address)
    }

    @Test
    fun ofTwoThatAnswerOnlyOneIsPairedWith() = test { d ->
        FakeDesktop(id = "0123456789abcdef").use { slow ->
            slow.slowMs = 2_000
            slow.code = "123456"
            d.code = "123456"
            assertEquals(LinkFail.WrongCode, failure { LinkPairing.pair(sockets, { listOf(slow.address, d.address) }, phone, "Pixel 9", "000000") })
            delay(2_500)
            assertEquals(1 to 0, d.tries to slow.tries)
        }
    }

    @Test
    fun whenNothingAnswersItIsTriedOnceMoreWhereItIsByThen() = test { d ->
        d.code = "123456"
        val a = dead()
        val b = dead()
        var asked = 0
        val e = assertFailsWith<LinkException> { LinkPairing.pair(sockets, { listOf(a, b).also { asked++ } }, phone, "Pixel 9", "123456") }
        assertEquals(LinkFail.Unreachable, e.why)
        assertEquals(listOf(a, b), e.tried)
        assertEquals(2, asked)
        // Its other address came while the code was typed.
        val at = ArrayDeque(listOf(listOf(a), listOf(d.address, a)))
        assertEquals(LinkFail.WrongCode, failure { LinkPairing.pair(sockets, { at.removeFirst() }, phone, "Pixel 9", "000000") })
        assertEquals(1, d.tries, "the first round is none of the code's tries")
    }

    @Test
    fun withoutACodeItSaysSo() = test { d ->
        assertEquals(LinkFail.NoCode, failure { LinkPairing.pair(sockets, { listOf(d.address) }, phone, "Pixel 9", "123456") })
    }

    @Test
    fun anUnknownPhoneIsTold() = test { d ->
        assertEquals(LinkFail.Unpaired, failure { d.open(Paired(d.id, "STUDIO-PC", ByteArray(32))) })
    }

    @Test
    fun aFakeComputerGetsNowhere() = test { d ->
        val c = d.pairUp()
        // The right id, but not the key: its hello does not open.
        d.wrongKey = true
        assertEquals(LinkFail.NotProven, failure { d.open(c) })
        d.wrongKey = false
        d.answerId = "ffffffffffffffff"
        assertEquals(LinkFail.NotProven, failure { d.open(c) })
        d.answerId = d.id
        for (bad in listOf(ByteArray(384), ByteArray(384).also { it[383] = 1 }, LinkCrypto.pad(LinkCrypto.N), LinkCrypto.pad(LinkCrypto.N - java.math.BigInteger.ONE), ByteArray(3))) {
            d.evilOneTime = bad
            assertEquals(LinkFail.NotProven, failure { d.open(c) })
        }
        d.evilOneTime = null
        d.evilPublic = LinkCrypto.bytes(LinkCrypto.N)
        assertEquals(LinkFail.WrongCode, failure { d.pairUp() })
        // The pairing it had still stands.
        d.open(c).close()
    }

    @Test
    fun somethingElseOnThePortIsNotSpokenTo() = test { d ->
        d.greeting = "HTTP/".toByteArray()
        assertEquals(LinkFail.NotProven, failure { d.pairUp() })
        d.greeting = "AERI".toByteArray() + 2
        assertEquals(LinkFail.NotProven, failure { d.pairUp() })
        d.close()
        assertEquals(LinkFail.Unreachable, failure { d.pairUp() })
    }

    @Test
    fun aTamperedBlockEndsIt() = test { d ->
        val link = d.open(d.pairUp())
        val s = d.session()
        val heard = LinkedBlockingQueue<LinkIn>()
        val run = async { link.run { heard += it } }
        s.send("""{"t":"tick","pos":1}""")
        val bytes = s.seal(s.framed("""{"t":"tick","pos":2}"""))
        bytes[5] = (bytes[5] + 1).toByte()
        s.raw(bytes)
        assertEquals(LinkFail.NotProven, run.await())
        assertEquals(LinkIn.Tick(1), heard.poll())
        assertNull(heard.poll())
    }

    @Test
    fun aRepeatedBlockEndsIt() = test { d ->
        val link = d.open(d.pairUp())
        val s = d.session()
        val heard = LinkedBlockingQueue<LinkIn>()
        val run = async { link.run { heard += it } }
        val bytes = s.seal(s.framed("""{"t":"cmd"}""") + s.framed("""{"t":"tick","pos":7}"""))
        s.raw(bytes)
        s.raw(bytes)
        assertEquals(LinkFail.NotProven, run.await())
        assertEquals(listOf<LinkIn>(LinkIn.Tick(7)), heard.toList())
    }

    @Test
    fun hugeAndBrokenMessagesEndIt() = test { d ->
        val c = d.pairUp()
        suspend fun ends(bytes: FakeDesktop.Session.() -> ByteArray) {
            val link = d.open(c)
            val s = d.session()
            val run = async { link.run {} }
            s.raw(s.seal(s.bytes()))
            assertEquals(LinkFail.NotProven, run.await())
        }
        ends { byteArrayOf(0, 16, 0, 1) }
        ends { byteArrayOf(-1, -1, -1, -1) }
        ends { byteArrayOf(0, 0, 0, 0) }
        ends { framed("[1,2]") }
        ends { framed("""{"t":""") }
        ends { byteArrayOf(0, 0, 0, 2, -1, -2) }
        // Up to the limit is fine.
        val link = d.open(c)
        val s = d.session()
        val got = CompletableDeferred<LinkIn>()
        val run = async { link.run { got.complete(it) } }
        val around = """{"t":"no","code":""}""".length
        s.send("""{"t":"no","code":"${"x".repeat(LinkWire.MAX - around)}"}""")
        assertIs<LinkIn.No>(got.await())
        link.close()
        run.await()
    }

    @Test
    fun silenceIsPingedAndThenTheEnd() = test { d ->
        val link = d.open(d.pairUp(), LinkConnection.Timing(pingMs = 200, deadMs = 1500))
        val s = d.session()
        val run = async { link.run {} }
        s.next("ping")
        s.next("ping")
        assertEquals(LinkFail.Lost, run.await())
        assertTrue(s.awaitGone())
    }

    @Test
    fun aPhoneThatSleptAnswersAMessageWithAPing() = test { d ->
        val clock = java.util.concurrent.atomic.AtomicLong()
        // Its own timer never comes round.
        val link = d.open(d.pairUp(), LinkConnection.Timing(pingMs = 60_000, clock = clock::get))
        val s = d.session()
        val got = LinkedBlockingQueue<LinkIn>()
        val run = async { link.run { got.put(it) } }
        s.send("""{"t":"come"}""")
        assertEquals(LinkIn.Come, withContext(Dispatchers.IO) { got.take() })
        clock.set(60_000)
        s.send("""{"t":"ping"}""")
        s.next("ping")
        link.close()
        run.await()
    }

    @Test
    fun cancellingClosesTheSocket() = test { d ->
        val link = d.open(d.pairUp(), LinkConnection.Timing(pingMs = 100))
        val s = d.session()
        val job = launch(Dispatchers.Default) { link.run {} }
        // It runs once it pings.
        s.next("ping")
        job.cancelAndJoin()
        assertTrue(s.awaitGone())
        // And while it waits for an answer that never comes.
        d.sayHello = false
        val opening = launch(Dispatchers.Default) { d.open(d.pairUp()) }
        val quiet = d.session()
        opening.cancelAndJoin()
        assertTrue(quiet.awaitGone())
    }
}
