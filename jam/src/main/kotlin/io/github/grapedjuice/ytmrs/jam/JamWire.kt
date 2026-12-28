package io.github.grapedjuice.ytmrs.jam

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.shown
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

/** Someone in the room. */
data class Member(val id: String, val name: String)

/** One added occurrence of a song in the room's queue: who added it ([owner], a member id) and their name. */
data class QueueEntry(val id: String, val owner: String, val by: String?) {
    companion object {
        fun new(owner: String, by: String?) = QueueEntry(UUID.randomUUID().toString(), owner, by)
    }
}

/** The host's queue and playback, as sent to guests. [pos] is in ms at the time it was sent. */
data class RoomState(
    val queue: List<Track>,
    val index: Int,
    /** Who added which song (by video id), for older apps. */
    val by: Map<String, String> = emptyMap(),
    /** Which member added which song (video id to member id), for older apps. */
    val owner: Map<String, String> = emptyMap(),
    /** Aligned with [queue]; empty when no song in it was added by someone. */
    val entries: List<QueueEntry?> = emptyList(),
    val vid: String,
    val pos: Long,
    val playing: Boolean,
    /** Songs guests play start right away instead of waiting their turn. Older hosts don't say: no. */
    val playNow: Boolean = false,
    /** Songs one guest may have waiting at once; null for no limit. Older hosts don't say: the old fixed number. */
    val guestWaiting: Int? = JamRules.GUEST_WAITING,
) {
    val tick: Tick get() = Tick(vid, pos, playing)
}

/** Where playback is, without the queue (the host's heartbeat). */
data class Tick(val vid: String, val pos: Long, val playing: Boolean) {
    /** The position at local monotonic time [now], given it was at [pos] at [at]. */
    fun positionAt(at: Long, now: Long): Long = if (playing) pos + (now - at) else pos
}

/** What a guest asks the host to do. */
sealed interface Cmd {
    data class Add(val track: Track) : Cmd
    /** Play next, or right away ([now]) if the host lets guests. */
    data class Next(val track: Track, val now: Boolean = false) : Cmd
    data object Toggle : Cmd
    data object Skip : Cmd
    data object Prev : Cmd
    data class Seek(val pos: Long) : Cmd
    /** [index] counts from the first song of the window the host sent. */
    data class Jump(val index: Long) : Cmd

    /** Only allowed while the host lets guests control playback. */
    val isControl: Boolean get() = this !is Add && this !is Next
}

/** A message from the relay, its songs checked. */
sealed interface InMsg {
    data class Welcome(
        val you: String,
        val host: String,
        val control: Boolean,
        val queue: Boolean,
        val members: List<Member>,
        val state: RoomState?,
        val stateTs: Long,
        val tick: Tick?,
        val tickTs: Long,
        val now: Long,
    ) : InMsg {
        /**
         * What the relay replays to someone joining, as (state, its time, tick). The state may
         * be from the start of a song long under way, and its position too old to count from;
         * the tick kept beside it is newer. So the state takes the tick's position when both are
         * of the same song (the tick is null then), or a member coming back would first go to
         * the old one and only then to where the host is.
         */
        fun replay(): Triple<RoomState?, Long, Tick?> {
            val s = state
            val t = tick
            if (s == null || t == null || t.vid != s.vid || tickTs < stateTs) return Triple(s, stateTs, t)
            return Triple(s.copy(pos = t.pos, playing = t.playing), tickTs, null)
        }
    }
    data class Members(val host: String, val members: List<Member>) : InMsg
    data class Control(val on: Boolean, val queue: Boolean) : InMsg
    data class State(val state: RoomState, val ts: Long) : InMsg
    data class TickMsg(val tick: Tick, val ts: Long) : InMsg
    data class Req(val from: String, val name: String, val cmd: Cmd) : InMsg
    data class Pong(val c: Long, val s: Long) : InMsg
    data class Error(val code: String, val msg: String?) : InMsg
    data object Ended : InMsg
}

/**
 * The relay's JSON, in the desktop app's exact shapes: songs in snake_case with `thumbs` of
 * `{url, width, height}`, `artists` and `thumbs` always arrays, false flags left out. This is
 * not the app's own saved-track format (TrackJson), whose keys differ.
 */
object JamWire {
    private val json = Json { ignoreUnknownKeys = true }

    /** The longest name of someone in the room, in letters. */
    private const val MAX_NAME = 100

    // ------------------------------------------------------------------ validation

    /** 11 letters, digits, `-` or `_`. */
    fun isVideoId(id: String): Boolean =
        id.length == 11 && id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }

    /** An https link to one of the hosts YouTube's pictures come from (no port, no user). */
    fun youtubeImage(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val rest = url.substring(8)
        val end = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val host = if (end < 0) rest else rest.substring(0, end)
        fun ours(domain: String) = host == domain || (host.endsWith(domain) && host.removeSuffix(domain).endsWith('.'))
        return host.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' } &&
            (ours("ytimg.com") || ours("googleusercontent.com") || ours("ggpht.com"))
    }

    /**
     * A song from another member, who could send anything: only a YouTube video id (it ends
     * up in cache keys) and only pictures from YouTube's image hosts over https. Null when the id is bad.
     */
    fun peerTrack(t: Track, standsFor: String?): Track? {
        if (!isVideoId(t.id) || (standsFor != null && !isVideoId(standsFor))) return null
        return t.copy(thumbs = t.thumbs.filter { youtubeImage(it.url) })
    }

    // ------------------------------------------------------------------ songs

    /** [t] as the desktop app writes a song. Only pictures guests would keep are sent, the two smallest. */
    fun encodeTrack(t: Track): JsonObject = buildJsonObject {
        put("id", t.id)
        put("title", t.title)
        put("artists", buildJsonArray { t.artists.forEach { add(link(it)) } })
        put("album", t.album?.let(::link) ?: JsonNull)
        put("duration", t.duration?.takeIf { it >= 0 }?.let(::JsonPrimitive) ?: JsonNull)
        val thumbs = t.thumbs.filter { youtubeImage(it.url) }.sortedBy { it.width.toLong() * it.height }.take(2)
        put(
            "thumbs",
            buildJsonArray {
                thumbs.forEach { th ->
                    add(
                        buildJsonObject {
                            put("url", th.url)
                            put("width", th.width.coerceAtLeast(0))
                            put("height", th.height.coerceAtLeast(0))
                        },
                    )
                }
            },
        )
        put("track_nr", t.trackNr?.takeIf { it in 0..65535 }?.let(::JsonPrimitive) ?: JsonNull)
        put("plays", t.plays?.takeIf { it >= 0 }?.let(::JsonPrimitive) ?: JsonNull)
        if (t.musicVideo) put("music_video", true)
        if (t.video) put("video", true)
        if (t.explicit) put("explicit", true)
    }

    private fun link(l: Link): JsonObject = buildJsonObject {
        put("name", l.name)
        put("id", l.id?.let(::JsonPrimitive) ?: JsonNull)
    }

    /** A song as the desktop app writes it, checked ([peerTrack]); null when it is not one. */
    fun decodeTrack(e: JsonElement?): Track? {
        val o = e as? JsonObject ?: return null
        val id = o.str("id") ?: return null
        val title = o.str("title") ?: return null
        val artists = (o["artists"] as? JsonArray ?: return null).map { decodeLink(it) ?: return null }
        val album = o["album"].let { if (it == null || it is JsonNull) null else decodeLink(it) ?: return null }
        val thumbs = (o["thumbs"] as? JsonArray ?: return null).map { th ->
            val t = th as? JsonObject ?: return null
            Thumb(t.str("url") ?: return null, t.long("width")?.toInt() ?: return null, t.long("height")?.toInt() ?: return null)
        }
        val standsFor = o["stands_for"].let { if (it == null || it is JsonNull) null else (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
        val track = Track(
            id = id,
            title = title,
            artists = artists,
            album = album,
            duration = o.long("duration")?.toInt(),
            thumbs = thumbs,
            trackNr = o.long("track_nr")?.toInt(),
            plays = o.long("plays"),
            musicVideo = o.bool("music_video") ?: false,
            video = o.bool("video") ?: false,
            explicit = o.bool("explicit") ?: false,
        )
        return peerTrack(track, standsFor)
    }

    private fun decodeLink(e: JsonElement): Link? {
        val o = e as? JsonObject ?: return null
        val name = o.str("name") ?: return null
        val id = o["id"].let { if (it == null || it is JsonNull) null else (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: return null }
        return Link(name, id)
    }

    // ------------------------------------------------------------------ outgoing

    fun state(s: RoomState): String = buildJsonObject {
        put("queue", buildJsonArray { s.queue.forEach { add(encodeTrack(it)) } })
        put("index", s.index)
        // The relay requires `by` to be an object, even an empty one.
        put("by", buildJsonObject { s.by.forEach { (k, v) -> put(k, v) } })
        put("owner", buildJsonObject { s.owner.forEach { (k, v) -> put(k, v) } })
        if (s.entries.isNotEmpty()) {
            put(
                "entries",
                buildJsonArray {
                    s.entries.forEach { e ->
                        add(
                            if (e == null) {
                                JsonNull
                            } else {
                                buildJsonObject {
                                    put("id", e.id)
                                    put("owner", e.owner)
                                    put("by", e.by?.let(::JsonPrimitive) ?: JsonNull)
                                }
                            },
                        )
                    }
                },
            )
        }
        put("vid", s.vid)
        put("pos", s.pos.coerceAtLeast(0))
        put("playing", s.playing)
        if (s.playNow) put("play_now", true)
        put("guest_waiting", s.guestWaiting?.let(::JsonPrimitive) ?: JsonNull)
        put("t", "state")
    }.toString()

    fun tick(t: Tick): String = buildJsonObject {
        put("vid", t.vid)
        put("pos", t.pos.coerceAtLeast(0))
        put("playing", t.playing)
        put("t", "tick")
    }.toString()

    fun control(on: Boolean, queue: Boolean): String = buildJsonObject {
        put("t", "control")
        put("on", on)
        put("queue", queue)
    }.toString()

    fun request(cmd: Cmd): String = buildJsonObject {
        put("t", "req")
        put("cmd", encodeCmd(cmd))
    }.toString()

    fun encodeCmd(cmd: Cmd): JsonObject = buildJsonObject {
        when (cmd) {
            is Cmd.Add -> {
                put("k", "add")
                put("track", encodeTrack(cmd.track))
            }
            is Cmd.Next -> {
                put("k", "next")
                put("track", encodeTrack(cmd.track))
                if (cmd.now) put("now", true)
            }
            Cmd.Toggle -> put("k", "toggle")
            Cmd.Skip -> put("k", "skip")
            Cmd.Prev -> put("k", "prev")
            is Cmd.Seek -> {
                put("k", "seek")
                put("pos", cmd.pos.coerceAtLeast(0))
            }
            is Cmd.Jump -> {
                put("k", "jump")
                put("index", cmd.index.coerceAtLeast(0))
            }
        }
    }

    const val END = """{"t":"end"}"""
    const val BYE = """{"t":"bye"}"""

    /** The keepalive; the relay answers it with the bare text `pong`. */
    const val KEEPALIVE = "ping"
    const val KEEPALIVE_REPLY = "pong"

    fun ping(clientMs: Long): String = """{"t":"ping","c":$clientMs}"""

    // ------------------------------------------------------------------ incoming

    /**
     * A message from the relay, with every song in it checked: null when it cannot be read, or
     * when one song fails (a queue missing a song would no longer match its index).
     */
    fun decode(text: String): InMsg? {
        val o = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        return when (o.str("t")) {
            "welcome" -> {
                val stateObj = o["state"].takeIf { it is JsonObject } as JsonObject?
                if (o["state"] != null && o["state"] !is JsonNull && stateObj == null) return null
                val state = stateObj?.let { decodeState(it) ?: return null }
                val tickObj = o["tick"].takeIf { it is JsonObject } as JsonObject?
                if (o["tick"] != null && o["tick"] !is JsonNull && tickObj == null) return null
                val tick = tickObj?.let { decodeTick(it) ?: return null }
                InMsg.Welcome(
                    you = o.str("you") ?: return null,
                    host = o.str("host") ?: return null,
                    control = o.bool("control") ?: return null,
                    queue = o.bool("queue") ?: true,
                    members = decodeMembers(o["members"]) ?: return null,
                    state = state,
                    stateTs = stateObj?.long("ts") ?: 0,
                    tick = tick,
                    tickTs = tickObj?.long("ts") ?: 0,
                    now = o.long("now") ?: return null,
                )
            }
            "members" -> InMsg.Members(o.str("host") ?: return null, decodeMembers(o["members"]) ?: return null)
            "control" -> InMsg.Control(o.bool("on") ?: return null, o.bool("queue") ?: true)
            "state" -> InMsg.State(decodeState(o) ?: return null, o.long("ts") ?: return null)
            "tick" -> InMsg.TickMsg(decodeTick(o) ?: return null, o.long("ts") ?: return null)
            "req" -> InMsg.Req(o.str("from") ?: return null, named(o.str("name") ?: return null), decodeCmd(o["cmd"]) ?: return null)
            "pong" -> InMsg.Pong(o.long("c") ?: return null, o.long("s") ?: return null)
            "error" -> InMsg.Error(o.str("code") ?: return null, o.str("msg"))
            "ended" -> InMsg.Ended
            else -> null
        }
    }

    private fun decodeMembers(e: JsonElement?): List<Member>? = (e as? JsonArray)?.map { m ->
        val o = m as? JsonObject ?: return null
        Member(o.str("id") ?: return null, named(o.str("name") ?: return null))
    }

    /** The name of someone in the room as it is shown: they can call themselves anything. */
    private fun named(name: String): String = shown(name, MAX_NAME)

    private fun decodeTick(o: JsonObject): Tick? =
        Tick(o.str("vid") ?: return null, o.long("pos")?.takeIf { it >= 0 } ?: return null, o.bool("playing") ?: return null)

    /** The host's state, checked: a bad song, a bad `vid`, or entries that do not line up drop all of it. */
    fun decodeState(o: JsonObject): RoomState? {
        val queue = (o["queue"] as? JsonArray ?: return null).map { decodeTrack(it) ?: return null }
        val index = o.long("index")?.takeIf { it >= 0 } ?: return null
        val vid = o.str("vid") ?: return null
        if (vid.isNotEmpty() && !isVideoId(vid)) return null
        val entries = when (val e = o["entries"]) {
            null, is JsonNull -> emptyList()
            is JsonArray -> e.map { x ->
                if (x is JsonNull) {
                    null
                } else {
                    val eo = x as? JsonObject ?: return null
                    val by = eo["by"].let { if (it == null || it is JsonNull) null else named(eo.str("by") ?: return null) }
                    QueueEntry(eo.str("id") ?: return null, eo.str("owner") ?: return null, by)
                }
            }
            else -> return null
        }
        if (entries.isNotEmpty()) {
            if (entries.size != queue.size) return null
            val ids = HashSet<String>()
            if (!entries.filterNotNull().all { it.id.isNotEmpty() && ids.add(it.id) }) return null
        }
        val cap = when (o["guest_waiting"]) {
            null -> JamRules.GUEST_WAITING
            is JsonNull -> null
            else -> o.long("guest_waiting")?.takeIf { it in 0..0xffff_ffffL }?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: return null
        }
        return RoomState(
            queue = queue,
            index = index.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            by = (stringMap(o["by"]) ?: return null).mapValues { (_, name) -> named(name) },
            owner = stringMap(o["owner"]) ?: return null,
            entries = entries,
            vid = vid,
            pos = o.long("pos")?.takeIf { it >= 0 } ?: return null,
            playing = o.bool("playing") ?: return null,
            playNow = if ("play_now" in o) o.bool("play_now") ?: return null else false,
            guestWaiting = cap,
        )
    }

    private fun stringMap(e: JsonElement?): Map<String, String>? = when (e) {
        null, is JsonNull -> emptyMap()
        is JsonObject -> e.mapValues { (_, v) -> (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
        else -> null
    }

    fun decodeCmd(e: JsonElement?): Cmd? {
        val o = e as? JsonObject ?: return null
        return when (o.str("k")) {
            "add" -> Cmd.Add(decodeTrack(o["track"]) ?: return null)
            "next" -> Cmd.Next(decodeTrack(o["track"]) ?: return null, now = if ("now" in o) o.bool("now") ?: return null else false)
            "toggle" -> Cmd.Toggle
            "skip" -> Cmd.Skip
            "prev" -> Cmd.Prev
            "seek" -> Cmd.Seek(o.long("pos")?.takeIf { it >= 0 } ?: return null)
            "jump" -> Cmd.Jump(o.long("index")?.takeIf { it >= 0 } ?: return null)
            else -> null
        }
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    /** A whole number; a float that is one (1.0e3) counts too, as it does for the desktop app's u64 fields. */
    private fun JsonObject.long(key: String): Long? {
        val p = this[key] as? JsonPrimitive ?: return null
        if (p.isString) return null
        p.longOrNull?.let { return it }
        val d = p.doubleOrNull ?: return null
        return if (d == Math.floor(d) && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) d.toLong() else null
    }
}
