package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.jam.JamWire
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.SyncItem
import io.github.grapedjuice.ytmrs.link.Taken
import io.github.grapedjuice.ytmrs.player.ListenLog
import io.github.grapedjuice.ytmrs.player.Play
import io.github.grapedjuice.ytmrs.player.PlayJson
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.JsonElement

/**
 * The plays of the listening history, kept the same with a computer they are shared with: what
 * was played on either counts in both's statistics. A play is told apart by when it started and
 * its song, so each goes in once whatever device it was heard on. Nothing deleted on one side
 * goes from the other: what was played there stays there, and clearing the history only clears
 * it there.
 */
internal class PlaysKind(
    /** Keep listening history: while it's off, none is shared and none comes in. */
    private val keep: StateFlow<Boolean>,
    private val changed: StateFlow<Int>,
    private val plays: suspend () -> List<Play>,
    /** Puts plays in the log: null when they could not be written. */
    private val merge: suspend (List<Play>) -> Int?,
) : LinkKind {
    override val name = LinkCaps.PLAYS
    override val deletions = false
    override val settles = false

    override val limit = MAX_PLAYS

    /** The history isn't kept, so nothing of it is shared: what came in would not be kept here either. */
    override val ready: Boolean get() = keep.value

    override val changes = changed.drop(1)

    /** The plays by their id, as of what changed last: reading them all again is the history's worth of work. */
    private var byId: Pair<Int, Map<String, Play>>? = null

    private suspend fun byId(): Map<String, Play> {
        val now = changed.value
        byId?.takeIf { it.first == now }?.let { return it.second }
        return plays().filter { JamWire.isVideoId(it.song.id) }.associateBy { playId(it.startedMs, it.song.id) }.also { byId = now to it }
    }

    override suspend fun items(): Map<String, String> = byId().mapValues { (_, p) -> PlayJson.encode(p).toString() }

    override suspend fun data(id: String): JsonElement? = byId()[id]?.let(PlayJson::encode)

    private val came = LinkedHashMap<String, Play>()

    override suspend fun prepare(items: List<SyncItem>) = came.clear()

    override suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken {
        // The history isn't kept: nothing comes in now, but it is asked for again once it is.
        if (!keep.value) return Taken.Later
        // The play has to be the one its id names, of a song on YouTube, or it's no use here;
        // a cover from anywhere else is dropped, as one that isn't from YouTube's own image hosts.
        val play = data?.let(PlayJson::decode)
            ?.takeIf { playId(it.startedMs, it.song.id) == id && JamWire.isVideoId(it.song.id) }
            ?.let { it.copy(song = it.song.copy(thumbs = it.song.thumbs.filter { t -> JamWire.youtubeImage(t.url) })) }
            ?: return Taken.Unusable
        came[id] = play
        return Taken.Yes
    }

    /** False when they could not be written: they are then asked for again the next time. */
    override suspend fun done(): Boolean = came.isEmpty() || merge(came.values.toList()) != null

    companion object {
        /**
         * How many plays the link keeps track of, the computer's number too. Not how many the log
         * holds: those refused for lack of room are kept track of as well, and it is the log
         * itself that limits what comes into it ([ListenLog.mergeWithin]).
         */
        const val MAX_PLAYS = 100_000L

        /** A play's id: `p:`, then when it started, then the song's video id. */
        private fun playId(at: Long, video: String): String = "p:$at:$video"
    }
}
