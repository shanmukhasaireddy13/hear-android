/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.player

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import io.github.grapedjuice.ytmrs.cast.CastDevice
import io.github.grapedjuice.ytmrs.cast.CastDevices
import io.github.grapedjuice.ytmrs.cast.CastProtocol
import io.github.grapedjuice.ytmrs.cast.Chromecast
import io.github.grapedjuice.ytmrs.cast.DlnaDiscovery
import io.github.grapedjuice.ytmrs.cast.FCast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetAddress
import javax.net.SocketFactory

/**
 * Looks for speakers and TVs on the Wi-Fi between [start] and [stop]: Chromecasts and FCast
 * receivers by the system's own service discovery, and DLNA ones by asking the network every
 * [SEARCH_EVERY_MS]. A search that fails has found nothing; the others go on.
 */
internal class CastSearch(context: Context, private val scope: CoroutineScope, private val network: CastNetwork) {
    private val nsd by lazy { context.getSystemService(NsdManager::class.java) }

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())

    /** What has answered so far, by name. */
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    // Everything below is guarded by the lock: the system calls back on threads of its own.
    private val lock = Any()

    /** Found by service discovery, by service name, for each kind. */
    private val services = SERVICES.keys.associateWith { LinkedHashMap<String, CastDevice>() }
    private var dlna: List<CastDevice> = emptyList()
    private val listeners = mutableListOf<NsdManager.DiscoveryListener>()
    private var asking: Job? = null

    /** Resolved one at a time, whichever kind they are: before Android 14 a second one at once fails outright. */
    private val toResolve = ArrayDeque<Pair<CastProtocol, NsdServiceInfo>>()

    /** The search a resolve under way belongs to; null with none under way. */
    private var resolving: Any? = null

    fun start() = synchronized(lock) {
        if (asking != null) return@synchronized
        for ((protocol, type) in SERVICES) {
            val listener = listener(protocol)
            try {
                nsd?.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) ?: continue
                listeners += listener
            } catch (e: RuntimeException) {
                Log.w(TAG, "no discovery of $type: ${e.javaClass.simpleName}")
            }
        }
        asking = scope.launch(Dispatchers.IO) {
            while (true) {
                askDlna()
                delay(SEARCH_EVERY_MS)
            }
        }
    }

    fun stop() = synchronized(lock) {
        for (listener in listeners) {
            try {
                nsd?.stopServiceDiscovery(listener)
            } catch (_: RuntimeException) {
            }
        }
        listeners.clear()
        asking?.cancel()
        asking = null
        toResolve.clear()
        resolving = null
        // The next search starts from nothing: what was here an hour ago may not be now.
        services.values.forEach { it.clear() }
        dlna = emptyList()
        _devices.value = emptyList()
    }

    private suspend fun askDlna() {
        val job = currentCoroutineContext()[Job]
        val wifi = network.wifi()?.network
        val found = try {
            DlnaDiscovery.search(
                prepare = { socket -> wifi?.bindSocket(socket) },
                http = DlnaDiscovery.descriptionHttp(wifi?.socketFactory ?: SocketFactory.getDefault()),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Not allowed on the local network, or no network at all.
            Log.w(TAG, "the search for speakers failed: ${e.javaClass.simpleName}")
            return
        }
        synchronized(lock) {
            // Stopped meanwhile: the list is not this search's any more.
            if (job?.isActive == false) return
            dlna = found
            publish()
        }
    }

    private fun publish() {
        _devices.value = CastDevices.merge(
            chromecast = services.getValue(CastProtocol.CHROMECAST).values,
            fcast = services.getValue(CastProtocol.FCAST).values,
            dlna = dlna,
        )
    }

    private fun listener(protocol: CastProtocol) = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            Log.w(TAG, "discovery of $serviceType did not start: $errorCode")
        }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onServiceFound(info: NsdServiceInfo) = synchronized(lock) {
            if (this !in listeners) return@synchronized
            toResolve.addLast(protocol to info)
            resolveNext()
        }

        override fun onServiceLost(info: NsdServiceInfo) = synchronized(lock) {
            if (this in listeners && services.getValue(protocol).remove(info.serviceName) != null) publish()
        }
    }

    /** Called with the lock held. */
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving != null) return
        val (protocol, next) = toResolve.removeFirstOrNull() ?: return
        val turn = Any()
        resolving = turn
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = done(null)
            override fun onServiceResolved(info: NsdServiceInfo) = done(deviceOf(protocol, info))

            private fun done(device: CastDevice?) = synchronized(lock) {
                // The search it was for has ended.
                if (resolving !== turn) return@synchronized
                resolving = null
                if (device != null) {
                    services.getValue(protocol)[next.serviceName] = device
                    publish()
                }
                resolveNext()
            }
        }
        try {
            nsd?.resolveService(next, listener)
        } catch (e: RuntimeException) {
            resolving = null
            Log.w(TAG, "a speaker's address could not be asked for: ${e.javaClass.simpleName}")
        }
    }

    private fun deviceOf(protocol: CastProtocol, info: NsdServiceInfo): CastDevice? {
        val addresses = addressesOf(info)
        val host = addresses.minByOrNull { if (it is Inet4Address) 0 else 1 } ?: return null
        if (info.port <= 0) return null
        val device = when (protocol) {
            CastProtocol.FCAST -> CastDevices.fcast(info.serviceName, host, info.port, info.attributes)
            CastProtocol.CHROMECAST -> CastDevices.chromecast(info.serviceName, host, info.port, info.attributes)
            CastProtocol.DLNA -> return null
        }
        return device.copy(addresses = addresses.mapNotNullTo(LinkedHashSet()) { it.hostAddress })
    }

    @Suppress("DEPRECATION")
    private fun addressesOf(info: NsdServiceInfo): List<InetAddress> =
        if (Build.VERSION.SDK_INT >= 34) info.hostAddresses else listOfNotNull(info.host)

    private companion object {
        const val TAG = "aeri"
        const val SEARCH_EVERY_MS = 10_000L

        /** What each kind of receiver calls itself in service discovery. */
        val SERVICES = mapOf(
            CastProtocol.CHROMECAST to Chromecast.SERVICE_TYPE,
            CastProtocol.FCAST to FCast.SERVICE_TYPE,
        )
    }
}
