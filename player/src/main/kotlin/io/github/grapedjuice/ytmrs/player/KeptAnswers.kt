package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async

/**
 * Keeps the last [most] answers for a while, by what was asked. The car asks for the same list
 * again and again: page by page, and once more to play a song from it. Something wanted twice at
 * the same time is asked for once. An answer that failed is not kept.
 */
internal class KeptAnswers<T>(private val scope: CoroutineScope, private val most: Int, private val now: () -> Long) {
    private class Kept<T>(val at: Long, val answer: Deferred<T>)

    /** Least recently wanted first. */
    private val kept = LinkedHashMap<String, Kept<T>>(16, 0.75f, true)

    /** The answer to [key], from [ask] unless there is one no older than [forMs] that is worth keeping ([keep]). */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun get(key: String, forMs: Long, keep: (T) -> Boolean = { true }, ask: suspend () -> T): T {
        val answer = synchronized(kept) {
            val old = kept[key]?.takeIf { now() - it.at < forMs && !it.answer.isCancelled && (!it.answer.isCompleted || keep(it.answer.getCompleted())) }
            old?.answer ?: scope.async { ask() }.also { fresh ->
                kept[key] = Kept(now(), fresh)
                while (kept.size > most) kept.remove(kept.keys.first())
            }
        }
        return answer.await()
    }

    /** Forgets the answer to [key], or every one. */
    fun forget(key: String? = null) = synchronized(kept) {
        if (key == null) kept.clear() else kept.remove(key)
        Unit
    }
}
