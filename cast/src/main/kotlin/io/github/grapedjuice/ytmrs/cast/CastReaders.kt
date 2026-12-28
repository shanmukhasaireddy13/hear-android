/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.cast

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/** A file on the phone, served as it is, read from wherever the receiver asks. */
class FileCastSong(private val file: File, override val mimeType: String) : CastSong {
    override val length: Long = file.length()

    override fun openAt(position: Long): CastReader {
        val input = RandomAccessFile(file, "r")
        try {
            input.seek(position)
        } catch (e: IOException) {
            input.close()
            throw e
        }
        return object : CastReader {
            override fun read(buffer: ByteArray, offset: Int, length: Int) = input.read(buffer, offset, length)
            override fun close() = input.close()
        }
    }
}

/** An InputStream as a [CastReader]. Closing the reader closes the stream. */
class StreamCastReader(private val input: InputStream) : CastReader {
    override fun read(buffer: ByteArray, offset: Int, length: Int) = input.read(buffer, offset, length)
    override fun close() = input.close()
}
