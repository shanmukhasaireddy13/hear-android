package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale

/**
 * One play's listening-time reports: where they go ([url]) and when the web player sends them.
 * [flushAt]: seconds after the start for the first reports (10, 20, 30), then one every
 * [flushEvery]. [cpn] is the client playback nonce both reports of the play carry.
 */
data class Watchtime(val url: String?, val cpn: String, val flushAt: List<Long>, val flushEvery: Long)

/** The stats URL that starts a play, and the reports that follow it. */
data class Tracking(val playUrl: String, val watchtime: Watchtime)

/** A stretch of the song heard since the last report, `from`..`to` seconds in; [last] once the play is over. */
data class HeardRange(val from: Double, val to: Double, val last: Boolean)

/**
 * Telling YouTube the account played a song, so it lands in watch history (and from there in
 * recommendations), the way music.youtube.com does: the signed-in player answer carries a stats
 * URL that the web player pings once playback starts, and a watchtime URL it reports how much
 * was heard to while it plays. The streams themselves come from other clients, so the player
 * answer is asked for only to get those URLs.
 */
object PlayReport {
    const val DEFAULT_FLUSH_S = 40L

    /**
     * The `/player` request's body. [sts] is the current player script's signatureTimestamp:
     * without it YouTube answers UNPLAYABLE ("The page needs to be reloaded") and leaves the
     * stats URL out.
     */
    fun playBody(videoId: String, sts: Int?): JsonObject = buildJsonObject {
        put("videoId", videoId)
        put("contentCheckOk", true)
        put("racyCheckOk", true)
        if (sts != null) {
            putJsonObject("playbackContext") {
                putJsonObject("contentPlaybackContext") { put("signatureTimestamp", sts) }
            }
        }
    }

    /** The stats and watchtime URLs of a `/player` answer, or null when it has no stats URL. */
    fun tracking(player: JsonElement?, cpn: String): Tracking? {
        val t = player["playbackTracking"]
        val play = t["videostatsPlaybackUrl"]["baseUrl"].str ?: return null
        return Tracking(
            play,
            Watchtime(
                url = t["videostatsWatchtimeUrl"]["baseUrl"].str,
                cpn = cpn,
                flushAt = t["videostatsScheduledFlushWalltimeSeconds"].items.mapNotNull { it.long?.takeIf { s -> s >= 0 } },
                flushEvery = t["videostatsDefaultFlushIntervalSeconds"].long?.takeIf { it > 0 } ?: DEFAULT_FLUSH_S,
            ),
        )
    }

    /** What the answer says when it has no stats URL, for the log. */
    fun refusal(player: JsonElement?): String = player["playabilityStatus"]["status"].str ?: "?"

    /** The query of the first ping, which says the play began. */
    fun playQuery(cpn: String): List<Pair<String, String>> = listOf("ver" to "2", "c" to "WEB_REMIX", "cpn" to cpn)

    /**
     * The query of a listening-time report: [from]..[to] seconds of the song heard, [elapsed]
     * seconds since the play began; [last] once the song ends or is left.
     */
    fun watchtimeQuery(w: Watchtime, from: Double, to: Double, elapsed: Double, last: Boolean): List<Pair<String, String>> {
        fun f(x: Double) = String.format(Locale.ROOT, "%.3f", x)
        return buildList {
            add("ver" to "2")
            add("c" to "WEB_REMIX")
            add("cpn" to w.cpn)
            add("cmt" to f(to))
            add("st" to f(from))
            add("et" to f(to))
            add("rt" to f(elapsed))
            add("state" to if (last) "paused" else "playing")
            if (last) add("final" to "1")
        }
    }

    private const val CPN_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** A client playback nonce: 16 characters from the web player's alphabet. */
    fun newCpn(random: java.util.Random = SecureRandom()): String =
        String(CharArray(16) { CPN_ALPHABET[random.nextInt(64)] })
}

/**
 * When a play's listening-time reports go out, and what each covers: on the web player's
 * schedule (10, 20 and 30 s in, then every 40), each one the stretch played since the one
 * before, with a last one once the play ends or is left. Time paused does not count, and a
 * seek starts a new stretch. Call [tick] about once a second.
 */
class WatchtimeTracker(w: Watchtime, startPos: Double) {
    private val flush = w.flushAt.iterator()
    private val every = w.flushEvery
    private var due = if (flush.hasNext()) flush.next() else every
    private var from = startPos
    private var at = startPos

    /** What to report now, if anything, and whether the play is over for reporting ([done]). */
    class Step(val send: HeardRange?, val done: Boolean)

    /**
     * [elapsedSec]: whole seconds since the play began; [pos]: where the song is, in seconds;
     * [gone]: the play ended or was left (the song changed, stopped or was played again).
     */
    fun tick(elapsedSec: Long, pos: Double, gone: Boolean): Step {
        if (!gone) {
            // A seek (back, or more than a few seconds on) starts a new stretch.
            if (pos < at || pos > at + SEEK_JUMP_S) from = pos
            at = pos
            if (elapsedSec < due) return Step(null, false)
        }
        val send = if (at > from || gone) HeardRange(from, at, last = gone).also { from = at } else null
        if (gone) return Step(send, true)
        due = if (flush.hasNext()) flush.next() else due + every
        return Step(send, false)
    }

    /** A stretch heard is still to be reported: it goes out with the next report that is due. */
    val pending: Boolean get() = at > from

    /** Whole seconds since the play began at which the next report is due. */
    val dueSec: Long get() = due

    /**
     * Nothing was heard up to [elapsedSec] since the play began (it was paused, and not asked
     * about meanwhile): the reports that came due in that time had nothing to say, so the next
     * one is the first after it.
     */
    fun idled(elapsedSec: Long) {
        while (due <= elapsedSec) due = if (flush.hasNext()) flush.next() else due + every
    }

    private companion object {
        const val SEEK_JUMP_S = 5.0
    }
}

/** A play whose stats URL YouTube did not give. */
class NoTracking(status: String) : IOException("no playback tracking URL ($status)")
