/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

class CastReadersTest {

    private val song = ByteArray(10_000) { (it * 7 + it / 3).toByte() }

    /** A source over [song] from [from] that gives at most [limit] bytes, and notes it was closed. */
    private inner class Piece(from: Long, limit: Long, private val closed: MutableList<Long>) : CastReader {
        private var at = from.toInt()
        private val stop = minOf(from + limit, song.size.toLong()).toInt()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (at >= stop) return -1
            val count = minOf(length, stop - at)
            System.arraycopy(song, at, buffer, offset, count)
            at += count
            return count
        }

        override fun close() {
            closed += at.toLong()
        }
    }

    private fun readAll(reader: CastReader, step: Int = 777): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(step)
        reader.use {
            while (true) {
                val count = it.read(buffer, 0, buffer.size)
                if (count < 0) break
                out.write(buffer, 0, count)
            }
        }
        return out.toByteArray()
    }

    // ChunkedReader

    @Test
    fun `short sources are joined into the whole range`() {
        val opened = mutableListOf<Long>()
        val closed = mutableListOf<Long>()
        val reader = ChunkedReader(1500, 9000) { from -> opened += from; Piece(from, 2000, closed) }
        assertArrayEquals(song.copyOfRange(1500, 9000), readAll(reader))
        assertEquals(listOf(1500L, 3500L, 5500L, 7500L), opened)
        assertEquals(listOf(3500L, 5500L, 7500L, 9000L), closed)
    }

    @Test
    fun `nothing past the end is asked for`() {
        val asked = mutableListOf<Int>()
        val reader = ChunkedReader(0, 100) { from ->
            object : CastReader {
                val piece = Piece(from, 10_000, mutableListOf())
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    asked += length
                    return piece.read(buffer, offset, length)
                }

                override fun close() = Unit
            }
        }
        assertEquals(100, readAll(reader, step = 64).size)
        assertTrue(asked.toString(), asked.all { it <= 64 } && asked.sum() <= 100)
    }

    @Test
    fun `a source that ends without giving anything is an error, not a loop`() {
        val reader = ChunkedReader(0, 10_000) { from -> Piece(from, if (from < 5000) 5000 else 0, mutableListOf()) }
        val buffer = ByteArray(1000)
        var read = 0
        try {
            while (true) {
                val count = reader.read(buffer, 0, buffer.size)
                if (count < 0) break
                read += count
            }
            fail("Read to the end of a song that stops at 5000")
        } catch (expected: IOException) {
        }
        assertEquals(5000, read)
    }

    @Test
    fun `a source stuck at zero bytes is an error`() {
        val reader = ChunkedReader(0, 100) {
            object : CastReader {
                override fun read(buffer: ByteArray, offset: Int, length: Int) = 0
                override fun close() = Unit
            }
        }
        try {
            reader.read(ByteArray(10), 0, 10)
            fail("Spun on a source that gives nothing")
        } catch (expected: IOException) {
        }
    }

    @Test
    fun `with the end unknown the first end is the end`() {
        val opened = mutableListOf<Long>()
        val reader = ChunkedReader(0, -1) { from -> opened += from; Piece(from, 4000, mutableListOf()) }
        assertEquals(4000, readAll(reader).size)
        assertEquals(listOf(0L), opened)
    }

    @Test
    fun `an empty range opens nothing`() {
        val reader = ChunkedReader(500, 500) { fail("Opened"); error("") }
        assertEquals(-1, reader.read(ByteArray(10), 0, 10))
    }

    @Test
    fun `closing mid-song closes the source it is on`() {
        val closed = mutableListOf<Long>()
        val reader = ChunkedReader(0, 10_000) { from -> Piece(from, 3000, closed) }
        reader.read(ByteArray(100), 0, 100)
        reader.close()
        assertEquals(listOf(100L), closed)
        reader.close()
        assertEquals(1, closed.size)
    }

    // FileCastSong

    @Test
    fun `a file is served from any byte`() {
        val file = File.createTempFile("cast", ".flac").apply { deleteOnExit() }
        file.writeBytes(song)
        val cast = FileCastSong(file, "audio/flac")
        assertEquals(10_000L, cast.length)
        assertArrayEquals(song, readAll(cast.openAt(0)))
        assertArrayEquals(song.copyOfRange(9_990, 10_000), readAll(cast.openAt(9_990)))
        assertEquals(-1, cast.openAt(10_000).use { it.read(ByteArray(10), 0, 10) })
        file.delete()
    }
}
