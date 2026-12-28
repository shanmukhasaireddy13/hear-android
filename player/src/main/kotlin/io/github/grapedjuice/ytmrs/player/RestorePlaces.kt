package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.long
import java.io.File
import java.io.IOException

/** Where a backup is put together and taken apart, in the folder [root]. [fill] makes a file of so many bytes. */
internal class RestorePlaces(private val root: File, private val fill: (File, Long) -> Unit = ::zeros) {
    val made = File(root, "made")
    val next = File(root, "next")
    val undo = File(root, "undo")

    /** There while something is ready to be put in place: what, and how often that was tried. */
    val go = File(root, "go")

    /** Room held for what is ready, let go of as it is put in place. */
    private val held = File(root, "held")

    fun fresh(dir: File): File {
        dir.deleteRecursively()
        if (!dir.mkdirs()) throw IOException("no room")
        return dir
    }

    /** When the copy to go back to was made, null when there is none. */
    fun undone(): Long? = File(undo, BackupParts.INFO).takeIf { it.isFile }?.let { TrackJson.read(it.readText())["made"].long }

    /**
     * Has [what] put in place at the next start. Files only move then, but settings are written
     * anew, so the room for them is held from now on: it can't run out half way. Throws an
     * [IOException] when there is none, and then nothing is ready.
     */
    fun ready(what: String) {
        try {
            fill(held, SPARE + PER_BYTE * (settings(next) + settings(undo)))
            note(what)
        } catch (e: IOException) {
            held.delete()
            throw e
        }
    }

    /** Lets go of the room held. */
    fun release() {
        held.delete()
    }

    /** Writes [what] in [go], all of it or nothing. */
    fun note(what: String) {
        val new = File(root, "go.new")
        try {
            new.writeText(what)
            if (new.renameTo(go)) return
            go.delete()
            if (!new.renameTo(go)) throw IOException("rename")
        } catch (e: IOException) {
            new.delete()
            throw e
        }
    }

    private fun settings(dir: File): Long = File(dir, BackupParts.SETTINGS).listFiles().orEmpty().sumOf { it.length() }

    private companion object {
        /** For the rest there is to write: the sign-ins, and the folders themselves. */
        const val SPARE = 256 * 1024L

        /** What a byte of settings may come to in Android's own files, which spell out quotes. */
        const val PER_BYTE = 4L
    }
}

private fun zeros(to: File, bytes: Long) = to.outputStream().use { out ->
    val some = ByteArray(1 shl 16)
    var left = bytes
    while (left > 0) {
        val n = minOf(left, some.size.toLong()).toInt()
        out.write(some, 0, n)
        left -= n
    }
    // The phone may only find out now that there is no room.
    out.fd.sync()
}
