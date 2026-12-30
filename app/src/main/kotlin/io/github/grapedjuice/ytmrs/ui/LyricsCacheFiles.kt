package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.KeptLyrics
import io.github.grapedjuice.ytmrs.innertube.Lyrics
import io.github.grapedjuice.ytmrs.innertube.LyricsCache
import io.github.grapedjuice.ytmrs.innertube.LyricsSet
import io.github.grapedjuice.ytmrs.innertube.MemoryLyricsCache
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Fetched lyrics kept as small files in the app's cache folder, one per song, so a replay or a
 * restart asks nobody again: for as long as [KeptLyrics] says, "no lyrics" too. The least
 * recently used go when the folder passes [maxBytes]. A file that cannot be read is a miss.
 * Read and written only off the main thread (the lyrics client calls it from inside its fetch).
 */
class DiskLyricsCache(
    dir: () -> File,
    private val maxBytes: Long = 20L * 1024 * 1024,
    /** Which of a song's lyrics are on screen: what an older version kept is still good only for some. */
    private val shown: (String, LyricsSet) -> Lyrics? = { _, set -> set.best },
    /** Now, in unix seconds. */
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) : LyricsCache {
    private val folder by lazy { dir().also { it.mkdirs() } }
    private val memory = MemoryLyricsCache(16)

    // The first write looks over what earlier runs left.
    private var writes = 0

    private fun file(videoId: String): File? = LyricsFiles.file(folder, videoId)

    private fun read(f: File): KeptLyrics? = LyricsFiles.read(f)

    @Synchronized
    override fun get(videoId: String): LyricsSet? {
        memory.get(videoId)?.let { return it }
        val f = file(videoId)?.takeIf { it.isFile } ?: return null
        val kept = read(f)?.takeIf { it.videoId == videoId && it.young(now()) }
        if (kept == null) {
            f.delete()
            return null
        }
        // An older version's stay for [older] until new ones take their place.
        if (!kept.good(now(), shown)) return null
        // When it was last used, which is what the trimming goes by.
        f.setLastModified(now() * 1000)
        remember(videoId, kept.set)
        return kept.set
    }

    /**
     * The lyrics kept for a song [get] has nothing for, to show until its sources have answered
     * (offline they don't); null when there are none.
     */
    @Synchronized
    fun older(videoId: String): LyricsSet? {
        val f = file(videoId)?.takeIf { it.isFile } ?: return null
        val set = read(f)?.takeIf { it.videoId == videoId && it.young(now()) }?.set?.takeIf { it.best != null } ?: return null
        f.setLastModified(now() * 1000)
        return set
    }

    @Synchronized
    override fun put(videoId: String, set: LyricsSet) {
        remember(videoId, set)
        write(videoId, set)
    }

    /** For [older], unless what is kept has as much. */
    @Synchronized
    override fun putPart(videoId: String, set: LyricsSet) {
        if (set.best == null) return
        val old = older(videoId)
        if (old == null || old.incomplete && old.sources.size < set.sources.size) write(videoId, set)
    }

    private fun write(videoId: String, set: LyricsSet) {
        val f = file(videoId) ?: return
        // A full disk only costs the cache.
        LyricsFiles.write(f, KeptLyrics(videoId, now(), set, KeptLyrics.VERSION))
        f.setLastModified(now() * 1000)
        if (writes++ % TRIM_EVERY == 0) trim()
    }

    // "No lyrics" is only kept on disk, where it goes stale in days.
    private fun remember(videoId: String, set: LyricsSet) {
        if (set.sources.isNotEmpty()) memory.put(videoId, set)
    }

    /** Lets go of what is too old or cannot be read, then of the least recently used past [maxBytes]. */
    private fun trim() {
        val (good, gone) = folder.listFiles().orEmpty().partition { it.name.endsWith(LyricsFiles.SUFFIX) && read(it)?.young(now()) == true }
        gone.forEach { it.delete() }
        var left = good.sumOf { it.length() }
        for (f in good.sortedBy { it.lastModified() }) {
            if (left <= maxBytes) break
            left -= f.length()
            f.delete()
        }
    }

    /** What the saved lyrics take on disk, in bytes. Reads the disk. */
    fun bytes(): Long = folder.listFiles()?.sumOf { it.length() } ?: 0L

    /** Forgets every saved lyric. Writes the disk. */
    @Synchronized
    fun clear() {
        memory.clear()
        folder.listFiles()?.forEach { it.delete() }
    }

    private companion object {
        const val TRIM_EVERY = 25
    }
}

/**
 * Lyrics picked by hand, or read from a file, for a song: kept with the app's own files, not the
 * cache, until they are taken off again. Read and written only off the main thread.
 */
class OwnLyrics(dir: () -> File, private val now: () -> Long = { System.currentTimeMillis() / 1000 }) {
    private val folder by lazy { dir().also { it.mkdirs() } }

    fun get(videoId: String): LyricsSet? =
        LyricsFiles.file(folder, videoId)?.takeIf { it.isFile }?.let { LyricsFiles.read(it) }?.set?.takeIf { it.best != null }

    /** False when they could not be written (a full disk). */
    fun put(videoId: String, set: LyricsSet): Boolean {
        val f = LyricsFiles.file(folder, videoId) ?: return false
        return LyricsFiles.write(f, KeptLyrics(videoId, now(), set, KeptLyrics.VERSION))
    }

    fun remove(videoId: String) {
        LyricsFiles.file(folder, videoId)?.delete()
    }
}

/** A song's lyrics as a small file named after it. */
private object LyricsFiles {
    const val SUFFIX = ".json.gz"

    /** A video id is letters, digits, `-` and `_`: anything else never names a file. */
    fun file(folder: File, videoId: String): File? =
        if (videoId.length in 1..32 && videoId.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }) File(folder, videoId + SUFFIX) else null

    fun read(f: File): KeptLyrics? = runCatching {
        InnerTube.json.decodeFromString(KeptLyrics.serializer(), f.inputStream().use { GZIPInputStream(it).readBytes().decodeToString() })
    }.getOrNull()

    /** Written whole, then moved into place. */
    fun write(f: File, kept: KeptLyrics): Boolean {
        val part = File(f.parentFile, "${kept.videoId}.part")
        return try {
            GZIPOutputStream(part.outputStream()).use { it.write(InnerTube.json.encodeToString(KeptLyrics.serializer(), kept).encodeToByteArray()) }
            Files.move(part.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: java.io.IOException) {
            part.delete()
            false
        }
    }
}
