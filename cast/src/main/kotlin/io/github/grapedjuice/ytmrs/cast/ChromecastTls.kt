/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import java.net.InetAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * TLS to a Chromecast, from the platform's own TLS.
 *
 * A Cast device makes its own certificate, new every few days and signed by nobody, so there is
 * nothing in the handshake to check it against. It proves who it is right after, with a second
 * certificate that Google signed at the factory ([DeviceAuth]); nothing else is said to it before
 * that. This holds for the one socket made here, never for the app's other connections, and only
 * at an address on the local network ([isLocal]), which is where a Chromecast is.
 */
internal object ChromecastTls {
    /**
     * Puts TLS over [socket], already connected to [host] at [port], shakes hands, and has the
     * device prove itself, each step within the socket's read timeout. Throws when the far end
     * does not speak TLS, or is no Cast device: one whose certificate goes back to one of [roots].
     */
    fun open(socket: Socket, host: String, port: Int, roots: List<X509Certificate> = CastTrustRoots.all): Socket {
        val tls = context.socketFactory.createSocket(socket, host, port, true) as SSLSocket
        tls.soTimeout = socket.soTimeout
        tls.startHandshake()
        val certificate = tls.session.peerCertificates.firstOrNull() as? X509Certificate
            ?: throw DeviceAuthException("No certificate from the device")
        try {
            DeviceAuth.check(tls.inputStream, tls.outputStream, certificate, roots)
        } catch (e: GeneralSecurityException) {
            throw DeviceAuthException("The device's proof can't be read", e)
        }
        return tls
    }

    /**
     * Whether [address] is on the local network ([Ssdp.isLanAddress]), or loopback, which is where
     * the tests' fake device listens.
     */
    fun isLocal(address: InetAddress): Boolean = address.isLoopbackAddress || Ssdp.isLanAddress(address)

    private val context: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(ProvenLater), null) }
    }

    /** Lets the handshake through with whatever certificate the device made itself; [DeviceAuth] then holds it to that certificate. */
    private object ProvenLater : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Only for connecting to a device")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("No certificate from the device")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
