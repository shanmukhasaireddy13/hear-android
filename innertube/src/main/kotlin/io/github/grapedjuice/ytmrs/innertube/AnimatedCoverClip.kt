package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okio.BufferedSource
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Reads the playlists of a clip and the start of its files. Pure functions. */
internal object CoverPlaylist {
    /** One rendition in a master playlist; [side] is its shorter side in px. */
    data class Rendition(val uri: String, val side: Int, val bandwidth: Long, val h264: Boolean)

    /** Where a media playlist's init segment is, and its media files in order. */
    data class Media(val init: String, val files: List<String>)

    /** `KEY=value` (or `KEY="value"`) from an attribute list. */
    fun attr(line: String, key: String): String? {
        var from = 0
        while (true) {
            val at = line.indexOf(key, from)
            if (at < 0) return null
            from = at + key.length
            // Not the end of a longer key: "AVERAGE-BANDWIDTH" isn't "BANDWIDTH".
            if ((at == 0 || line[at - 1] == ',' || line[at - 1] == ':') && line.startsWith("=", from)) {
                val value = line.substring(from + 1)
                return if (value.startsWith('"')) value.drop(1).substringBefore('"') else value.substringBefore(',')
            }
        }
    }

    fun renditions(master: String): List<Rendition> {
        val out = ArrayList<Rendition>()
        val lines = master.lines().map { it.trim() }.iterator()
        while (lines.hasNext()) {
            val line = lines.next()
            if (!line.startsWith(STREAM)) continue
            val info = line.removePrefix(STREAM)
            var uri: String? = null
            while (uri == null && lines.hasNext()) uri = lines.next().takeIf(::isUri)
            if (uri == null) break
            out += Rendition(uri, side(attr(info, "RESOLUTION")), attr(info, "BANDWIDTH")?.toLongOrNull() ?: 0L, attr(info, "CODECS")?.contains("avc1") ?: true)
        }
        return out
    }

    private fun side(resolution: String?): Int {
        if (resolution == null) return 0
        val w = resolution.substringBefore('x', "").toIntOrNull() ?: return 0
        val h = resolution.substringAfter('x', "").toIntOrNull() ?: return 0
        return minOf(w, h)
    }

    private fun isUri(line: String): Boolean = line.isNotEmpty() && !line.startsWith('#')

    /**
     * The H.264 rendition for a cover [side] px across: the smallest at least that big, else the
     * biggest, at the best quality that size comes in. Decoding costs mostly by size, and the
     * cover shows no more.
     */
    fun pick(all: List<Rendition>, side: Int): Rendition? {
        val avc = all.filter { it.h264 }
        return avc.filter { it.side >= side }.minWithOrNull(compareBy<Rendition> { it.side }.thenByDescending { it.bandwidth })
            ?: avc.maxWithOrNull(compareBy<Rendition> { it.side }.thenBy { it.bandwidth })
    }

    /**
     * A media playlist's init segment and media files; null when it is not fragmented MP4. Apple's
     * give every segment as a byte range of one file: each file is listed once, whole, which holds
     * those segments in order.
     */
    fun media(playlist: String): Media? {
        val lines = playlist.lines().map { it.trim() }
        val init = lines.firstOrNull { it.startsWith(MAP) }?.let { attr(it.removePrefix(MAP), "URI") } ?: return null
        val files = lines.filter(::isUri).distinct()
        return if (files.isEmpty()) null else Media(init, files)
    }

    /**
     * Copies an MP4 up to the end of its `moov`, the part a decoder sets up from, or all of it when
     * it has none. [copy] moves that many bytes on from [from], fewer only at the end, and says how
     * many. Returns the length of what was copied.
     */
    fun copyHead(from: BufferedSource, copy: (Long) -> Long): Long {
        var total = 0L
        while (from.request(BOX_HEADER)) {
            val box = from.peek()
            val size = box.readInt().toLong() and 0xFFFFFFFFL
            val type = box.readUtf8(4)
            if (size < BOX_HEADER) break
            total += copy(size)
            if (type == "moov") return total
        }
        return total + copy(Long.MAX_VALUE)
    }

    private const val STREAM = "#EXT-X-STREAM-INF:"
    private const val MAP = "#EXT-X-MAP:"
    private const val BOX_HEADER = 8L
}

/** The clips kept in [dir], each a single MP4 a player can loop. The folder may be emptied at any time. */
internal class CoverClips(
    private val http: OkHttpClient,
    private val dir: File,
    private val now: () -> Long,
    /** How much the folder may hold. */
    private val folderBytes: Long,
    /** How long one clip may be. */
    private val clipBytes: Long,
) {
    /** One load of a clip at a time: the next one finds it finished. */
    private val loading = ConcurrentHashMap<String, Mutex>()

    /** Held while files are taken, put in place or removed, so none goes just as it is handed out. */
    private val folder = Mutex()

    /** The names of the files being written. */
    private val writing: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** The clip at [url] in the rendition for [side] px if it is here, without asking for anything. */
    suspend fun kept(url: String, side: Int): File? = withContext(Dispatchers.IO) { here(File(dir, name(url, side))) }

    /** The clip at [url] (an HLS playlist) in the rendition for [side] px; null when it did not load. */
    suspend fun load(url: String, side: Int): File? = withContext(Dispatchers.IO) {
        val file = File(dir, name(url, side))
        loading.getOrPut(file.name) { Mutex() }.withLock {
            try {
                here(file) ?: fetch(file, url, side)
            } catch (_: IOException) {
                // Told to stop, not broken.
                ensureActive()
                null
            }
        }
    }

    private suspend fun here(file: File): File? = folder.withLock { if (file.isFile) used(file) else null }

    private suspend fun fetch(file: File, url: String, side: Int): File? {
        var at = url.toHttpUrlOrNull() ?: throw IOException("not an address")
        var playlist = text(at)
        val all = CoverPlaylist.renditions(playlist)
        if (all.isNotEmpty()) {
            val best = CoverPlaylist.pick(all, side) ?: throw IOException("no H.264 rendition")
            at = join(at, best.uri)
            playlist = text(at)
        }
        val media = CoverPlaylist.media(playlist) ?: throw IOException("not fragmented MP4")
        val part = File(dir, "${file.name}.${UUID.randomUUID()}.part")
        writing += part.name
        try {
            dir.mkdirs()
            FileOutputStream(part).use {
                write(media, at, it)
                // A clip that is here is taken to be whole, also after a power cut.
                it.fd.sync()
            }
            return folder.withLock {
                // Throws when the folder was emptied meanwhile.
                Files.move(part.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                used(file)
            }
        } finally {
            part.delete()
            writing -= part.name
        }
    }

    /** The init segment, then every media file. */
    private suspend fun write(media: CoverPlaylist.Media, base: HttpUrl, out: OutputStream) {
        val holder = media.files.indexOf(media.init)
        // At the start of the first file, the init segment comes along with it.
        val head = if (holder == 0) 0L else copy(join(base, media.init), out, have = 0, headOnly = true)
        var have = head
        for ((i, f) in media.files.withIndex()) {
            // The head of a later file is already at the front.
            have += copy(join(base, f), out, have, skip = if (i == holder) head else 0L)
        }
    }

    /**
     * Copies the file at [url] to [out], where [have] bytes already are: all of it after the first
     * [skip] bytes, or only its head. Returns how many bytes were copied.
     */
    private suspend fun copy(url: HttpUrl, out: OutputStream, have: Long, skip: Long = 0, headOnly: Boolean = false): Long {
        val context = currentCoroutineContext()
        // The bytes as they are: their length counts.
        return http.readAnswer(url, FILE_MS, listOf("Accept-Encoding" to "identity")) { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val length = r.body.contentLength()
            if (!headOnly && have + length - skip > clipBytes) throw IOException("too large for a clip")
            val from = r.body.source()
            from.skip(skip)
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            fun move(count: Long): Long {
                var moved = 0L
                while (moved < count) {
                    context.ensureActive()
                    val n = from.read(buffer, 0, minOf(count - moved, buffer.size.toLong()).toInt())
                    if (n < 0) {
                        if (skip + copied < length) throw IOException("cut off at ${skip + copied} of $length")
                        break
                    }
                    if (have + copied + n > clipBytes) throw IOException("too large for a clip")
                    out.write(buffer, 0, n)
                    moved += n
                    copied += n
                }
                return moved
            }
            if (headOnly) CoverPlaylist.copyHead(from) { move(it) } else move(Long.MAX_VALUE)
            if (skip + copied == 0L) throw IOException("an empty file")
            copied
        }
    }

    private suspend fun text(url: HttpUrl): String = http.readAnswer(url, PLAYLIST_MS) { r ->
        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
        r.body.wholeText()
    }

    private fun join(base: HttpUrl, uri: String): HttpUrl = base.resolve(uri) ?: throw IOException("not an address")

    /**
     * Marks [file] as just used and clears out what is too much beside it. Null when it is gone
     * after all. Only with [folder] held.
     */
    private fun used(file: File): File? {
        val at = now()
        file.setLastModified(at)
        val all = dir.listFiles().orEmpty()
        // Left by an app that was closed halfway.
        for (f in all) if (PART.matches(f.name) && f.name !in writing && at - f.lastModified() > LEFTOVER_MS) f.delete()
        val clips = all.filter { CLIP.matches(it.name) }.map { Triple(it, it.lastModified(), it.length()) }
        var total = clips.sumOf { it.third }
        for ((f, _, size) in clips.sortedBy { it.second }) {
            if (total <= folderBytes) break
            if (f.name != file.name && f.delete()) total -= size
        }
        return file.takeIf { it.isFile }
    }

    companion object {
        private const val PLAYLIST_MS = 20_000L

        /** For a whole file: a large clip takes minutes on slow mobile data. One that stalls ends sooner, by the client's read timeout. */
        private const val FILE_MS = 180_000L
        private const val LEFTOVER_MS = 3_600_000L

        // Nothing else in the folder is touched.
        private val CLIP = Regex("""cover-[0-9a-f]{32}\.mp4""")
        private val PART = Regex("""cover-[0-9a-f]{32}\.mp4\.[0-9a-f-]{36}\.part""")

        /** The file the clip at [url] for [side] px is kept in. */
        fun name(url: String, side: Int): String {
            val hash = MessageDigest.getInstance("SHA-256").digest("$side $url".toByteArray())
            return "cover-${hash.take(16).joinToString("") { "%02x".format(it) }}.mp4"
        }
    }
}
