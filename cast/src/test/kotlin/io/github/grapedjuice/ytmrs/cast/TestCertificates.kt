package io.github.grapedjuice.ytmrs.cast

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/** A certificate made for the tests, with the keys it is for. */
internal class MadeCertificate(val name: String, val certificate: X509Certificate, val keys: KeyPair)

/**
 * Makes certificates, as the maker of a Cast device does: X.509 version 3 with an RSA key, written
 * out by hand, since the platform reads certificates but has no way to make one.
 */
internal object TestCertificates {
    /** What a certificate says its key is for: the bits of its key usage. */
    const val SIGNING = 0x80
    const val CERTIFICATES = 0x04

    private val serial = AtomicLong(1)

    /**
     * One for [name], good from [from] to [until], signed by [signer] or by itself. [authority]
     * may sign others, with at most [below] more between those and the last one.
     */
    fun make(
        name: String,
        signer: MadeCertificate? = null,
        from: Long,
        until: Long,
        authority: Boolean = false,
        below: Int? = null,
        usage: Int? = if (authority) CERTIFICATES else SIGNING,
        keyBits: Int = 2048,
    ): MadeCertificate {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(keyBits) }.generateKeyPair()
        val constraints = when {
            !authority -> sequence()
            below == null -> sequence(TRUE)
            else -> sequence(TRUE, integer(below.toLong()))
        }
        val extensions = mutableListOf(sequence(oid(0x55, 0x1D, 0x13), TRUE, tagged(0x04, constraints)))
        if (usage != null) extensions += sequence(oid(0x55, 0x1D, 0x0F), TRUE, tagged(0x04, tagged(0x03, byteArrayOf(0, usage.toByte()))))
        val body = sequence(
            tagged(0xA0, integer(2)),
            integer(serial.getAndIncrement()),
            SHA256_WITH_RSA,
            nameOf(signer?.name ?: name),
            sequence(time(from), time(until)),
            nameOf(name),
            keys.public.encoded,
            tagged(0xA3, sequence(*extensions.toTypedArray())),
        )
        val signature = sign(signer?.keys ?: keys, body)
        val bytes = sequence(body, SHA256_WITH_RSA, tagged(0x03, byteArrayOf(0) + signature))
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes)) as X509Certificate
        return MadeCertificate(name, certificate, keys)
    }

    fun sign(keys: KeyPair, data: ByteArray, algorithm: String = "SHA256withRSA"): ByteArray = Signature.getInstance(algorithm).run {
        initSign(keys.private)
        update(data)
        sign()
    }

    private val TRUE = tagged(0x01, byteArrayOf(-1))
    private val SHA256_WITH_RSA = sequence(oid(0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x0B), tagged(0x05, ByteArray(0)))
    private val TIME = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC)

    private fun nameOf(name: String) = sequence(tagged(0x31, sequence(oid(0x55, 0x04, 0x03), tagged(0x0C, name.toByteArray()))))

    private fun time(ms: Long) = tagged(0x18, TIME.format(Instant.ofEpochMilli(ms)).toByteArray())

    private fun integer(value: Long) = tagged(0x02, BigInteger.valueOf(value).toByteArray())

    private fun oid(vararg bytes: Int) = tagged(0x06, ByteArray(bytes.size) { bytes[it].toByte() })

    private fun sequence(vararg parts: ByteArray) = tagged(0x30, parts.fold(ByteArray(0)) { all, part -> all + part })

    /** One DER value: its [tag], how long it is, and [content]. */
    private fun tagged(tag: Int, content: ByteArray): ByteArray {
        val size = content.size
        val length = when {
            size < 0x80 -> byteArrayOf(size.toByte())
            size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
            else -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + content
    }
}

/**
 * A Cast device made for the tests: a root of its own in place of Google's, the certificate that
 * root signed by way of another, the certificate of its connection, and its answer when asked to
 * prove itself.
 */
internal class MadeDevice(now: Long = System.currentTimeMillis()) {
    private val made = now - TimeUnit.DAYS.toMillis(365)
    private val end = now + TimeUnit.DAYS.toMillis(3650)

    val root = TestCertificates.make("Test root", from = made, until = end, authority = true)
    val maker = TestCertificates.make("Test maker", root, made, end, authority = true, below = 0)
    val own = TestCertificates.make("Test device", maker, made, end)

    /** What its connection shows, good for a day. */
    val connection = TestCertificates.make(
        "Test connection", from = now - TimeUnit.HOURS.toMillis(1), until = now + TimeUnit.DAYS.toMillis(1), usage = null,
    )

    val roots = listOf(root.certificate)

    /** Its answer to [challenge], over [shown]: what its connection shows, unless a test passes something else. */
    fun answer(challenge: ByteArray, shown: X509Certificate = connection.certificate): ByteArray {
        val nonce = challenge.copyOfRange(6, 22)
        val signature = TestCertificates.sign(own.keys, nonce + shown.encoded)
        return response(signature, own.certificate.encoded, listOf(maker.certificate.encoded), nonce)
    }

    /** TLS as the device speaks it. */
    fun tls(): SSLContext {
        val password = "made".toCharArray()
        val keys = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("device", connection.keys.private, password, arrayOf(connection.certificate))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, password) }
        return SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
    }

    companion object {
        /** An answer with these parts, signed with SHA-256 unless [hash] says otherwise. */
        fun response(signature: ByteArray, own: ByteArray, others: List<ByteArray>, nonce: ByteArray?, hash: Int = 1): ByteArray {
            var body = field(1, signature) + field(2, own)
            for (other in others) body += field(3, other)
            if (nonce != null) body += field(5, nonce)
            return field(2, body + byteArrayOf(0x30, hash.toByte()))
        }

        /** A protobuf field that holds bytes. */
        fun field(number: Int, value: ByteArray): ByteArray {
            var length = ByteArray(0)
            var rest = value.size
            while (rest >= 0x80) {
                length += (rest and 0x7F or 0x80).toByte()
                rest = rest ushr 7
            }
            return byteArrayOf((number shl 3 or 2).toByte()) + length + rest.toByte() + value
        }
    }
}
