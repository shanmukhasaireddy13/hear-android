package io.github.grapedjuice.ytmrs.solver

import android.content.Context
import android.util.Log
import io.github.grapedjuice.ytmrs.innertube.ChallengeSolver
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.NotPrepared
import io.github.grapedjuice.ytmrs.innertube.Solved
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Solves stream challenges with the solver scripts the desktop app ships (in the APK's
 * assets), run in an embedded QuickJS on one worker thread of its own.
 *
 * A new player version is preprocessed once (its transforms cut out of the ~2.5 MB script)
 * and kept on disk with its compiled bytecode, as `<id>.js`, `<id>.<build>.qbc` and `<id>.sts`;
 * only the current version is kept. Each file is written whole or not at all, and the
 * bytecode is kept only for the app build that compiled it (an update may change QuickJS). The runtime that solves is made when needed and closed
 * after [IDLE_MS] without work, giving its memory back. Solved values are remembered per
 * player version, so a song's URL refreshes do not run the script again.
 */
class QuickJsSolver(context: Context) : ChallengeSolver {
    private val app = context.applicationContext
    private val assets = app.assets

    // Both read the disk: worked out on the worker, when first needed.
    private val dir by lazy { File(app.cacheDir, "ejs") }
    // When the app was last installed or updated: a new build may bring a new QuickJS.
    private val build by lazy { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime.toString() }

    // A thread with a big stack: the solver's parser recurses deeply on the player script.
    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(null, r, "ytm-solver", THREAD_STACK).apply { isDaemon = true }
    }
    private val worker = executor.asCoroutineDispatcher()

    // Touched only on the worker thread.
    private var loaded: Pair<String, JsEngine>? = null
    private var idle: ScheduledFuture<*>? = null
    private val memo = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > MEMO_SIZE
    }

    override suspend fun prepared(playerId: String): Int? = onWorker {
        val sts = File(dir, "$playerId.sts").takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
        sts?.takeIf { File(dir, "$playerId.js").isFile }
    }

    override suspend fun prepare(playerId: String, source: String, sts: Int) = onWorker {
        val started = System.nanoTime()
        val pre = JsEngine(PREPARE_MEMORY, JS_STACK).use { js ->
            val input = "{\"type\":\"player\",\"player\":${JsonPrimitive(source)},\"output_preprocessed\":true,\"requests\":[]}"
            val script = "${asset(LIB)}\nObject.assign(globalThis, lib);\n${asset(CORE)}\nJSON.stringify(jsc($input))"
            val out = js.eval(script, JS_LIMIT_MS)
            Log.d(TAG, "player $playerId preprocessed in ${(System.nanoTime() - started) / 1_000_000} ms, ${js.memoryUsed / 1024} KiB")
            InnerTube.json.parseToJsonElement(out)["preprocessed_player"].str
                ?: throw IOException("the solver returned no player: ${out.take(200)}")
        }
        // Keep only the current player: each is about 4 MB.
        unload()
        dir.listFiles()?.forEach { it.delete() }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("couldn't make $dir")
        writeWhole(File(dir, "$playerId.js"), pre.toByteArray())
        // The timestamp last: it marks the player as prepared.
        writeWhole(File(dir, "$playerId.sts"), sts.toString().toByteArray())
    }

    override suspend fun solve(playerId: String, n: String?, sig: String?): Solved = onWorker {
        val js = engine(playerId)
        fun run(kind: String, input: String?): String? {
            input ?: return null
            val key = "$playerId|$kind|$input"
            memo[key]?.let { return it }
            return js.eval("_r.$kind(${JsonPrimitive(input)})", JS_LIMIT_MS).also { memo[key] = it }
        }
        Solved(run("n", n), run("sig", sig))
    }

    /** The runtime with [playerId]'s solver loaded: kept from before, from the cached bytecode, or compiled now. */
    private fun engine(playerId: String): JsEngine {
        loaded?.let { (id, js) -> if (id == playerId) return js }
        unload()
        val started = System.nanoTime()
        val js = JsEngine(SOLVE_MEMORY, JS_STACK)
        try {
            val cached = File(dir, "$playerId.$build.qbc")
            val fromCache = cached.isFile && runCatching { js.run(cached.readBytes(), JS_LIMIT_MS) }
                .onFailure { Log.i(TAG, "cached bytecode unusable, compiling again: $it") }.isSuccess
            if (!fromCache) {
                val pre = File(dir, "$playerId.js").takeIf { it.isFile }?.readText()
                    ?: throw NotPrepared(playerId)
                val code = js.compile("var _r = {n: null, sig: null};\n(function (_result) {\n$pre\n})(_r);\n", JS_LIMIT_MS)
                js.run(code, JS_LIMIT_MS)
                // Bytecode another build compiled is never read: drop it.
                dir.listFiles { f -> f.name.endsWith(".qbc") }?.forEach { it.delete() }
                runCatching { writeWhole(cached, code) }
            }
            Log.d(TAG, "player $playerId loaded in ${(System.nanoTime() - started) / 1_000_000} ms (bytecode cached: $fromCache), ${js.memoryUsed / 1024} KiB")
        } catch (e: Throwable) {
            js.close()
            throw e
        }
        loaded = playerId to js
        return js
    }

    private fun unload() {
        loaded?.second?.close()
        loaded = null
    }

    /** Writes [file] through a temporary file renamed into place, so a crash never leaves half of it. */
    private fun writeWhole(file: File, bytes: ByteArray) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("couldn't write $file")
        }
    }

    private fun asset(name: String): String = assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

    /**
     * Runs [block] on the worker, then closes the runtime once nothing more comes for a while.
     * Failures come out as IOExceptions, a missing native library included.
     */
    private suspend fun <T> onWorker(block: () -> T): T = withContext(worker) {
        idle?.cancel(false)
        try {
            block()
        } catch (e: NotPrepared) {
            throw e
        } catch (e: IOException) {
            throw IOException("player script: ${e.message}", e)
        } catch (e: LinkageError) {
            throw IOException("the JavaScript engine isn't available on this device", e)
        } catch (e: RuntimeException) {
            throw IOException("player script: $e", e)
        } finally {
            idle = executor.schedule({ unload() }, IDLE_MS, TimeUnit.MILLISECONDS)
        }
    }

    private companion object {
        const val TAG = "YtmSolver"
        const val LIB = "yt.solver.lib.min.js"
        const val CORE = "yt.solver.core.min.js"

        /** A song's resolve and the next one's, shortly before it plays, come within seconds. */
        const val IDLE_MS = 20_000L

        /** Far longer than preparing a player or a solve takes, even on a slow phone. */
        const val JS_LIMIT_MS = 60_000L

        const val THREAD_STACK = 16L shl 20
        const val JS_STACK = 12L shl 20
        const val PREPARE_MEMORY = 512L shl 20
        const val SOLVE_MEMORY = 128L shl 20
        const val MEMO_SIZE = 256
    }
}
