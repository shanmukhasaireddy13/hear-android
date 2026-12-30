package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.long
import io.github.grapedjuice.ytmrs.innertube.bool
import io.github.grapedjuice.ytmrs.innertube.scrobble.Credentials
import io.github.grapedjuice.ytmrs.innertube.scrobble.Stored
import io.github.grapedjuice.ytmrs.innertube.sources.UserSource
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.link.SavedAs
import io.github.grapedjuice.ytmrs.player.link.LinkStore
import io.github.grapedjuice.ytmrs.player.sources.SourceList
import io.github.grapedjuice.ytmrs.player.sources.SourcePrivacy
import io.github.grapedjuice.ytmrs.player.sources.WaitingSource
import io.github.grapedjuice.ytmrs.player.sources.takeOut
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.Base64

/** The app's settings files, as a backup reads and writes them. */
internal interface SettingsFiles {
    fun names(): List<String>
    fun read(name: String): Map<String, Any>

    /** Puts [values] in the place of everything in [name]. Throws an [IOException] when it can't. */
    fun write(name: String, values: Map<String, Any>)
}

/** The audio sources in a backup without their private addresses ([SourcePrivacy]). */
internal object BackupSources {
    /** The sources of [list] in their order, with those that wait for their address where they were. */
    fun encode(list: List<UserSource>, waiting: List<WaitingSource> = emptyList()): JsonArray {
        val all = list.mapTo(ArrayList()) { entry(SourcePrivacy.name(it), SourcePrivacy.host(it), it.enabled, it.allowDownloads, SourcePrivacy.quality(it), it.url.takeIf(SourcePrivacy::plain)) }
        for (w in waiting.sortedBy { it.place }) all.add(w.place.coerceIn(0, all.size), entry(w.name, w.host, w.enabled, w.allowDownloads, w.quality, null))
        return JsonArray(all)
    }

    private fun entry(name: String, host: String, enabled: Boolean, allowDownloads: Boolean, quality: String?, url: String?): JsonObject = buildJsonObject {
        put("name", name)
        put("host", host)
        put("enabled", enabled)
        put("allow_downloads", allowDownloads)
        if (quality != null) put("quality", quality)
        if (url != null) put("url", url)
    }

    /** What the sources are after a restore. */
    class Joined(
        val list: List<UserSource>,
        /** The backup's that have no address to be had. */
        val missing: List<WaitingSource>,
        /** All that wait for theirs: [missing], and those that did here before. */
        val waiting: List<WaitingSource>,
    )

    /**
     * The sources [saved] in a backup joined with the ones [here]: the backup's first, each with
     * its settings and its address, or the one it is known by here, then what only this phone has.
     * With the sign-ins come [whole] addresses. [waitingHere] had none before. Where the backup says
     * no quality, the one picked here stays.
     */
    fun join(saved: JsonElement?, whole: List<UserSource>?, here: List<UserSource>, waitingHere: List<WaitingSource>): Joined {
        val known = (whole.orEmpty() + here).distinctBy { it.url }.toMutableList()
        val missing = ArrayList<WaitingSource>()
        val from = saved.items.mapIndexedNotNull { i, v ->
            val w = WaitingSource(v["name"].str ?: return@mapIndexedNotNull null, v["host"].str.orEmpty(), v["enabled"].bool ?: false, v["allow_downloads"].bool ?: false, i, v["quality"].str)
            val url = v["url"].str
            if (url != null) {
                known.takeOut { it.url == url }
                return@mapIndexedNotNull UserSource(url, w.name, w.host, w.enabled, w.allowDownloads, w.quality)
            }
            val s = known.takeOut(w::fits)
            if (s == null) missing += w
            s?.copy(enabled = w.enabled, allowDownloads = w.allowDownloads, quality = w.quality)
        }
        val picked = here.associate { it.url to it.quality }
        val list = ((whole ?: from) + here).distinctBy { it.url }.map { it.copy(quality = it.quality ?: picked[it.url]) }
        // One here may be the same source as one of the backup's, or as one whose address came with it.
        val still = waitingHere.toMutableList()
        for (w in missing) still.takeOut { it == w } ?: still.takeOut { it.name == w.name && it.host == w.host }
        for (s in list) if (here.none { it.url == s.url }) still.takeOut { it.fits(s) }
        return Joined(list, missing, missing + still)
    }
}

/**
 * Gathers what the app keeps into a folder laid out as a backup, and puts such a folder back
 * where the app keeps things. [home] is the app's own folder; [secrets] has the account
 * ([SESSION]) and what [SecretVault] keeps, by name.
 *
 * Every call reads and writes the disk: call it off the main thread, but for [apply], which is
 * quick and runs as the app starts, before anything has been read.
 */
internal class BackupStore(
    private val home: File,
    private val settings: SettingsFiles,
    private val secrets: Credentials,
    private val version: String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /**
     * Copies everything into the empty folder [into], with a backup.json that says what is there.
     * Hands back the sign-ins when they are asked for: they are never written to the folder. With
     * [whole] it is a copy to go back to, which also says what was not there.
     */
    fun collect(into: File, signIns: Boolean, whole: Boolean = false): JsonObject? {
        val parts = ArrayList<String>()
        fun json(name: String, v: JsonElement) {
            File(into, name).also { it.parentFile?.mkdirs() }.writeText(TrackJson.write(v))
            parts += name
        }
        for (name in settings.names()) {
            if (!BackupParts.settings(name)) continue
            val values = settings.read(name).filterKeys { whole || !BackupParts.secretKey(it) }
            if (whole || values.isNotEmpty()) json("${BackupParts.SETTINGS}$name.json", SettingsJson.encode(values))
        }
        val kept = BackupParts.FILES + filed()
        for (name in kept) {
            val f = File(home, name)
            if (!f.isFile || (name == BackupParts.WAITING && !whole)) continue
            // It makes the folder a file goes in.
            f.copyTo(File(into, name), overwrite = true)
            parts += name
        }
        val sources = secret(SOURCES)?.let { UserSource.read(it) }.orEmpty()
        val waiting = waitingHere()
        if (sources.isNotEmpty() || waiting.isNotEmpty()) json(BackupParts.SOURCES, BackupSources.encode(sources, waiting))
        val given = if (signIns) encode(SECRETS.mapNotNull { n -> secret(n)?.let { n to it } }.toMap()) else null
        if (!given.isNullOrEmpty()) parts += BackupParts.SIGN_INS
        json(
            BackupParts.INFO,
            buildJsonObject {
                put("app", BackupZip.APP)
                put("format", BackupParts.FORMAT)
                put("version", version)
                put("made", now())
                put("whole", whole)
                put("parts", JsonArray(parts.map(::JsonPrimitive)))
            },
        )
        return given?.takeIf { it.isNotEmpty() }
    }

    /** The added lyrics, by their places in the app's folder. */
    private fun filed(): List<String> = File(home, BackupParts.LYRICS).list().orEmpty().sorted().map { "${BackupParts.LYRICS}/$it" }.filter(BackupParts::filed)

    /** The secret [name], null when there is none. */
    private fun secret(name: String): ByteArray? = when (val s = secrets.get(name)) {
        Stored.None -> null
        Stored.Unreadable -> throw BackupError(BackupProblem.SignIns)
        is Stored.Found -> s.value
    }

    /** Reads every part of the backup unpacked in [from], so nothing broken is ever put in place: what is in it, or a [BackupError]. */
    fun check(from: File, signIns: JsonObject?): BackupInfo {
        val info = TrackJson.read(File(from, BackupParts.INFO).readText())
        var plays = 0
        var liked = 0
        var playlists = 0
        for (name in BackupParts.named(info)) {
            if (name == BackupParts.SIGN_INS || BackupParts.filed(name)) continue
            if (name == BackupParts.PLAYS) {
                val log = ListenLog({ from }).read()
                if (log.plays.isEmpty() && log.removed.isEmpty() && log.clearedMs == null && File(from, name).length() > 0) throw BackupError(BackupProblem.Damaged)
                plays = log.plays.size
                continue
            }
            val v = TrackJson.read(File(from, name).readText())
            val fine = when {
                name.startsWith(BackupParts.SETTINGS) -> SettingsJson.decode(v) != null
                name == BackupParts.COUNTS -> v is JsonObject
                else -> v is JsonArray
            }
            if (!fine) throw BackupError(BackupProblem.Damaged)
            if (name == BackupParts.LIKES) liked = v.items.size
            if (name == BackupParts.PLAYLISTS) playlists = v.items.size
        }
        if (signIns != null && decode(signIns).size != signIns.keys.count { it in SECRETS }) throw BackupError(BackupProblem.Damaged)
        val here = sourcesHere()
        val sources = sourcesAfter(from, decode(signIns), here)
        val adds = sources.list.filter { s -> here.none { it.url == s.url } }
        return BackupInfo(
            info["made"].long ?: 0, info["version"].str.orEmpty(), signIns != null, plays, liked, playlists, sources.missing.map { it.name },
            addsSources = adds.map { it.host }.filter { it.isNotEmpty() }.distinct(),
        )
    }

    /** The sources this phone will have after the backup unpacked in [from], whose sign-ins are [given]: with whole addresses when they are among those. */
    private fun sourcesAfter(from: File, given: Map<String, ByteArray>, here: List<UserSource>): BackupSources.Joined =
        BackupSources.join(json(from, BackupParts.SOURCES), given[SOURCES]?.let { UserSource.read(it) }, here, waitingHere())

    /**
     * Makes the backup unpacked in [from] into what the phone will have after it. Its settings,
     * liked songs and playlists stand in for the phone's; plays, songs played lately, sources
     * and added lyrics join the ones here. Done ahead, so that [apply] has little to do. Hands back
     * the secrets to set.
     */
    fun prepare(from: File, signIns: JsonObject?): Map<String, ByteArray> {
        val info = json(from, BackupParts.INFO)
        val parts = BackupParts.named(info)
        for (name in parts.filter { it.startsWith(BackupParts.SETTINGS) }) {
            val file = name.removePrefix(BackupParts.SETTINGS).removeSuffix(".json")
            val here = settings.read(file)
            // A setting that has become another kind of thing since, or was made up, is left out.
            val values = SettingsJson.decode(json(from, name)).orEmpty()
                .filter { (k, v) -> !BackupParts.secretKey(k) && SettingsKinds.fits(file, k, v, here[k]) }
            write(from, name, SettingsJson.encode(values + here.filterKeys(BackupParts::secretKey)))
        }
        if (BackupParts.PLAYS in parts) ListenLog({ from }).merge(ListenLog({ home }).read().plays)
        if (BackupParts.RECENT in parts) {
            val both = TrackJson.decodeList(json(home, BackupParts.RECENT)) + TrackJson.decodeList(json(from, BackupParts.RECENT))
            write(from, BackupParts.RECENT, TrackJson.encodeList(both.distinctBy(Track::id).take(HistoryList.MAX)))
        }
        if (BackupParts.COUNTS in parts) {
            val counts = counts(json(from, BackupParts.COUNTS)).toMutableMap()
            for ((id, n) in counts(json(home, BackupParts.COUNTS))) counts[id] = maxOf(n, counts[id] ?: 0)
            write(from, BackupParts.COUNTS, JsonObject(counts.mapValues { JsonPrimitive(it.value) }))
        }
        val given = decode(signIns).toMutableMap()
        val here = sourcesHere()
        val sources = sourcesAfter(from, given, here)
        if (sources.list.isEmpty() || sources.list == here) given -= SOURCES else given[SOURCES] = UserSource.write(sources.list).toByteArray()
        // Always this one's own, whatever file by that name was in the backup.
        if (sources.waiting.isNotEmpty() || BackupParts.WAITING in parts || File(home, BackupParts.WAITING).isFile) {
            write(from, BackupParts.WAITING, WaitingSource.write(sources.waiting))
            if (BackupParts.WAITING !in parts) {
                write(from, BackupParts.INFO, JsonObject((info as JsonObject) + ("parts" to JsonArray((parts + BackupParts.WAITING).map(::JsonPrimitive)))))
            }
        }
        return given
    }

    /**
     * Puts what is in [from] where the app keeps it, and the secrets [given]. Cut off half way it
     * can be run again: what is in place already is no longer in [from]. A copy to go back to
     * (whole) also takes away what was not there when it was made. False when a secret could not
     * be saved.
     *
     * What syncs with a computer is marked as restored: what is missing from it was deleted by
     * nobody, and must not go from the computer.
     */
    fun apply(from: File, given: Map<String, ByteArray>): Boolean {
        val info = json(from, BackupParts.INFO)
        val parts = BackupParts.named(info)
        val whole = info["whole"].bool == true
        for (name in parts) {
            val f = File(from, name)
            if (!f.isFile || name == BackupParts.SOURCES) continue
            if (name.startsWith(BackupParts.SETTINGS)) {
                val file = name.removePrefix(BackupParts.SETTINGS).removeSuffix(".json")
                val values = SettingsJson.decode(json(from, name)).orEmpty()
                val syncs = LINK_STAMP in values || LINK_STAMP in settings.read(file)
                settings.write(file, if (syncs) values + (LINK_STAMP to SavedAs.RESTORED) else values)
                f.delete()
            } else {
                move(f, File(home, name))
            }
        }
        // The play that was going on is in the plays now, or belongs to the time after the copy.
        if (whole || BackupParts.PLAYS in parts) File(home, ListenLog.OPEN).delete()
        if (whole) {
            for (n in settings.names()) if (BackupParts.settings(n) && "${BackupParts.SETTINGS}$n.json" !in parts) settings.write(n, emptyMap())
            for (n in BackupParts.FILES) if (n !in parts) File(home, n).delete()
            for (n in filed()) if (n !in parts) File(home, n).delete()
        }
        var kept = true
        if (SOURCES in given && secrets.get(LinkStore.LEDGER) != Stored.None) secrets.set(SourceList.RESTORED, byteArrayOf(1))
        for ((name, secret) in given) if (secret.isEmpty()) secrets.delete(name) else kept = secrets.set(name, secret) && kept
        return kept
    }

    /** The secrets named as they are now, an empty one for each that is not there: what [apply] sets them back from. */
    fun secretsNow(names: Set<String>): Map<String, ByteArray> = names.associateWith { secret(it) ?: ByteArray(0) }

    private fun sourcesHere(): List<UserSource> = (secrets.get(SOURCES) as? Stored.Found)?.value?.let { UserSource.read(it) }.orEmpty()

    /** The sources that wait for their address here. */
    private fun waitingHere(): List<WaitingSource> = WaitingSource.read(json(home, BackupParts.WAITING))

    private fun json(dir: File, name: String): JsonElement? = File(dir, name).takeIf { it.isFile }?.let { TrackJson.read(it.readText()) }

    private fun write(dir: File, name: String, v: JsonElement) = File(dir, name).writeText(TrackJson.write(v))

    private fun counts(v: JsonElement?): Map<String, Int> = (v as? JsonObject)?.mapNotNull { (k, n) -> n.long?.let { k to it.toInt() } }?.toMap().orEmpty()

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        if (from.renameTo(to)) return
        to.delete()
        if (!from.renameTo(to)) throw IOException("could not put ${to.name} in place")
    }

    companion object {
        /** The account's session among the secrets. */
        const val SESSION = "session"

        /** The audio sources, whole addresses and all. */
        const val SOURCES = "sources"

        /** Every secret a backup may take along. Anything else kept as one stays on the phone. */
        val SECRETS = listOf(SESSION, "lastfm", "listenbrainz", SOURCES)

        /** Secrets as they are written: text, by name. Those that are not what they say are left out. */
        fun encode(secrets: Map<String, ByteArray>): JsonObject = JsonObject(secrets.mapValues { JsonPrimitive(Base64.getEncoder().encodeToString(it.value)) })

        fun decode(v: JsonElement?): Map<String, ByteArray> = (v as? JsonObject)?.mapNotNull { (k, s) ->
            if (k !in SECRETS) return@mapNotNull null
            try {
                k to Base64.getDecoder().decode(s.str ?: return@mapNotNull null)
            } catch (_: IllegalArgumentException) {
                null
            }
        }?.toMap().orEmpty()
    }
}
