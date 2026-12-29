package io.github.grapedjuice.ytmrs.link

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.long
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * The computer's half, written from the protocol's description and not from the phone's code
 * (but for the group, the hash and HKDF, which the test vectors hold to outside numbers).
 */
class FakeDesktop(val id: String = "8899aabbccddeeff", private val name: String = "STUDIO-PC") : AutoCloseable {
    private val server = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
    val address = LinkAddress("127.0.0.1", server.localPort)

    /** How long it takes to greet. */
    @Volatile var slowMs = 0L

    /** The code on the screen, or null for none. */
    @Volatile var code: String? = null
    @Volatile var tries = 0
    @Volatile var usedUp = false

    /** Phones it knows. */
    val phones = HashMap<String, ByteArray>()

    /** What a test does differently. */
    @Volatile var greeting: ByteArray = "AERI".toByteArray() + 1
    @Volatile var answerId = id
    @Volatile var evilPublic: ByteArray? = null
    @Volatile var evilOneTime: ByteArray? = null
    @Volatile var wrongKey = false
    @Volatile var sayHello = true

    /** What it says once the phone is saved; null hangs up. */
    @Volatile var saved: String? = """{"t":"pair","ok":true}"""

    /** Sessions that came up, oldest first. */
    val sessions = LinkedBlockingQueue<Session>()
    val problems = LinkedBlockingQueue<String>()

    private val accepting: Thread

    init {
        accepting = thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true) {
                    try {
                        serve(s)
                    } catch (e: IOException) {
                        problems += e.toString()
                        s.close()
                    }
                }
            }
        }
    }

    override fun close() {
        server.close()
        // The port can still take a connection until the thread in accept() has left.
        accepting.join()
        sessions.forEach { it.socket.close() }
    }

    fun session(): Session = checkNotNull(sessions.poll(10, TimeUnit.SECONDS)) { "no session: $problems" }

    private fun h(vararg p: ByteArray) = LinkCrypto.hash(*p)
    private fun n(b: ByteArray) = BigInteger(1, b)

    private fun serve(s: Socket) {
        val input = DataInputStream(s.getInputStream())
        val out = DataOutputStream(s.getOutputStream())
        val theirs = ByteArray(5).also(input::readFully)
        Thread.sleep(slowMs)
        out.write(greeting)
        if (!theirs.contentEquals("AERI".toByteArray() + 1)) return s.close()
        val first = read(input)
        when (first.text("t")) {
            "pair" -> pair(first, input, out)
            "open" -> return open(first, s, input, out)
        }
        s.close()
    }

    private fun read(input: DataInputStream): JsonObject {
        val size = input.readInt()
        check(size <= 4096) { "a plain message of $size bytes" }
        return Json.parseToJsonElement(String(ByteArray(size).also(input::readFully))) as JsonObject
    }

    private fun write(out: DataOutputStream, text: String) {
        val b = text.toByteArray()
        out.writeInt(b.size)
        out.write(b)
        out.flush()
    }

    /** SRP-6a's client. */
    private fun pair(m: JsonObject, input: DataInputStream, out: DataOutputStream) {
        if (usedUp) return write(out, """{"t":"no","code":"tries"}""")
        val pin = code ?: return write(out, """{"t":"no","code":"closed"}""")
        val group = LinkCrypto.N
        val g = BigInteger.valueOf(5)
        val salt = LinkCrypto.unb64(m.text("salt"))!!
        val bPub = n(LinkCrypto.unb64(m.text("B"))!!)
        val a = n(LinkCrypto.random(32))
        val aPub = g.modPow(a, group)
        val k = n(h(LinkCrypto.bytes(group), LinkCrypto.pad(g)))
        val u = n(h(LinkCrypto.pad(aPub), LinkCrypto.pad(bPub)))
        val x = n(h(salt, h("aeri-link:$pin".toByteArray())))
        val s = (bPub - k * g.modPow(x, group)).mod(group).modPow(a + u * x, group)
        val key = h(LinkCrypto.bytes(s))
        val m1 = LinkCrypto.proof(salt, LinkCrypto.bytes(aPub), LinkCrypto.bytes(bPub), key)
        tries++
        if (tries >= 5) {
            usedUp = true
            code = null
        }
        val sent = evilPublic ?: LinkCrypto.bytes(aPub)
        write(out, """{"t":"pair","v":1,"id":"$answerId","name":"$name","A":"${LinkCrypto.b64(sent)}","M1":"${LinkCrypto.b64(m1)}","later":{"x":[1]}}""")
        val proof = read(input)
        if (!LinkCrypto.unb64(proof.text("M2")).contentEquals(h(LinkCrypto.bytes(aPub), m1, key))) return
        tries--
        val phone = m.text("id")!!
        phones[phone] = LinkCrypto.hkdf(key, (phone + id).toByteArray(), "aeri-link pair".toByteArray())
        saved?.let { write(out, it) }
    }

    private fun open(m: JsonObject, s: Socket, input: DataInputStream, out: DataOutputStream) {
        val pairKey = phones[m.text("id")]
        if (pairKey == null) {
            write(out, """{"t":"no","code":"unpaired"}""")
            return s.close()
        }
        val mine = LinkCrypto.random(32)
        val once = n(LinkCrypto.random(32))
        val e = LinkCrypto.pad(BigInteger.valueOf(5).modPow(once, LinkCrypto.N))
        val theirs = LinkCrypto.unb64(m.text("e"))!!
        check(theirs.size == 384)
        write(out, """{"t":"open","v":1,"id":"$answerId","n":"${LinkCrypto.b64(mine)}","e":"${LinkCrypto.b64(evilOneTime ?: e)}"}""")
        val dh = LinkCrypto.pad(n(theirs).modPow(once, LinkCrypto.N))
        val salt = LinkCrypto.unb64(m.text("n"))!! + mine
        val ikm = (if (wrongKey) ByteArray(32) else pairKey) + dh
        fun key(way: String) = LinkCrypto.hkdf(ikm, salt, "aeri-link $way".toByteArray() + theirs + e)
        val session = Session(s, input, out, writeKey = key("d2p"), readKey = key("p2d"))
        if (sayHello) session.send("""{"t":"hello","app":"desktop","ver":"2.2.0","name":"$name","now":1766500000000,"caps":["remote","play","sound","hidden","teleport"],"new":true}""")
        session.listen()
        sessions += session
        // Closed while this one was coming up.
        if (server.isClosed) s.close()
    }

    /** One session, seen from the computer. */
    class Session(val socket: Socket, private val input: DataInputStream, private val out: DataOutputStream, writeKey: ByteArray, readKey: ByteArray) {
        private val writeKey = SecretKeySpec(writeKey, "ChaCha20")
        private val readKey = SecretKeySpec(readKey, "ChaCha20")
        private var written = 0L
        private var opened = 0L

        /** What came, in order. */
        val messages = LinkedBlockingQueue<JsonObject>()
        @Volatile var gone = false

        private fun nonce(n: Long) = IvParameterSpec(ByteArray(12).also { for (i in 0 until 8) it[4 + i] = (n shr (8 * i)).toByte() })

        fun seal(plain: ByteArray): ByteArray {
            var all = ByteArray(0)
            for (from in plain.indices step 1024) {
                val part = plain.copyOfRange(from, minOf(from + 1024, plain.size))
                val header = byteArrayOf((part.size and 255).toByte(), (part.size shr 8).toByte())
                val c = Cipher.getInstance("ChaCha20-Poly1305")
                c.init(Cipher.ENCRYPT_MODE, writeKey, nonce(written++))
                c.updateAAD(header)
                all += header + c.doFinal(part)
            }
            return all
        }

        fun framed(text: String): ByteArray {
            val b = text.toByteArray()
            return byteArrayOf((b.size shr 24).toByte(), (b.size shr 16).toByte(), (b.size shr 8).toByte(), b.size.toByte()) + b
        }

        fun raw(bytes: ByteArray) {
            out.write(bytes)
            out.flush()
        }

        fun send(text: String) = raw(seal(framed(text)))

        fun listen() {
            thread(isDaemon = true) {
                try {
                    var plain = ByteArray(0)
                    while (true) {
                        val header = ByteArray(2).also(input::readFully)
                        val size = (header[0].toInt() and 255) or ((header[1].toInt() and 255) shl 8)
                        val sealed = ByteArray(size + 16).also(input::readFully)
                        val c = Cipher.getInstance("ChaCha20-Poly1305")
                        c.init(Cipher.DECRYPT_MODE, readKey, nonce(opened++))
                        c.updateAAD(header)
                        plain += c.doFinal(sealed)
                        while (plain.size >= 4) {
                            val n = BigInteger(1, plain.copyOf(4)).toInt()
                            if (plain.size < 4 + n) break
                            messages += Json.parseToJsonElement(String(plain, 4, n)) as JsonObject
                            plain = plain.copyOfRange(4 + n, plain.size)
                        }
                    }
                } catch (_: Exception) {
                    gone = true
                }
            }
        }

        /** The next message that is a [type], leaving out others. */
        fun next(type: String): JsonObject {
            val until = System.nanoTime() + 10_000_000_000
            while (System.nanoTime() < until) {
                val m = messages.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (m.text("t") == type) return m
            }
            error("no $type came")
        }

        fun awaitGone(): Boolean {
            repeat(100) {
                if (gone) return true
                Thread.sleep(50)
            }
            return false
        }
    }
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.number(key: String): Long = (this[key] as JsonPrimitive).long
