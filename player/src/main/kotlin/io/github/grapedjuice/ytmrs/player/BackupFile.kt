package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.double
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// A backup is one zip file. backup.json comes first and names everything else in it, so that a
// file cut short is told from a whole one; each entry also has the zip's own checksum. On the
// phone it is put together, and taken apart, in a folder with the same names in it.

/** Why a backup could not be made or read; the app has the words. */
enum class BackupProblem {
    /** Not a backup of this app's. */
    NotABackup,

    /** Made by a newer version of the app, in a way this one can't read. */
    Newer,

    /** A backup, but part of it is missing or broken. */
    Damaged,

    /** Far larger than any backup is. */
    TooBig,

    /** The file, or the folder it goes in, can't be reached or written to. */
    Unreachable,

    /** The sign-ins saved on this phone could not be read just now. */
    SignIns,
}

class BackupError(val problem: BackupProblem, cause: Throwable? = null) : IOException(problem.name, cause)

/** What is in a backup, for the question before it is restored. */
data class BackupInfo(
    /** When it was made. */
    val madeMs: Long,
    /** The app's version then. */
    val version: String,
    /** The account and the other sign-ins are in it. */
    val signIns: Boolean,
    val plays: Int,
    val liked: Int,
    val playlists: Int,
    /** The sources whose address was left out of it and is not on this phone either, by name. */
    val withoutAddress: List<String> = emptyList(),
    /** The hosts of the sources it adds, those this phone doesn't have. */
    val addsSources: List<String> = emptyList(),
)

/** The names of a backup's parts, and which of the app's things are in one. */
internal object BackupParts {
    const val FORMAT = 1
    const val INFO = "backup.json"

    /** One for each of the app's settings files. */
    const val SETTINGS = "settings/"

    /** The user's own lyrics, a file for each song: as they are in the app's folder. */
    const val LYRICS = "lyrics"
    const val LIKES = "likes.json"
    const val PLAYLISTS = "playlists.json"
    const val RECENT = "history.json"
    const val COUNTS = "play_counts.json"
    const val PLAYS = ListenLog.FILE
    const val SOUNDS = "song_sounds.json"
    const val RESUME = "resume_points.json"
    const val RECOGNIZED = "recognized.json"

    /** The audio sources, without the addresses that may hold a secret. */
    const val SOURCES = "sources.json"

    /** The sources that wait for their address since a restore. In a backup they are among the [SOURCES]; only a copy to go back to has the file. */
    const val WAITING = "sources_waiting.json"

    /** The sign-ins and the sources with their whole addresses: only when asked for. */
    const val SIGN_INS = "sign-ins.json"

    /** The files taken from the app's folder as they are. */
    val FILES = listOf(LIKES, PLAYLISTS, RECENT, COUNTS, PLAYS, SOUNDS, RESUME, RECOGNIZED, WAITING)

    /**
     * The settings files that stay with the phone: what it has downloaded, where its own backups go, which phone it is to a computer,
     * and the speakers around it. "last_cover" is only a cache of the colors to start in. "theme_site" is an older version's,
     * and nothing reads it any more.
     */
    private val STAY = setOf("updates", "backup", "link", "casting", "last_cover", "theme_site")
    private val SETTINGS_NAME = Regex("[a-z][A-Za-z_]{0,40}")
    private val LYRICS_NAME = Regex("[A-Za-z0-9_-]{1,40}\\.json\\.gz")

    /** A setting whose name says that it is a secret. None is kept that way now; this makes sure none ever leaves. */
    private val SECRET_KEY = Regex("token|secret|password|cookie|api_?key", RegexOption.IGNORE_CASE)

    /** Whether the settings file [name] is the app's own (not a library's) and goes in a backup. */
    fun settings(name: String): Boolean = name !in STAY && SETTINGS_NAME.matches(name)

    /** Whether the setting [key] stays with the phone: a secret, or the number that says how new its own settings are. */
    fun secretKey(key: String): Boolean = key == LINK_STAMP || SECRET_KEY.containsMatchIn(key)

    /** Whether [name] (`lyrics/<id>.json.gz`) is a song's added lyrics. */
    fun filed(name: String): Boolean = name.startsWith("$LYRICS/") && LYRICS_NAME.matches(name.removePrefix("$LYRICS/"))

    /** Whether a zip's entry [name] is one of a backup's: nothing else is ever unpacked. */
    fun known(name: String): Boolean = name == INFO || name == SOURCES || name in FILES || filed(name) ||
        (name.startsWith(SETTINGS) && name.endsWith(".json") && settings(name.removePrefix(SETTINGS).removeSuffix(".json")))

    /**
     * The parts that [info], a backup.json, names. One this version doesn't know is left out: it is
     * another version's, or a path made up to reach the app's other files.
     */
    fun named(info: JsonElement?): List<String> = info["parts"].items.mapNotNull { it.str }.filter { it == SIGN_INS || known(it) }
}

/** A settings file's values as JSON and back, each with its kind: a number read as another kind would end the app. */
internal object SettingsJson {
    fun encode(values: Map<String, Any>): JsonObject = JsonObject(
        values.toSortedMap().mapNotNull { (k, v) -> kind(v)?.let { k to it } }.toMap(),
    )

    private fun kind(v: Any): JsonObject? = when (v) {
        is Boolean -> buildJsonObject { put("bool", v) }
        is Int -> buildJsonObject { put("int", v) }
        is Long -> buildJsonObject { put("long", v) }
        is Float -> if (v.isFinite()) buildJsonObject { put("float", v) } else null
        is String -> buildJsonObject { put("text", v) }
        is Set<*> -> buildJsonObject { put("texts", JsonArray(v.filterIsInstance<String>().sorted().map(::JsonPrimitive))) }
        else -> null
    }

    /** Null when it is not a settings file. */
    fun decode(v: JsonElement?): Map<String, Any>? = (v as? JsonObject)?.mapNotNull { (k, o) ->
        val value: Any? = o["bool"].bool ?: o["int"].long?.toInt() ?: o["long"].long ?: o["float"].double?.toFloat()?.takeIf { it.isFinite() } ?: o["text"].str
            ?: (o["texts"] as? JsonArray)?.items?.mapNotNull { it.str }?.toSet()
        value?.let { k to it }
    }?.toMap()
}

/** The zip itself. */
internal object BackupZip {
    /** The most a backup unpacks to; past that it is no backup. */
    private const val MAX_BYTES = 256L * 1024 * 1024
    private const val MAX_PARTS = 100_000

    /** Writes the parts in [from] that its backup.json names, and [signIns] when there are any, to [out]. */
    fun write(from: File, signIns: JsonObject?, out: OutputStream) {
        val info = TrackJson.read(File(from, BackupParts.INFO).readText())
        ZipOutputStream(out.buffered()).use { zip ->
            for (name in listOf(BackupParts.INFO) + info["parts"].items.mapNotNull { it.str }) {
                zip.putNextEntry(ZipEntry(name))
                if (name == BackupParts.SIGN_INS) {
                    zip.write(TrackJson.write(signIns ?: throw BackupError(BackupProblem.SignIns)).toByteArray())
                } else {
                    File(from, name).inputStream().use { it.copyTo(zip) }
                }
                zip.closeEntry()
            }
        }
    }

    /**
     * Unpacks [input] into the empty folder [into] and checks that all of it is there. The
     * sign-ins are not written there but handed back. Throws a [BackupError].
     */
    fun read(input: InputStream, into: File): JsonObject? {
        var signIns: JsonElement? = null
        val found = HashSet<String>()
        try {
            ZipInputStream(input.buffered()).use { zip ->
                var left = MAX_BYTES
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val name = (zip.nextEntry ?: break).name
                    if (found.isEmpty() && name != BackupParts.INFO) throw BackupError(BackupProblem.NotABackup)
                    val target = when {
                        name == BackupParts.SIGN_INS -> ByteArrayOutputStream()
                        BackupParts.known(name) -> File(into, name).also { it.parentFile?.mkdirs() }.outputStream()
                        // Something of another version's: left out, not refused.
                        else -> Nowhere
                    }
                    target.use { out ->
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            left -= n
                            if (left < 0) throw BackupError(BackupProblem.TooBig)
                            out.write(buffer, 0, n)
                        }
                    }
                    if (target is ByteArrayOutputStream) signIns = TrackJson.read(target.toString("UTF-8"))
                    if (target !== Nowhere) found += name
                    if (found.size > MAX_PARTS) throw BackupError(BackupProblem.TooBig)
                }
            }
        } catch (e: BackupError) {
            throw e
        } catch (e: IOException) {
            val broken = e is ZipException || e is EOFException
            throw BackupError(if (!broken) BackupProblem.Unreachable else if (found.isEmpty()) BackupProblem.NotABackup else BackupProblem.Damaged, e)
        } catch (e: IllegalArgumentException) {
            // An entry's name that is not text.
            throw BackupError(if (found.isEmpty()) BackupProblem.NotABackup else BackupProblem.Damaged, e)
        }
        if (found.isEmpty()) throw BackupError(BackupProblem.NotABackup)
        val info = TrackJson.read(File(into, BackupParts.INFO).readText())
        if (info["app"].str != APP) throw BackupError(BackupProblem.NotABackup)
        if ((info["format"].long ?: 0) > BackupParts.FORMAT) throw BackupError(BackupProblem.Newer)
        val parts = BackupParts.named(info)
        if (parts.any { it !in found }) throw BackupError(BackupProblem.Damaged)
        if (BackupParts.SIGN_INS in parts && signIns !is JsonObject) throw BackupError(BackupProblem.Damaged)
        // What its list does not name is not its own.
        for (name in found) if (name != BackupParts.INFO && name !in parts) File(into, name).delete()
        return if (BackupParts.SIGN_INS in parts) signIns as JsonObject else null
    }

    const val APP = "aeri-android"
}

/** Takes what is not wanted. */
private object Nowhere : OutputStream() {
    override fun write(b: Int) = Unit

    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}
