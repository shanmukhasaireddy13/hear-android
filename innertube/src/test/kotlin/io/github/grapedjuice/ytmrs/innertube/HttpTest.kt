package io.github.grapedjuice.ytmrs.innertube

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HttpTest {
    /** An answer that never ends. */
    private class Endless : Source {
        var given = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            val n = minOf(byteCount, 8192L)
            sink.write(ByteArray(n.toInt()) { 'a'.code.toByte() })
            given += n
            return n
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }

    @Test
    fun anAnswerWithoutAnEndIsCutOff() {
        val endless = Endless()
        assertFailsWith<IOException> { endless.buffer().asResponseBody().wholeText() }
        assertTrue(endless.given <= LARGEST_ANSWER + 64 * 1024, "${endless.given}")
    }

    @Test
    fun aLargeAnswerIsReadWhole() {
        val script = "a\u00e9".repeat(2 * 1024 * 1024)
        assertEquals(script, script.toResponseBody("text/javascript; charset=utf-8".toMediaType()).wholeText())
        assertEquals("", "".toResponseBody().wholeText())
    }
}
