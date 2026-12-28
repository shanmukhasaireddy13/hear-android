/*
 * Reduced OpenScreen fixtures at 1da31f4a548b128d88695a8fe30e2db31eddcaf2.
 * Copyright 2019 The Chromium Authors. BSD-3-Clause, see the bundled OpenScreen license.
 *
 * From Metrolist (https://github.com/MetrolistGroup/Metrolist), changed for Aeri in December 2026.
 * This covers the first test cases, from OpenScreen (https://chromium.googlesource.com/openscreen).
 * See THIRD_PARTY_NOTICES.md for the license text.
 */

package io.github.grapedjuice.ytmrs.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * The proof a Cast device gives, against one a real device gave (DeviceAuthRecordings.kt) and
 * against devices made here (TestCertificates.kt).
 */
class DeviceAuthTest {
    private fun bytes(base64: String): ByteArray = Base64.getDecoder().decode(base64)

    private fun certificate(base64: String): X509Certificate = DeviceAuth.certificate(bytes(base64))

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun refused(block: () -> Unit) {
        try {
            block()
        } catch (_: DeviceAuthException) {
            return
        }
        fail("Expected it to be refused")
    }

    private fun seconds(value: Long) = TimeUnit.SECONDS.toMillis(value)

    private val counted = ByteArray(16) { it.toByte() }
    private val signed = "STRING".toByteArray()
    private val realChain by lazy { listOf(certificate(REAL_DEVICE), certificate(REAL_MAKER)) }

    // Asking

    @Test
    fun `the question is the bytes devices expect`() {
        val message = CastChannel.Message("sender-0", "receiver-0", DeviceAuth.NAMESPACE, payloadBinary = DeviceAuth.challenge(counted))
        assertEquals(
            "0800" +
                "120873656e6465722d30" +
                "1a0a72656365697665722d30" +
                "222875726e3a782d636173743a636f6d2e676f6f676c652e636173742e74702e64657669636561757468" +
                "2801" +
                "3a18" + "0a16" + "0801" + "1210000102030405060708090a0b0c0d0e0f" + "1801",
            CastChannel.encode(message).hex(),
        )
    }

    @Test
    fun `the two roots are the ones published for Cast`() {
        val digests = CastTrustRoots.all.map { MessageDigest.getInstance("SHA-256").digest(it.encoded).hex() }
        assertEquals(
            listOf(
                "809af14700b3fe2611ad597eb1584d6354313b64ccdb3390f097fa3e5826d6ca",
                "caf6d1e37b532203e01a76bf07187bb731ccd38801565ab2211a2c0ab7f3bc46",
            ),
            digests,
        )
    }

    // A real device

    @Test
    fun `a real device's certificate goes back to a root`() {
        DeviceAuth.checkChain(realChain, CastTrustRoots.all, seconds(1_459_468_800)) // April 2016
        // The same without what signed it, or under another root.
        refused { DeviceAuth.checkChain(realChain.take(1), CastTrustRoots.all, seconds(1_459_468_800)) }
        refused { DeviceAuth.checkChain(realChain, CastTrustRoots.all.take(1), seconds(1_459_468_800)) }
        refused { DeviceAuth.checkChain(realChain.drop(1), CastTrustRoots.all, seconds(1_459_468_800)) }
    }

    @Test
    fun `a certificate that has run out counts for fifteen years more`() {
        DeviceAuth.checkChain(realChain, CastTrustRoots.all, seconds(2_119_478_400)) // March 2037
        refused { DeviceAuth.checkChain(realChain, CastTrustRoots.all, seconds(2_592_777_600)) } // 2052
        // Before it was made, there is no such mercy.
        refused { DeviceAuth.checkChain(realChain, CastTrustRoots.all, seconds(1_262_304_000)) } // 2010
    }

    @Test
    fun `a real device's signatures are read, and only over what it signed`() {
        fun answer(signature: ByteArray, sha256: Boolean) = DeviceAuth.Answer(signature, realChain, counted, sha256)
        DeviceAuth.checkSignature(answer(bytes(REAL_SHA1), sha256 = false), signed)
        DeviceAuth.checkSignature(answer(bytes(REAL_SHA256), sha256 = true), signed)
        refused { DeviceAuth.checkSignature(answer(bytes(REAL_SHA256), sha256 = true), "STRINGS".toByteArray()) }
        refused { DeviceAuth.checkSignature(answer(bytes(REAL_SHA1), sha256 = true), signed) }
        refused { DeviceAuth.checkSignature(answer(bytes(REAL_SHA256).also { it[9] = (it[9] + 1).toByte() }, sha256 = true), signed) }
        refused { DeviceAuth.checkSignature(answer(ByteArray(0), sha256 = true), signed) }
    }

    @Test
    fun `a real answer is read, and does not stand for a connection it was not made for`() {
        val answer = DeviceAuth.read(bytes(REAL_ANSWER))
        assertArrayEquals(counted, answer.nonce)
        assertTrue(answer.sha256)
        assertEquals(realChain, answer.certificates)
        DeviceAuth.checkSignature(answer, signed)
        // The same device, on the day of that connection.
        val now = seconds(1_488_400_000)
        DeviceAuth.checkConnection(certificate(REAL_CONNECTION), now)
        DeviceAuth.checkChain(answer.certificates, CastTrustRoots.all, now)
        refused { DeviceAuth.verify(bytes(REAL_ANSWER), counted, certificate(REAL_CONNECTION), now, CastTrustRoots.all) }
    }

    // Devices made here

    private val now = seconds(1_798_000_000)
    private val device by lazy { MadeDevice(now) }

    private fun verify(answer: ByteArray, nonce: ByteArray = counted, connection: X509Certificate = device.connection.certificate, at: Long = now, roots: List<X509Certificate> = device.roots) =
        DeviceAuth.verify(answer, nonce, connection, at, roots)

    @Test
    fun `a device that signed our number and its own connection has proved itself`() {
        verify(device.answer(DeviceAuth.challenge(counted)))
    }

    @Test
    fun `an answer to another question, connection or root is refused`() {
        val answer = device.answer(DeviceAuth.challenge(counted))
        refused { verify(answer, nonce = ByteArray(16)) }
        refused { verify(answer, connection = MadeDevice(now).connection.certificate) }
        refused { verify(answer, roots = CastTrustRoots.all) }
        refused { verify(answer, roots = emptyList()) }
        refused { verify(answer, at = now + TimeUnit.DAYS.toMillis(2)) }
    }

    @Test
    fun `an older device that names no number signed its connection alone`() {
        val shown = device.connection.certificate.encoded
        fun answer(over: ByteArray, hash: Int, algorithm: String) = MadeDevice.response(
            TestCertificates.sign(device.own.keys, over, algorithm), device.own.certificate.encoded, listOf(device.maker.certificate.encoded), nonce = null, hash = hash,
        )
        verify(answer(shown, 1, "SHA256withRSA"))
        verify(answer(shown, 0, "SHA1withRSA"))
        refused { verify(answer(counted + shown, 1, "SHA256withRSA")) }
    }

    @Test
    fun `only a certificate made for signing others may sign one`() {
        val year = TimeUnit.DAYS.toMillis(365)
        fun chain(root: MadeCertificate, vararg others: MadeCertificate) =
            DeviceAuth.checkChain(others.map { it.certificate }, listOf(root.certificate), now)
        fun made(name: String, signer: MadeCertificate?, authority: Boolean = false, below: Int? = null, usage: Int? = if (authority) TestCertificates.CERTIFICATES else TestCertificates.SIGNING, keyBits: Int = 2048) =
            TestCertificates.make(name, signer, now - year, now + year, authority, below, usage, keyBits)

        val root = made("Root", null, authority = true)
        val maker = made("Maker", root, authority = true, below = 0)
        chain(root, made("Device", root))
        chain(root, made("Device", maker), maker)
        // A device's own certificate, used to sign another's.
        val device = made("Device", maker)
        refused { chain(root, made("Other", device), device, maker) }
        // One certificate more than the maker's allows between it and a device.
        val between = made("Between", maker, authority = true)
        refused { chain(root, made("Device", between), between, maker) }
        // One that may sign, but not certificates.
        val signsOnly = made("Signs", root, authority = true, usage = TestCertificates.SIGNING)
        refused { chain(root, made("Device", signsOnly), signsOnly) }
        // A device's certificate that is not for signing, and a key anyone could break.
        refused { chain(root, made("Device", root, usage = 0x20)) }
        refused { chain(root, made("Device", root, keyBits = 1024)) }
    }

    @Test
    fun `a certificate made for a short time gets no mercy once it has run out`() {
        val day = TimeUnit.DAYS.toMillis(1)
        val root = TestCertificates.make("Root", from = now - 100 * day, until = now + 100 * day, authority = true)
        val short = TestCertificates.make("Device", root, now - 100 * day, now - day)
        refused { DeviceAuth.checkChain(listOf(short.certificate), listOf(root.certificate), now) }
        val long = TestCertificates.make("Device", root, now - 2000 * day, now - day)
        DeviceAuth.checkChain(listOf(long.certificate), listOf(root.certificate), now)
    }

    @Test
    fun `a connection's certificate is good today, and not for long`() {
        val hour = TimeUnit.HOURS.toMillis(1)
        fun good(from: Long, until: Long) = DeviceAuth.checkConnection(TestCertificates.make("Connection", from = from, until = until).certificate, now)
        good(now - hour, now + 48 * hour)
        refused { good(now - 48 * hour, now - hour) }
        refused { good(now + hour, now + 48 * hour) }
        refused { good(now - hour, now + 24 * 30 * hour) }
    }

    @Test
    fun `an answer that can't be read is refused`() {
        // An error (field 3) in place of an answer, and nothing at all.
        refused { DeviceAuth.read(MadeDevice.field(3, byteArrayOf(8, 0))) }
        refused { DeviceAuth.read(ByteArray(0)) }
        val own = device.own.certificate.encoded
        refused { DeviceAuth.read(MadeDevice.response(ByteArray(8), byteArrayOf(1, 2, 3), emptyList(), counted)) }
        refused { DeviceAuth.read(MadeDevice.response(ByteArray(8), own, emptyList(), counted, hash = 7)) }
        refused { DeviceAuth.read(MadeDevice.response(ByteArray(8), own, List(8) { own }, counted)) }
        assertFalse(DeviceAuth.read(MadeDevice.response(ByteArray(8), own, emptyList(), counted, hash = 0)).sha256)
    }

    // Over a connection

    @Test
    fun `the answer is waited for past other messages, and not forever`() {
        fun other() = CastChannel.frame(CastChannel.Message("receiver-0", "*", Chromecast.NS_HEARTBEAT, """{"type":"PING"}"""))
        fun check(vararg frames: ByteArray): ByteArray {
            val asked = ByteArrayOutputStream()
            val input = ByteArrayInputStream(frames.fold(ByteArray(0)) { all, frame -> all + frame })
            DeviceAuth.check(input, asked, device.connection.certificate, device.roots, now)
            return asked.toByteArray()
        }
        // An answer made before the question was asked is an answer to another one.
        val early = CastChannel.Message("receiver-0", "sender-0", DeviceAuth.NAMESPACE, payloadBinary = device.answer(DeviceAuth.challenge(counted)))
        refused { check(other(), CastChannel.frame(early)) }
        refused { check() }
        refused { check(*Array(20) { other() }) }
        // One that names no number, as an older device's, is good whenever it was made.
        val shown = device.connection.certificate.encoded
        val old = MadeDevice.response(TestCertificates.sign(device.own.keys, shown), device.own.certificate.encoded, listOf(device.maker.certificate.encoded), nonce = null)
        val asked = check(other(), other(), CastChannel.frame(CastChannel.Message("receiver-0", "sender-0", DeviceAuth.NAMESPACE, payloadBinary = old)))
        val question = CastChannel.read(ByteArrayInputStream(asked))!!
        assertEquals(DeviceAuth.NAMESPACE, question.namespace)
        assertEquals(24, question.payloadBinary!!.size)
    }
}
