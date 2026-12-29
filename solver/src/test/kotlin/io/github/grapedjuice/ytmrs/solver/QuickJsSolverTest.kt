package io.github.grapedjuice.ytmrs.solver

import io.github.grapedjuice.ytmrs.innertube.Solved
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuickJsSolverTest {
    /** A runtime without JavaScript: preprocessing waits for [gate], a solve answers its own expression. */
    private class FakeHost : SolverHost {
        override val dir: File = Files.createTempDirectory("ejs").toFile()
        override val build = "1"
        var gate = CountDownLatch(0)
        val preparing = CountDownLatch(2)
        /** Preprocessing stopped waiting for [gate] by itself. */
        @Volatile var gaveUp = false

        override fun asset(name: String) = ""

        override fun engine(memory: Long, stack: Long): Js = object : Js {
            override fun eval(source: String, timeoutMs: Long): String {
                if ("output_preprocessed" !in source) return source
                preparing.countDown()
                // Gives up in the end, so that a solver that waits for this fails rather than hangs.
                if (!gate.await(30, TimeUnit.SECONDS)) gaveUp = true
                return """{"preprocessed_player":"player"}"""
            }

            override fun compile(source: String, timeoutMs: Long) = source.toByteArray()
            override fun run(code: ByteArray, timeoutMs: Long) {}
            override val memoryUsed = 0L
            override fun close() {}
        }
    }

    private val host = FakeHost()
    private val solver = QuickJsSolver(host)

    @AfterTest
    fun clean() {
        host.dir.deleteRecursively()
    }

    private fun solved(input: String) = Solved("""_r.n("$input")""", null)

    @Test
    fun thePlayerBeforeSolvesWhileTheNewOneIsPreparedAndAfter() = runBlocking {
        solver.prepare("aaaaaaaa", "source", 1)
        host.gate = CountDownLatch(1)
        val next = async(Dispatchers.Default) { solver.prepare("bbbbbbbb", "source", 2) }
        assertTrue(host.preparing.await(30, TimeUnit.SECONDS))

        assertEquals(solved("during"), solver.solve("aaaaaaaa", "during", null))
        assertTrue(!next.isCompleted)

        host.gate.countDown()
        next.await()
        // Nothing waited for the preparing to give up: the solve above didn't queue behind it.
        assertFalse(host.gaveUp)
        // The new one first, so the old one is loaded from its files again.
        assertEquals(solved("new"), solver.solve("bbbbbbbb", "new", null))
        assertEquals(solved("after"), solver.solve("aaaaaaaa", "after", null))
    }

    @Test
    fun onlyThePlayerBeforeTheNewestIsKept() = runBlocking {
        solver.prepare("aaaaaaaa", "source", 1)
        solver.prepare("bbbbbbbb", "source", 2)
        solver.prepare("cccccccc", "source", 3)

        assertNull(solver.prepared("aaaaaaaa"))
        assertEquals(2, solver.prepared("bbbbbbbb"))
        assertEquals(3, solver.prepared("cccccccc"))
    }
}
