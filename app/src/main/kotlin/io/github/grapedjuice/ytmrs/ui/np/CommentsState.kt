package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Comment
import io.github.grapedjuice.ytmrs.innertube.CommentPage
import io.github.grapedjuice.ytmrs.innertube.CommentSource
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Who
import io.github.grapedjuice.ytmrs.ui.Load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs

/** The replies under one comment, while they show. */
internal data class Replies(val list: List<Comment> = emptyList(), val next: String?, val busy: Boolean = false, val failed: Boolean = false, val open: Boolean = true)

/**
 * The comments of [song], as far as they are loaded. [listed] is the music video it plays for, when
 * it does, and [video] looks for one when it doesn't. The first ones are asked for once [ready]
 * returns, when it is known who is signed in: then [source] is made, to read them as that account.
 */
@Stable
internal class CommentsState(
    private val source: () -> CommentSource,
    private val video: suspend () -> Track?,
    private val song: Track,
    private val listed: String?,
    private val scope: CoroutineScope,
    val likes: CommentLikes,
    private val io: CoroutineContext = Dispatchers.IO,
    private val ready: suspend () -> Unit = {},
) {
    /** Ready with false: comments are turned off. */
    var load by mutableStateOf<Load<Boolean>>(Load.Loading)
        private set
    var count by mutableStateOf<String?>(null)
        private set
    var list by mutableStateOf<List<Comment>>(emptyList())
        private set
    /** Counts the lists read from the beginning, in either order: each one starts at its top. */
    var reading by mutableIntStateOf(0)
        private set
    var next by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var newest by mutableStateOf(false)
        private set
    /** Whether Top and Newest can be picked between. */
    var sorts by mutableStateOf(false)
        private set
    /** They were written under the song's music video. */
    var ofVideo by mutableStateOf(false)
        private set
    /** Writes a new one here; null where the account can't, and signed out. */
    var create by mutableStateOf<String?>(null)
        private set
    /** The account they are read as, the only one that may like, answer and write here; null signed out. */
    var who by mutableStateOf<Who?>(null)
        private set
    /** Some were read signed out, as YouTube didn't give them to the account: [again] may. */
    var refused by mutableStateOf(false)
        private set
    /** YouTube gave the account the comments, and no way to write one. */
    var cant by mutableStateOf(false)
        private set
    /** The list is being read anew, and takes in nothing until then. */
    var renewing by mutableStateOf(false)
        private set
    /** The one the list is to go to: a comment just written, or the one just answered. */
    var goTo by mutableStateOf<String?>(null)
        private set
    /** The times in them are times in the song that plays. */
    var timesFit = true
        private set
    val replies = mutableStateMapOf<String, Replies>()

    private var orders: Pair<String?, String?> = null to null
    private var job: Job? = null
    private var from: CommentSource? = null

    /** Written while the list was being read: they go in once it is there. */
    private var waiting = emptyList<Made>()

    init {
        start()
    }

    /** Loads the first comments, from the beginning. */
    fun start() = read(quiet = false)

    /** Asks for them as the account once more. What shows stays until they come, and when they don't. */
    fun again() {
        if (!renewing) read(quiet = true)
    }

    private fun read(quiet: Boolean) {
        job?.cancel()
        if (quiet) busy = true else load = Load.Loading
        renewing = true
        job = scope.launch {
            try {
                ready()
                val reader = source()
                val found = first(reader)
                if (!quiet || found?.page?.who != null) show(reader, found)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!quiet) load = Load.Failed(R.string.comments_failed)
            }
            renewed(countRead = true)
        }
    }

    private fun show(reader: CommentSource, found: First?) {
        val page = found?.page
        from = reader
        who = reader.who
        refused = false
        page?.let(::noteSignedOut)
        cant = page?.who != null && page.create == null
        count = page?.count
        create = page?.create
        orders = page?.top to page?.newest
        sorts = page?.top != null && page.newest != null && page.comments.isNotEmpty()
        newest = false
        replies.clear()
        list = page?.comments.orEmpty()
        reading++
        next = page?.next
        failed = false
        ofVideo = found?.ofVideo == true
        timesFit = found?.timesFit != false
        load = Load.Ready(page != null)
    }

    /** Notes when [page] came signed out, though there is an account: nothing can be done with its comments. */
    private fun noteSignedOut(page: CommentPage) {
        if (page.who == null && who != null) refused = true
    }

    /** The list was read anew, or couldn't be: what was written meanwhile goes in. With [countRead] the count in all came with it. */
    private fun renewed(countRead: Boolean) {
        renewing = false
        busy = false
        if (!there) return
        val made = waiting
        waiting = emptyList()
        for (m in made) place(m, read = true, countRead)
    }

    /** A list that can take a new comment shows. */
    private val there: Boolean get() = !renewing && (load as? Load.Ready)?.value == true

    private suspend fun <T> away(ask: suspend () -> T): T = withContext(io) { ask() }

    /** The first page; [ofVideo] when it is the music video's, and [timesFit] when its times are the song's too. */
    private class First(val page: CommentPage, val ofVideo: Boolean, val timesFit: Boolean)

    /** The song's own, or its music video's when it has none: most songs are talked about there. */
    private suspend fun first(reader: CommentSource): First? {
        var found: First? = null
        for (id in listOfNotNull(listed, song.id).distinct()) {
            val page = away { reader.first(id) } ?: continue
            if (found != null && page.comments.isEmpty()) continue
            // A new one goes there too, so the video is told of with an empty list as well.
            found = First(page, ofVideo = id != song.id, timesFit = id == song.id)
            if (page.comments.isNotEmpty()) return found
        }
        val clip = away { video() } ?: return found
        val page = away { reader.first(clip.id) } ?: return found
        if (page.comments.isEmpty() && found != null) return found
        val a = clip.duration
        val b = song.duration
        return First(page, ofVideo = true, timesFit = a != null && b != null && abs(a - b) <= SAME_LENGTH_S)
    }

    /** Shows the newest first, or the top ones; [onFail] when they can't be loaded, and the list stays as it was. */
    fun sort(newest: Boolean, onFail: () -> Unit) {
        if (newest == this.newest) return
        val token = (if (newest) orders.second else orders.first) ?: return
        val from = from ?: return
        val was = this.newest
        this.newest = newest
        job?.cancel()
        renewing = true
        busy = true
        failed = false
        job = scope.launch {
            try {
                val page = away { from.more(token) }
                // There are some: none in this order means that it didn't come.
                if (page.comments.isEmpty()) throw IOException("no comments")
                noteSignedOut(page)
                replies.clear()
                list = page.comments
                reading++
                next = page.next
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                this@CommentsState.newest = was
                onFail()
            }
            renewed(countRead = false)
        }
    }

    /** The next page, under the last one. */
    fun more() {
        val token = next ?: return
        val from = from ?: return
        if (busy) return
        busy = true
        failed = false
        job = scope.launch {
            try {
                val page = away { from.more(token) }
                noteSignedOut(page)
                val here = list.mapTo(HashSet()) { it.id }
                val fresh = page.comments.filter { it.id !in here }
                list = list + fresh
                // One that brings nothing new is the end.
                next = page.next.takeIf { fresh.isNotEmpty() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            }
            busy = false
        }
    }

    /** Opens or closes the replies under [c]; the first time they load. */
    fun toggleReplies(c: Comment) {
        val now = replies[c.id]
        when {
            now == null -> c.repliesToken?.let { loadReplies(c.id, Replies(next = it)) }
            else -> replies[c.id] = now.copy(open = !now.open)
        }
    }

    fun moreReplies(id: String) {
        replies[id]?.takeIf { !it.busy }?.let { loadReplies(id, it) }
    }

    private fun loadReplies(id: String, so: Replies) {
        val token = so.next ?: return
        val from = from ?: return
        replies[id] = so.copy(busy = true, failed = false)
        scope.launch {
            val page = try {
                away { from.more(token, replies = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            // The list was sorted anew meanwhile.
            val now = replies[id] ?: return@launch
            replies[id] = if (page == null) {
                now.copy(busy = false, failed = true)
            } else {
                noteSignedOut(page)
                val here = now.list.mapTo(HashSet()) { it.id }
                val fresh = page.comments.filter { it.id !in here }
                now.copy(list = now.list + fresh, next = page.next.takeIf { fresh.isNotEmpty() }, busy = false, failed = false)
            }
        }
    }

    /**
     * Takes in [made], which was just written, and says whether it shows now: on top of the list, or
     * of the replies it is one of, which open. While the list is being read it waits for that.
     */
    fun add(made: Made): Boolean {
        if (there) return place(made, read = false)
        waiting = waiting + made
        return false
    }

    /** Puts [made] where it belongs; false without a place for it. After a [read] YouTube may have it in there already, and in its counts. */
    private fun place(made: Made, read: Boolean, countRead: Boolean = false): Boolean {
        // Another account's, from before it was switched.
        if (made.who != who) return false
        val id = made.to?.thread
        if (id == null) {
            if (!countRead || list.none { it.id == made.comment.id }) count = count?.let { oneMoreInAll(it) }
            list = list.withMade(made.comment)
            goTo = made.comment.id
            return true
        }
        val top = list.firstOrNull { it.id == id } ?: return false
        if (!read || top.replies.isEmpty()) list = list.map { if (it.id == id) it.copy(replies = oneMore(it.replies)) else it }
        val now = replies[id]
        if (now != null) {
            replies[id] = now.copy(list = now.list.withMade(made.comment), open = true)
        } else {
            val first = Replies(listOf(made.comment), next = top.repliesToken)
            replies[id] = first
            // The ones that were there already come in under it.
            loadReplies(id, first)
        }
        goTo = id
        return true
    }

    /** Where in the list [goTo] stands; null when it isn't there. */
    fun placeToGo(): Int? = goTo?.let { placeOf(it) }

    /** Where in the list, with the open replies in it, the comment [id] in [thread] stands; null when it isn't there. */
    fun placeOf(thread: String, id: String = thread): Int? {
        var at = 0
        for (c in list) {
            if (c.id == thread && id == thread) return at
            at++
            val r = replies[c.id]?.takeIf { it.open } ?: continue
            if (c.id == thread) return r.list.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { at + it }
            at += r.list.size
            if (r.busy || r.failed || r.next != null) at++
        }
        return null
    }

    fun wentThere() {
        goTo = null
    }

    internal companion object {
        /** These with [made] on top, or as they are when it is among them already. */
        fun List<Comment>.withMade(made: Comment): List<Comment> = if (any { it.id == made.id }) this else listOf(made) + this

        /** [count], as YouTube writes it, and one more; a rounded one ("1.2K") stays. */
        fun oneMore(count: String): String = if (count.isEmpty()) "1" else count.toIntOrNull()?.takeIf { it < 999 }?.let { "${it + 1}" } ?: count

        // One word may follow, with a space: "12K", "1.2 Tsd. …" and "12 mil …" are rounded.
        private val inAll = Regex("(\\d{1,3}(?:([,.\u00a0\u202f\u2019])\\d{3}(?:\\2\\d{3})*)?|\\d+)([ \u00a0]\\p{L}+)?")

        /** [count] as it stands over the list ("1,204 Comments") and one more, where it is an exact number; any other stays. */
        fun oneMoreInAll(count: String): String {
            val m = inAll.matchEntire(count.trim()) ?: return count
            val (number, mark, word) = m.destructured
            val n = number.filter { it.isDigit() }.toLongOrNull()?.plus(1) ?: return count
            val between = mark.ifEmpty { if (word.endsWith("Comments")) "," else "" }
            val words = when (word.trim()) {
                "Comment" -> " Comments"
                "Comments" -> if (n == 1L) " Comment" else word
                else -> word
            }
            return n.toString().reversed().chunked(3).joinToString(between.reversed()).reversed() + words
        }

        /** A video this close in length to its song runs along with it. */
        const val SAME_LENGTH_S = 2
    }
}
