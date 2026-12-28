package io.github.grapedjuice.ytmrs.player.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkCrypto
import io.github.grapedjuice.ytmrs.link.LinkWire
import io.github.grapedjuice.ytmrs.player.mayUseLocalNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import kotlin.coroutines.resume

/** A computer that says on the network that it takes phones. */
data class FoundComputer(val id: String, val name: String, val addresses: List<LinkAddress>)

/**
 * The computers a search has found, by the names they go by on the network. One that has another
 * name since is under both until the old one runs out, which can take more than an hour.
 */
internal class FoundComputers {
    private val here = LinkedHashMap<String, FoundComputer>()

    /** Each once, as it was found last. */
    val all: List<FoundComputer> get() = here.values.associateBy { it.id }.values.toList()

    /** [c] was found as [service]. Whether that is news. */
    fun found(service: String, c: FoundComputer): Boolean {
        // What one on two networks says on each names only the address it has there.
        val before = here[service]?.takeIf { it.id == c.id }?.addresses.orEmpty()
        if (here[service]?.copy(addresses = c.addresses) == c && before.containsAll(c.addresses)) return false
        // To the end, as the latest.
        here -= service
        here[service] = c.copy(addresses = (c.addresses + before).distinct().take(LinkAddress.MOST))
        return true
    }

    /** Nothing goes by [service] any more. Whether something did. */
    fun gone(service: String): Boolean = here.remove(service) != null
}

/**
 * Looks for computers on the network, with the system's own search. It runs only while
 * somebody follows [found]: it keeps the Wi-Fi awake for the answers.
 */
internal class LinkDiscovery(context: Context, scope: CoroutineScope) {
    private val app = context.applicationContext

    /** What is there now; empty at the start of each search. */
    val found: StateFlow<List<FoundComputer>> =
        search().flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), emptyList())

    /** What the system says; its calls come on a thread of its own. */
    private sealed interface Said {
        class Here(val service: NsdServiceInfo) : Said
        class Gone(val name: String) : Said
    }

    private fun search(): Flow<List<FoundComputer>> = channelFlow {
        if (!mayUseLocalNetwork(app)) return@channelFlow
        val nsd = app.getSystemService(NsdManager::class.java) ?: return@channelFlow
        val said = Channel<Said>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                Log.w(TAG, "link: the search did not start ($code)")
                said.close()
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(service: NsdServiceInfo) {
                said.trySend(Said.Here(service))
            }
            override fun onServiceLost(service: NsdServiceInfo) {
                said.trySend(Said.Gone(service.serviceName.orEmpty()))
            }
        }
        // Without it many phones never hear the answers.
        val awake = app.getSystemService(WifiManager::class.java)?.createMulticastLock("aeri-link")?.apply { setReferenceCounted(false) }
        try {
            awake?.acquire()
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            val here = FoundComputers()
            val again = HashMap<String, Job>()
            for (s in said) {
                val changed = when (s) {
                    is Said.Here -> {
                        val name = s.service.serviceName
                        val c = resolve(nsd, s.service)?.let(::computer)
                        // Its addresses change, or come one after the other, and nobody says so.
                        again.remove(name)?.cancel()
                        again[name] = launch {
                            delay(AGAIN_MS)
                            said.trySend(s)
                        }
                        c != null && here.found(name, c)
                    }
                    is Said.Gone -> {
                        again.remove(s.name)?.cancel()
                        here.gone(s.name)
                    }
                }
                if (changed) send(here.all)
            }
        } catch (_: SecurityException) {
            Log.w(TAG, "link: the search is not allowed")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "link: the search failed: ${e.javaClass.simpleName}")
        } finally {
            try {
                nsd.stopServiceDiscovery(listener)
            } catch (_: IllegalArgumentException) {
                // It never started.
            }
            if (awake?.isHeld == true) awake.release()
        }
    }

    /** Where [service] is. One at a time: older Androids turn a second one down while the first runs. */
    private suspend fun resolve(nsd: NsdManager, service: NsdServiceInfo): NsdServiceInfo? {
        repeat(RESOLVE_TRIES) {
            val r = withTimeoutOrNull(RESOLVE_MS) { resolveOnce(nsd, service) }
            if (r is NsdServiceInfo) return r
            // Another app part's turn: once more in a moment.
            if (r != NsdManager.FAILURE_ALREADY_ACTIVE) return null
            delay(RESOLVE_AGAIN_MS)
        }
        return null
    }

    /** The service with its address, or the code it failed with. */
    @Suppress("DEPRECATION") // Its replacement came with Android 14.
    private suspend fun resolveOnce(nsd: NsdManager, service: NsdServiceInfo): Any = suspendCancellableCoroutine { c ->
        nsd.resolveService(
            service,
            object : NsdManager.ResolveListener {
                override fun onServiceResolved(info: NsdServiceInfo) {
                    if (c.isActive) c.resume(info)
                }
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    if (c.isActive) c.resume(code)
                }
            },
        )
    }

    private fun computer(s: NsdServiceInfo): FoundComputer? {
        fun text(key: String): String? = s.attributes[key]?.decodeToString()
        if (text("v") != "1") return null
        val id = text("id")?.takeIf(LinkCrypto::isId) ?: return null
        @Suppress("DEPRECATION")
        val hosts = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) s.hostAddresses else listOfNotNull(s.host)
        if (s.port !in 1..65535) return null
        val addresses = LinkAddress.all(hosts.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }, text("a"), s.port)
        if (addresses.isEmpty()) return null
        return FoundComputer(id, LinkWire.name(s.serviceName, "Computer"), addresses)
    }

    private companion object {
        const val TAG = "aeri"
        const val TYPE = "_aeri._tcp"
        const val RESOLVE_MS = 5_000L
        const val RESOLVE_AGAIN_MS = 500L
        const val RESOLVE_TRIES = 3

        /** How long until one that was found is looked at again. */
        const val AGAIN_MS = 3_000L
    }
}
