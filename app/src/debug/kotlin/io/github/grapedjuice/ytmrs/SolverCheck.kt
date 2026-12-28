package io.github.grapedjuice.ytmrs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.grapedjuice.ytmrs.innertube.PlayerApi
import io.github.grapedjuice.ytmrs.innertube.PlayerClient
import io.github.grapedjuice.ytmrs.innertube.StreamUrl
import io.github.grapedjuice.ytmrs.innertube.Want
import io.github.grapedjuice.ytmrs.innertube.await
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Request

/**
 * Debug builds only: checks that QuickJS loads and solves the current player script's
 * challenges, without an account. It asks YouTube Music's web player for a song signed out
 * (its URLs carry a signature and an `n` value), solves both with the app's solver, and reads
 * the first KiB of the stream. The result is one log line (tag `YtmSolverCheck`, no URL in it):
 *
 * ```
 * adb shell am broadcast -a io.github.grapedjuice.ytmrs.SOLVER_CHECK -p app.aerimusic.android [--es videoId <id>]
 * adb logcat -s YtmSolverCheck YtmSolver
 * ```
 */
class SolverCheck : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val videoId = intent.getStringExtra("videoId") ?: "JhulBGMA7G4"
        val services = YtmServices.get(context)
        scope.launch {
            try {
                Log.i(TAG, "PASS ${check(services, videoId)}")
            } catch (e: Throwable) {
                Log.e(TAG, "FAIL $videoId", e)
            }
        }
    }

    private suspend fun check(services: YtmServices, videoId: String): String {
        val t0 = System.nanoTime()
        val script = services.scripts.current()
        val t1 = System.nanoTime()
        val client = PlayerClient.WEB_REMIX
        val resp = services.resolver.players.player(videoId, client, services.api.visitorData(), null, script.sts)
        val (format, url) = PlayerApi.pickFormat(resp, Want.Play) { StreamUrl.of(it) } ?: error("no audio format")
        val t2 = System.nanoTime()
        val solved = services.scripts.solve(script, url.n, url.s)
        val t3 = System.nanoTime()
        services.scripts.solve(script, url.n, url.s)
        val t4 = System.nanoTime()
        val stream = PlayerApi.audioStream(resp, format, url.finish(solved), client.ua)
        val req = Request.Builder().url(stream.url + "&range=0-1023").header("User-Agent", stream.userAgent).build()
        val (code, bytes) = services.http.newCall(req).await(20_000).use { it.code to it.body.bytes().size }
        check(code == 200 || code == 206) { "the solved stream answered HTTP $code" }
        check(bytes == 1024) { "the solved stream gave $bytes bytes" }
        fun ms(a: Long, b: Long) = (b - a) / 1_000_000
        return "$videoId player=${script.id} sts=${script.sts} itag=${stream.itag} signature=${url.s != null} n=${url.n != null} " +
            "http=$code bytes=$bytes prepare=${ms(t0, t1)}ms solve=${ms(t2, t3)}ms again=${ms(t3, t4)}ms"
    }

    private companion object {
        const val TAG = "YtmSolverCheck"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
