package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.long
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Every play on this phone, one line of JSON each ([PlayJson]), in `plays.jsonl`: lines are only
 * ever added at the end. The play going on is kept beside it, in `play_open.json`, and becomes a
 * line when it is over; found there on the next use after the app died, it ends as a crash.
 *
 * A line cut short (the phone went off while it was written) is passed over when reading, and
 * the next one starts on a line of its own, so it costs that one play. Kept to [maxBytes]: past
 * them the oldest quarter goes.
 *
 * Two other lines say what is gone, so that a copy on another device does not bring it back:
 * `{"removed_ms":…,"video_id":…}` for a play taken out, and `{"cleared_ms":…}` for everything up
 * to then.
 *
 * Every call reads or writes the disk: call it off the main thread.
 */
class ListenLog(private val dir: () -> File, private val maxBytes: Long = MAX_BYTES, private val now: () -> Long = System::currentTimeMillis) {
    /** The log as read: its plays by when they started, and what was taken out of it. */
    class Contents(val plays: List<Play>, val removed: Set<PlayKey>, val clearedMs: Long?)

    private val file by lazy { File(dir(), FILE) }
    private val openFile by lazy { File(dir(), OPEN) }
    private val open = JsonFile { openFile }
    private var recovered = false

    /** Keeps [p], the play going on, as it is now. */
    @Synchronized
    fun saveOpen(p: Play) {
        recover()
        open.write(PlayJson.encode(p))
    }

    /** [p] is over: it goes in the log. False when it could not be written. */
    @Synchronized
    fun finish(p: Play): Boolean {
        recover()
        val ok = append(PlayJson.encode(p))
        openFile.delete()
        return ok
    }

    /** The play going on is not kept. */
    @Synchronized
    fun dropOpen() {
        recover()
        openFile.delete()
    }

    @Synchronized
    fun read(): Contents {
        recover()
        return try {
            if (file.exists()) file.bufferedReader().useLines(::parse) else parse(emptySequence())
        } catch (_: IOException) {
            parse(emptySequence())
        }
    }

    /** Adds plays from elsewhere (a backup, another device), but those here already and those taken out here. How many were new. */
    @Synchronized
    fun merge(plays: List<Play>): Int {
        val here = read()
        val known = here.plays.mapTo(HashSet()) { it.key }
        val fresh = plays.filter { it.key !in here.removed && it.startedMs > (here.clearedMs ?: Long.MIN_VALUE) && known.add(it.key) }
        if (fresh.isEmpty()) return 0
        return if (append(fresh.map(PlayJson::encode))) fresh.size else 0
    }

    /**
     * Takes the plays [keys] out. Their lines really go (the file is written again without them),
     * leaving only that they were there.
     */
    @Synchronized
    fun remove(keys: Set<PlayKey>) {
        recover()
        if (keys.isEmpty() || !file.exists()) return
        rewrite { out ->
            file.bufferedReader().useLines { lines ->
                for (l in lines) {
                    val v = TrackJson.read(l) ?: continue
                    if (PlayJson.decode(v)?.key !in keys) out(l)
                }
            }
            for (k in keys) {
                out(TrackJson.write(buildJsonObject {
                    put(REMOVED, k.startedMs)
                    put("video_id", k.songId)
                }))
            }
        }
    }

    /** Puts back a play taken out (Undo). */
    @Synchronized
    fun restore(p: Play) {
        recover()
        rewrite { out ->
            if (file.exists()) {
                file.bufferedReader().useLines { lines ->
                    for (l in lines) if (removedKey(TrackJson.read(l) ?: continue) != p.key) out(l)
                }
            }
            out(TrackJson.write(PlayJson.encode(p)))
        }
    }

    /** Forgets every play, the one going on too. */
    @Synchronized
    fun clear() {
        recovered = true
        openFile.delete()
        val any = file.exists()
        file.delete()
        temp().delete()
        if (any) append(buildJsonObject { put(CLEARED, now()) })
    }

    fun bytes(): Long = file.length()

    private fun parse(lines: Sequence<String>): Contents {
        val plays = ArrayList<Play>()
        val removed = HashSet<PlayKey>()
        var cleared: Long? = null
        // A song's plays share one copy of its name, artists and cover.
        val songs = HashMap<String, Track>()
        for (l in lines) {
            val v = TrackJson.read(l) ?: continue
            val p = PlayJson.decode(v)
            if (p != null) {
                val same = songs[p.song.id]
                if (same == p.song) plays += p.copy(song = same) else {
                    songs[p.song.id] = p.song
                    plays += p
                }
                continue
            }
            removedKey(v)?.let { removed += it }
            v[CLEARED].long?.let { cleared = maxOf(cleared ?: it, it) }
        }
        // In order as a rule: a play goes in as it ends. Those merged in later are not.
        val sorted = if (plays.zipWithNext().all { (a, b) -> a.startedMs <= b.startedMs }) plays else plays.sortedBy { it.startedMs }
        return Contents(sorted.distinctBy { it.key }.filter { it.key !in removed }, removed, cleared)
    }

    private fun removedKey(v: JsonElement): PlayKey? {
        val at = v[REMOVED].long ?: return null
        return (v["video_id"] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.let { PlayKey(at, it.content) }
    }

    /** The play the app died in, once per process: it ends there, unless its line was written already. */
    private fun recover() {
        if (recovered) return
        recovered = true
        val p = PlayJson.decode(open.read())
        if (p != null && lastKey() != p.key) append(PlayJson.encode(p.copy(ended = PlayEnd.Crash)))
        openFile.delete()
        temp().delete()
    }

    /** The key of the last play in the file, from its last few lines. */
    private fun lastKey(): PlayKey? {
        val text = try {
            RandomAccessFile(file, "r").use { r ->
                r.seek((r.length() - TAIL).coerceAtLeast(0))
                ByteArray((r.length() - r.filePointer).toInt()).also(r::readFully).decodeToString()
            }
        } catch (_: IOException) {
            return null
        }
        return text.split('\n').asReversed().firstNotNullOfOrNull { l -> TrackJson.read(l)?.let(PlayJson::decode)?.key }
    }

    private fun append(v: JsonElement): Boolean = append(listOf(v))

    /** Adds the lines in one write, on the disk before it returns. */
    private fun append(lines: List<JsonElement>): Boolean = try {
        file.parentFile?.mkdirs()
        RandomAccessFile(file, "rw").use { f ->
            val end = f.length()
            var cut = false
            if (end > 0) {
                f.seek(end - 1)
                cut = f.read() != '\n'.code
            }
            f.seek(end)
            val text = lines.joinToString("", prefix = if (cut) "\n" else "") { TrackJson.write(it) + "\n" }
            f.write(text.encodeToByteArray())
            f.fd.sync()
        }
        trim()
        true
    } catch (_: IOException) {
        // A full disk only costs what was not saved.
        false
    }

    /** Past [maxBytes], keeps the newest three quarters, from the start of a line. */
    private fun trim() {
        val size = file.length()
        if (size <= maxBytes) return
        val from = size - maxBytes * 3 / 4
        val tmp = temp()
        RandomAccessFile(file, "r").use { f ->
            f.seek(from)
            while (true) {
                val b = f.read()
                if (b < 0 || b == '\n'.code) break
            }
            java.io.FileOutputStream(tmp).use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = f.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
                out.fd.sync()
            }
        }
        replace(tmp)
    }

    private fun rewrite(body: ((String) -> Unit) -> Unit) {
        val tmp = temp()
        try {
            java.io.FileOutputStream(tmp).use { s ->
                val w = s.bufferedWriter()
                body { w.write(it); w.write("\n") }
                w.flush()
                s.fd.sync()
            }
            replace(tmp)
        } catch (_: IOException) {
            tmp.delete()
        }
    }

    private fun replace(tmp: File) {
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    private fun temp() = File(dir(), "$FILE.tmp")

    companion object {
        const val FILE = "plays.jsonl"
        const val OPEN = "play_open.json"

        /** About 40,000 plays, two years or more of listening all day. */
        const val MAX_BYTES = 16L * 1024 * 1024
        private const val TAIL = 16 * 1024L
        private const val REMOVED = "removed_ms"
        private const val CLEARED = "cleared_ms"
    }
}
