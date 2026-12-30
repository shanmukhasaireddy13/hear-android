package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts a release off ([close]) while something still needs what it lets go of. Everything here
 * runs on the main thread.
 */
internal class ReleaseHold(private val close: () -> Unit, private val limitMs: Long = LIMIT_MS) {
    private var holders = 0
    private var wanted = false

    /** Closes now, or once the last hold ends. */
    fun release() {
        if (holders > 0) wanted = true else close()
    }

    /** It is in use again: a release that was put off is not wanted any more. */
    fun keep() {
        wanted = false
    }

    /**
     * Runs [block] holding the release off. The hold ends with the block, and after [limitMs] at
     * the latest (the block goes on), so a load that is stuck can't keep it for good.
     */
    suspend fun <T> holding(block: suspend () -> T): T = coroutineScope {
        var held = true
        holders++
        fun end() {
            if (!held) return
            held = false
            holders--
            if (holders == 0 && wanted) {
                wanted = false
                close()
            }
        }
        val limit = launch {
            delay(limitMs)
            end()
        }
        try {
            block()
        } finally {
            limit.cancel()
            end()
        }
    }

    companion object {
        const val LIMIT_MS = 120_000L
    }
}
