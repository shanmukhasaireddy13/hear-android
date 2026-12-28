package io.github.grapedjuice.ytmrs.cast

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit

/** What answered could not prove that it is a Cast device. */
class DeviceAuthException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * How a Cast device proves what it is, asked once, right after the TLS handshake and before
 * anything else is said.
 *
 * Every Cast device leaves the factory with a key and a certificate for it, signed by way of a
 * certificate or two by one of Google's roots ([CastTrustRoots]). Asked with a random number, it
 * signs that number together with the certificate the connection itself uses. So the answer can't
 * be one heard before, and nobody can sit between the phone and the device passing it on.
 *
 * The message is a protobuf in the binary payload of a [CastChannel.Message]: a challenge in its
 * field 1, and the device's answer in field 2, whose own fields are
 *
 *     1 signature                  bytes
 *     2 client_auth_certificate    bytes   the device's certificate, DER
 *     3 intermediate_certificate   bytes   repeated: what signed it, up to the root
 *     4 signature_algorithm        varint  1 RSASSA_PKCS1v15, which is all there is
 *     5 sender_nonce               bytes   the number it was asked with
 *     6 hash_algorithm             varint  0 SHA-1, 1 SHA-256
 *
 * There is also a list of devices Google has taken back its word for, which is not looked at: it
 * matters to those who sell films, not to a song played at home.
 */
internal object DeviceAuth {
    const val NAMESPACE = "urn:x-cast:com.google.cast.tp.deviceauth"

    private const val NONCE_BYTES = 16

    /** An answer holds a few certificates, so it can be longer than any other message. */
    private const val MAX_ANSWER = 128 * 1024
    private const val MAX_CERTIFICATE = 16 * 1024
    private const val MAX_CERTIFICATES = 8
    private const val MIN_KEY_BITS = 2048

    /** Other messages that may come before the answer. */
    private const val MAX_OTHERS = 8

    /** The connection's own certificate is made anew every day or two; one good for longer than this is not a device's. */
    private val MAX_TLS_LIFE_MS = TimeUnit.DAYS.toMillis(4)

    private const val YEAR_DAYS = 365L

    /**
     * Has the device at the other end of [input] and [output] prove itself, whose connection shows
     * [connection] as its certificate. Throws a [DeviceAuthException] when it can't, and any other
     * [IOException] when the connection breaks or goes quiet.
     */
    fun check(input: InputStream, output: OutputStream, connection: X509Certificate, roots: List<X509Certificate>, now: Long = System.currentTimeMillis()) {
        val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        output.write(CastChannel.frame(CastChannel.Message(Chromecast.PLATFORM_SENDER, Chromecast.PLATFORM_RECEIVER, NAMESPACE, payloadBinary = challenge(nonce))))
        output.flush()
        repeat(MAX_OTHERS) {
            val message = CastChannel.read(input, MAX_ANSWER) ?: throw DeviceAuthException("The device hung up when asked to prove itself")
            val payload = message.payloadBinary
            if (message.namespace == NAMESPACE && payload != null) return verify(payload, nonce, connection, now, roots)
        }
        throw DeviceAuthException("The device did not answer when asked to prove itself")
    }

    /** The question: a signature in PKCS #1 v1.5 (field 1), over [nonce] (2), with SHA-256 (3), all in field 1 of the message. */
    fun challenge(nonce: ByteArray): ByteArray {
        require(nonce.size == NONCE_BYTES)
        return byteArrayOf(0x0A, 22, 0x08, 1, 0x12, 16) + nonce + byteArrayOf(0x18, 1)
    }

    /** Throws unless [payload] is the answer of a real device to [nonce], on the connection that shows [connection]. */
    fun verify(payload: ByteArray, nonce: ByteArray, connection: X509Certificate, now: Long, roots: List<X509Certificate>) {
        val answer = read(payload)
        // Older devices don't say which number they signed, having signed none.
        if (answer.nonce.isNotEmpty() && !answer.nonce.contentEquals(nonce)) throw DeviceAuthException("The answer is to another question")
        checkConnection(connection, now)
        checkChain(answer.certificates, roots, now)
        checkSignature(answer, answer.nonce + connection.encoded)
    }

    /** The device's answer. The first of [certificates] is its own. */
    class Answer(val signature: ByteArray, val certificates: List<X509Certificate>, val nonce: ByteArray, val sha256: Boolean)

    fun read(payload: ByteArray): Answer {
        var response: ByteArray? = null
        ProtoReader(payload).forEach(number = { _, _ -> }, data = { field, value -> if (field == 2) response = value })
        val body = response ?: throw DeviceAuthException("The device would not prove itself")
        var signature = ByteArray(0)
        var nonce = ByteArray(0)
        var own: ByteArray? = null
        val others = mutableListOf<ByteArray>()
        var algorithm = 1L
        var hash = 0L
        ProtoReader(body).forEach(
            number = { field, value ->
                when (field) {
                    4 -> algorithm = value
                    6 -> hash = value
                }
            },
            data = { field, value ->
                when (field) {
                    1 -> signature = value
                    2 -> own = value
                    3 -> others += value
                    5 -> nonce = value
                }
            },
        )
        if (algorithm != 1L || hash !in 0L..1L) throw DeviceAuthException("Signed in a way that is not known")
        val first = own ?: throw DeviceAuthException("No certificate in the answer")
        if (others.size >= MAX_CERTIFICATES) throw DeviceAuthException("Too many certificates in the answer")
        return Answer(signature, (listOf(first) + others).map(::certificate), nonce, sha256 = hash == 1L)
    }

    /** The certificate in the DER [bytes]. */
    fun certificate(bytes: ByteArray): X509Certificate {
        if (bytes.size > MAX_CERTIFICATE) throw DeviceAuthException("A certificate of ${bytes.size} bytes")
        return try {
            CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
        } catch (e: GeneralSecurityException) {
            throw DeviceAuthException("A certificate that can't be read", e)
        }
    }

    /** The certificate of the connection stands for how long the device's signature over it does. */
    fun checkConnection(connection: X509Certificate, now: Long) {
        val ends = connection.notAfter.time
        if (now < connection.notBefore.time || now > ends) throw DeviceAuthException("The connection's certificate is not good today")
        if (ends - now > MAX_TLS_LIFE_MS) throw DeviceAuthException("The connection's certificate is good for too long")
    }

    /**
     * Throws unless the first of [certificates] is a device's, signed by way of the others by one
     * of [roots].
     *
     * Certificates that have run out still count, for as long as fifteen years past the device's
     * own: millions of devices in use have one that did, and can't be given another. That goes only
     * for certificates made to last more than five years, as those of devices are. They are then
     * looked at as of a week before the first of them ran out.
     */
    fun checkChain(certificates: List<X509Certificate>, roots: List<X509Certificate>, now: Long) {
        val chain = chain(certificates, roots)
        val device = chain.first()
        if (device.keyUsage?.get(DIGITAL_SIGNATURE) != true) throw DeviceAuthException("The device's certificate is not for signing")
        // The root is trusted for being the root, whatever its dates.
        val dated = chain.dropLast(1)
        fun good(at: Long) = dated.all { at >= it.notBefore.time && at <= it.notAfter.time }
        if (good(now)) return
        val firstEnd = dated.minOf { it.notAfter.time }
        val long = dated.all { it.notAfter.time - it.notBefore.time > TimeUnit.DAYS.toMillis(5 * YEAR_DAYS) }
        val latest = device.notAfter.time + TimeUnit.DAYS.toMillis(15 * YEAR_DAYS)
        if (!long || now < firstEnd || now > latest || !good(firstEnd - TimeUnit.DAYS.toMillis(7))) throw DeviceAuthException("The device's certificate has run out")
    }

    /** From the device's certificate up to the root that vouches for it, each signed by the next. */
    private fun chain(certificates: List<X509Certificate>, roots: List<X509Certificate>): List<X509Certificate> {
        val chain = mutableListOf(certificates.first())
        val left = certificates.drop(1).toMutableList()
        while (true) {
            val last = chain.last()
            strong(last.publicKey)
            // How many certificates stand between this one's signer and the device's own.
            val between = chain.size - 1
            val root = roots.firstOrNull { last.isSignedBy(it, between) }
            if (root != null) return chain + root
            val next = left.firstOrNull { last.isSignedBy(it, between) } ?: throw DeviceAuthException("The device's certificate is not from Google")
            left.remove(next)
            chain += next
        }
    }

    private fun X509Certificate.isSignedBy(signer: X509Certificate, between: Int): Boolean {
        if (issuerX500Principal != signer.subjectX500Principal) return false
        // -1 for a certificate that may not sign others, and otherwise how many may stand below it.
        if (signer.basicConstraints < between) return false
        if (signer.keyUsage?.get(SIGNS_CERTIFICATES) == false) return false
        return try {
            verify(signer.publicKey)
            true
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    private fun strong(key: PublicKey) {
        if (key !is RSAPublicKey || key.modulus.bitLength() < MIN_KEY_BITS) throw DeviceAuthException("A key that is too weak")
    }

    /** Throws unless the device signed [data]. */
    fun checkSignature(answer: Answer, data: ByteArray) {
        val good = try {
            Signature.getInstance(if (answer.sha256) "SHA256withRSA" else "SHA1withRSA").run {
                initVerify(answer.certificates.first().publicKey)
                update(data)
                verify(answer.signature)
            }
        } catch (e: GeneralSecurityException) {
            throw DeviceAuthException("The device's signature can't be read", e)
        }
        if (!good) throw DeviceAuthException("The device did not sign this")
    }

    /** Places in [X509Certificate.getKeyUsage]. */
    private const val DIGITAL_SIGNATURE = 0
    private const val SIGNS_CERTIFICATES = 5
}
