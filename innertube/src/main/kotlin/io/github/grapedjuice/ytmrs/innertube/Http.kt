package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionSpec
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The shared HTTP client's settings: quick to give up connecting, patient while reading. HTTP/2
 * connections are pinged every 10 s, so one that died with the network (Wi-Fi off and on, a
 * switch to mobile data) is noticed in seconds rather than after minutes of timeouts. It speaks
 * https only: plain http is for the user's own sources, which have a client of their own.
 */
fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(5, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(10, TimeUnit.SECONDS)
    .pingInterval(10, TimeUnit.SECONDS)
    // A search asks one host up to nine things at once.
    .dispatcher(Dispatcher().apply { maxRequestsPerHost = 10 })
    .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
    .build()

/**
 * Drops every pooled connection: call when the network changes, since a connection opened on
 * the old network can hang until it times out. Calls in flight on them fail at once and are retried.
 */
fun OkHttpClient.evictConnections() {
    connectionPool.evictAll()
}

/** Runs the call on OkHttp's own threads; cancelling the coroutine cancels the request. */
suspend fun Call.await(timeoutMs: Long? = null): Response {
    if (timeoutMs != null) timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
    return suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, _, _ -> response.close() }
            }

            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }
        })
    }
}

/**
 * Runs [block], which reads this call's answer. Cancelling the coroutine meanwhile cancels the
 * request, which cuts the read short; [await] only reaches as far as the answer's headers.
 */
suspend fun <T> Call.reading(block: () -> T): T = coroutineScope {
    val over = AtomicBoolean()
    val watch = launch(start = CoroutineStart.UNDISPATCHED) {
        suspendCancellableCoroutine<Unit> { it.invokeOnCancellation { if (!over.get()) this@reading.cancel() } }
    }
    try {
        block()
    } catch (e: IOException) {
        // Cut short by the cancel: that, and not a failure of the network.
        ensureActive()
        throw e
    } finally {
        over.set(true)
        watch.cancel()
    }
}

/** The most text an answer may hold: several times the largest there is, as the player's script and pages of long playlists take a few MB. */
const val LARGEST_ANSWER = 16L * 1024 * 1024

/** The whole answer as text. One larger than [LARGEST_ANSWER], unpacked, throws an [IOException] before it fills the memory. */
fun ResponseBody.wholeText(): String {
    if (source().request(LARGEST_ANSWER + 1)) throw IOException("the answer is too large")
    return string()
}

/** Whether this can be sent in a header. OkHttp throws on a line break and all else that isn't plain ASCII. */
fun String.fitsHeader(): Boolean = all { it == '\t' || it in ' '..'~' }

/** Text the build masked ([masked] xor [pad], see app/build.gradle.kts); null when it was given none. */
fun unmaskText(masked: ByteArray, pad: ByteArray): String? {
    if (masked.isEmpty() || masked.size != pad.size) return null
    return String(ByteArray(masked.size) { (masked[it].toInt() xor pad[it].toInt()).toByte() })
}

/** Text between the first [start] and the next [end] after it. */
fun between(s: String, start: String, end: String): String? {
    val i = s.indexOf(start).takeIf { it >= 0 }?.plus(start.length) ?: return null
    val j = s.indexOf(end, i).takeIf { it >= 0 } ?: return null
    return s.substring(i, j)
}
