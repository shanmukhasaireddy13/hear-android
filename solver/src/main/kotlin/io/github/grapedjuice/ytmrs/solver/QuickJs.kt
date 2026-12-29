package io.github.grapedjuice.ytmrs.solver

import java.io.IOException

/** What [QuickJsSolver] asks of a JavaScript runtime: [JsEngine], or a stand-in in tests. */
internal interface Js : AutoCloseable {
    fun eval(source: String, timeoutMs: Long): String
    fun compile(source: String, timeoutMs: Long): ByteArray
    fun run(code: ByteArray, timeoutMs: Long)
    val memoryUsed: Long
}

/**
 * One QuickJS runtime with its context (`libqjs.so`, built from src/main/cpp). Not
 * thread-safe: use it from one thread, and [close] it when done, or its memory stays taken.
 * Every call stops with an error after its time limit; the runtime never takes more than
 * [memory] bytes, nor more than [stack] bytes of the thread's stack.
 */
internal class JsEngine(memory: Long, stack: Long) : Js {
    private var handle: Long = QuickJs.nativeNew(memory, stack)

    /** Runs [source] as a script and returns its value as a string. */
    override fun eval(source: String, timeoutMs: Long): String = js { String(QuickJs.nativeEval(live(), terminated(source), timeoutMs), Charsets.UTF_8) }

    /** [source] compiled to bytecode, without its text or debug information, for [run]. */
    override fun compile(source: String, timeoutMs: Long): ByteArray = js { QuickJs.nativeCompile(live(), terminated(source), timeoutMs) }

    /** Runs bytecode from [compile]. */
    override fun run(code: ByteArray, timeoutMs: Long) = js { QuickJs.nativeRun(live(), code, timeoutMs) }

    /** Bytes the runtime holds now. */
    override val memoryUsed: Long get() = QuickJs.nativeMemory(live())

    override fun close() {
        if (handle != 0L) QuickJs.nativeFree(handle)
        handle = 0
    }

    private fun live(): Long = handle.also { check(it != 0L) { "the JavaScript engine was closed" } }

    /** JavaScript errors (thrown by the bridge as IllegalStateException) as IOExceptions. */
    private inline fun <T> js(block: () -> T): T = try {
        block()
    } catch (e: IllegalStateException) {
        throw IOException(e.message, e)
    }

    /** UTF-8 with the NUL byte QuickJS's parser stops at. */
    private fun terminated(source: String): ByteArray {
        val bytes = source.toByteArray(Charsets.UTF_8)
        return bytes.copyOf(bytes.size + 1)
    }
}

/** The JNI functions in qjs_jni.c. */
internal object QuickJs {
    init {
        System.loadLibrary("qjs")
    }

    @JvmStatic external fun nativeNew(memory: Long, stack: Long): Long
    @JvmStatic external fun nativeFree(handle: Long)
    @JvmStatic external fun nativeEval(handle: Long, source: ByteArray, timeoutMs: Long): ByteArray
    @JvmStatic external fun nativeCompile(handle: Long, source: ByteArray, timeoutMs: Long): ByteArray
    @JvmStatic external fun nativeRun(handle: Long, code: ByteArray, timeoutMs: Long)
    @JvmStatic external fun nativeMemory(handle: Long): Long
}
