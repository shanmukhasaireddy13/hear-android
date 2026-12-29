package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkIn
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.LinkLedger
import io.github.grapedjuice.ytmrs.link.LinkSync
import io.github.grapedjuice.ytmrs.player.readUntilKnown
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Runs [LinkSync] for the computers connected now, one thing at a time and on [disk]. Changes
 * made here are noted as they are made while a computer is paired, connected or not, so that
 * their time is right; without one nothing is read or followed.
 */
internal class LinkSyncing(
    private val scope: CoroutineScope,
    private val disk: CoroutineDispatcher,
    private val store: LinkStore,
    /** What syncs, given what to tell when sources came: how many. */
    make: ((Int) -> Unit) -> List<LinkKind>,
    /** Sources came: the computer's name and how many. */
    private val arrived: (String, Int) -> Unit,
) {
    private val kinds by lazy { make { count -> arrived(from, count) } }
    private val secret by lazy { kinds.filter { it.secret }.mapTo(HashSet()) { it.name } }
    private val turn = Mutex()

    // These two are used in a [turn] only.
    private var sync: LinkSync? = null

    /** The computer that is being heard. */
    private var from = ""

    /** What follows the changes of each kind. */
    private val following = HashMap<String, Job>()

    /** The kinds to share with a computer now: the sources, the listening history and the settings only when they are switched on for it. */
    fun offers(c: Computer): Set<String> = kinds.filter { it.ready && when (it.name) {
        LinkCaps.SOURCES -> c.shareSources
        LinkCaps.PLAYS -> c.sharePlays
        LinkCaps.SETTINGS -> c.shareSettings
        else -> true
    } }.mapTo(HashSet()) { it.name }

    /** Follows what is changed here in the kinds of these [names] and no others. On the main thread. */
    fun follow(names: Set<String>) {
        for (n in following.keys - names) following.remove(n)?.cancel()
        if (names.isEmpty()) return
        for (k in kinds) if (k.name in names && k.name !in following) following[k.name] = scope.launch(disk) {
            k.changes.collectLatest {
                // A slider is still moving, or more is to come.
                delay(REST_MS)
                turn.withLock { opened()?.look(setOf(k.name)) }
            }
        }
    }

    /** Everything that syncs is looked through and told to the computers now, as at a first meeting. */
    suspend fun syncNow() = withContext(disk) { turn.withLock { opened()?.refresh() } }

    /** Keeps things the same with [peer], called [name], until its session ends. [inbox] brings what it says about them. */
    suspend fun serve(peer: LinkSync.Peer, name: () -> String, inbox: ReceiveChannel<LinkIn>) = withContext(disk) {
        val sync = turn.withLock { opened() }
        if (sync == null) {
            // Not kept waiting for someone to listen.
            for (m in inbox) continue
            return@withContext
        }
        try {
            turn.withLock { sync.join(peer) }
            for (m in inbox) turn.withLock {
                from = name()
                sync.hear(peer, m)
            }
        } finally {
            sync.leave(peer)
        }
    }

    /** These kinds are shared with no computer any more: when they changed is of no use to the next one. */
    suspend fun unshared(names: Set<String>) = withContext(disk) {
        turn.withLock { opened()?.forget(names) }
    }

    /** No computer is left: when things changed is of no use to the next one, which starts anew. */
    suspend fun forget() = withContext(disk) {
        turn.withLock {
            sync = null
            store.forgetLedger()
        }
    }

    /** Null while what is kept cannot be read: nothing syncs then, rather than all from the start. */
    private suspend fun opened(): LinkSync? {
        sync?.let { return it }
        var ledger: LinkLedger? = null
        readUntilKnown { store.ledger().also { ledger = it } != null }
        val l = ledger ?: return null
        return LinkSync(l, kinds, System::currentTimeMillis) { changed ->
            if (changed.any { it !in secret }) store.save(l, secret)
            if (changed.any { it in secret }) store.saveSecret(l, secret)
        }.also { sync = it }
    }

    private companion object {
        /** How long a change rests before it is looked at. */
        const val REST_MS = 1_500L
    }
}
