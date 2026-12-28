package io.github.grapedjuice.ytmrs.ui.np

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.Comment
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.NotSignedIn
import io.github.grapedjuice.ytmrs.innertube.OtherAccount
import io.github.grapedjuice.ytmrs.innertube.PostAnswer
import io.github.grapedjuice.ytmrs.innertube.Unavailable
import io.github.grapedjuice.ytmrs.innertube.Who
import io.github.grapedjuice.ytmrs.innertube.likeComment
import io.github.grapedjuice.ytmrs.innertube.postComment
import io.github.grapedjuice.ytmrs.innertube.postReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.UnknownHostException

/**
 * The comment [id] being answered: [thread] is the top-level one it stands under (itself, for one
 * of those), [params] what YouTube wants with the answer, [who] the account it gave them to, and
 * [mention] what the answer starts with.
 */
internal data class ReplyTo(val id: String, val thread: String, val author: String, val params: String, val who: Who, val mention: String = "")

/** A [comment] just written by [who], as an answer to [to] or a new one. */
internal data class Made(val to: ReplyTo?, val comment: Comment, val who: Who)

/** Answering [this], in the thread of [top], as [who]; null where the account can't. YouTube has two levels, so a reply is answered in its thread, by name. */
internal fun Comment.replyIn(top: Comment, who: Who?): ReplyTo? {
    val params = replyParams ?: top.replyParams ?: return null
    return ReplyTo(id, top.id, author, params, who ?: return null, if (id == top.id || author.isBlank()) "" else "$author ")
}

/** Something to say about what was sent: [words] are YouTube's own, in place of the text [id]. */
internal data class DraftNote(@param:StringRes val id: Int, val words: String? = null, val bad: Boolean = false) {
    /** It is about something that is over: it goes after a moment, as a toast does. */
    val brief: Boolean get() = when (id) {
        R.string.comments_posted, R.string.comments_reply_posted, R.string.comments_like_failed, R.string.comments_failed -> true
        else -> false
    }
}

/**
 * A sheet that shows a song's comments. Only while it is [up] is something seen there: one that is
 * closing still slides away for a moment. [take] gets what is on YouTube now (null when it can't be
 * read), and says whether it shows.
 */
internal class CommentWatcher(val up: () -> Boolean = { true }, val take: (Made?) -> Boolean)

/**
 * What is being written about one song: a new comment, and answers to the ones there. It is kept
 * while the app runs, so closing the sheet loses nothing, and so sending ends the same way with
 * the sheet closed. One is sent at a time, each only once: what fails stays in the field.
 * [post] gets the params, the text, whether it is a reply and whom it is from; [tell] says how it
 * went where the sheet doesn't show it.
 */
@Stable
internal class CommentDraft(
    private val scope: CoroutineScope,
    private val post: suspend (params: String, text: String, reply: Boolean, who: Who) -> PostAnswer,
    private val tell: (DraftNote) -> Unit,
) {
    private var text by mutableStateOf("")

    /** The answers begun, by the comment they are to. */
    private var answers by mutableStateOf<Map<String, String>>(emptyMap())

    /** The comment being answered; null while a new one is written. */
    var replyTo by mutableStateOf<ReplyTo?>(null)
        private set
    var sending by mutableStateOf(false)
        private set

    /** How the last one went, until something is typed. */
    var note by mutableStateOf<DraftNote?>(null)
        private set

    /** The sheet with the song's comments, until it is gone. */
    var watcher: CommentWatcher? = null

    /** That sheet, as long as someone sees what is in it. */
    private val seenBy: CommentWatcher? get() = watcher?.takeIf { it.up() }

    /** The comment being answered was read as an account that isn't signed in any more; it goes when what is on its way ended. */
    private var left = false

    /** What stands in the field. */
    val shown: String get() = replyTo?.let { answers[it.id] ?: it.mention } ?: text

    /** There is something to send: more than the name an answer starts with. */
    val ready: Boolean get() = !sending && shown.trim().removePrefix(replyTo?.mention.orEmpty().trim()).isNotBlank()

    /** Nothing here is worth keeping. */
    val blank: Boolean get() = !sending && text.isBlank() && answers.isEmpty()

    /** The field's text changed. What is on its way stays as it was sent. */
    fun write(value: String) {
        if (sending || value == shown) return
        note = null
        val to = replyTo
        if (to == null) text = value else answers = answers + (to.id to value)
    }

    /** The field is for an answer to [to] now; one begun before is still there. */
    fun answer(to: ReplyTo) {
        if (sending) return
        if (to.id != replyTo?.id) note = null
        replyTo = to
    }

    /** Back to writing a new comment. */
    fun leaveReply() {
        if (sending) return
        replyTo = null
        note = null
    }

    /** Someone else is signed in. They answer with params of their own: what was typed waits for the comment to be picked again. */
    fun otherAccount() {
        if (sending) left = true else replyTo = null
    }

    private fun ended() {
        sending = false
        if (left) replyTo = null
        left = false
    }

    /** Sends what is in the field, a new comment with the [create] that [by] got. Nothing happens while one is on its way. */
    fun send(create: String?, by: Who?) {
        val to = replyTo
        val params = (if (to != null) to.params else create) ?: return
        val who = (if (to != null) to.who else by) ?: return
        if (!ready) return
        val words = shown.trim()
        sending = true
        note = null
        scope.launch {
            val answer = try {
                post(params, words, to != null, who)
            } catch (e: CancellationException) {
                ended()
                throw e
            } catch (e: Exception) {
                if (e is OtherAccount) left = true
                ended()
                say(DraftNote(if (neverArrived(e)) failed(to) else R.string.comments_unsure, bad = true))
                return@launch
            }
            ended()
            when (answer) {
                PostAnswer.Unclear -> say(DraftNote(R.string.comments_unsure, bad = true))
                is PostAnswer.Refused -> say(DraftNote(failed(to), answer.words, bad = true))
                is PostAnswer.Held -> {
                    sent(to)
                    say(DraftNote(R.string.comments_held, answer.words))
                }
                is PostAnswer.Done -> {
                    sent(to)
                    val seen = seenBy?.take(answer.comment?.let { Made(to, it, who) }) ?: false
                    // Seen in the list, it needs no words.
                    if (!seen) mention(DraftNote(if (to == null) R.string.comments_posted else R.string.comments_reply_posted))
                }
            }
        }
    }

    private fun failed(to: ReplyTo?): Int = if (to == null) R.string.comments_post_failed else R.string.comments_reply_failed

    private fun sent(to: ReplyTo?) {
        if (to == null) {
            text = ""
            return
        }
        answers = answers - to.id
        if (replyTo?.id == to.id) replyTo = null
    }

    /** Says [what] over the field where a sheet is open: a toast would cover it, or be under the keyboard. */
    fun mention(what: DraftNote) {
        if (seenBy != null) note = what else tell(what)
    }

    /** [what] was there long enough. */
    fun forget(what: DraftNote) {
        if (note === what) note = null
    }

    private fun say(what: DraftNote) {
        if (seenBy != null) {
            note = what
            return
        }
        // Still in the field the next time, a failure is said there as well.
        note = what.takeIf { it.bad }
        tell(what)
    }

    internal companion object {
        /** Whether what failed with [e] is surely not on YouTube. After a timeout, say, it may be. */
        fun neverArrived(e: Exception): Boolean = when (e) {
            is UnknownHostException, is ConnectException, is NotSignedIn, is OtherAccount, is Unavailable -> true
            is ApiError -> e.status < 500
            else -> false
        }
    }
}

/**
 * The account's likes in one list of comments. A tap shows at once and is taken back when YouTube
 * doesn't take it. A comment has one request on its way at most: taps meanwhile only change what
 * it is to end up as, which is sent after it if it is still another. [act] does a like or unlike,
 * as the account the comment was read as.
 */
@Stable
internal class CommentLikes(private val scope: CoroutineScope, private val act: suspend (action: String, who: Who) -> Unit, private val failed: () -> Unit) {
    private var shown by mutableStateOf<Map<String, Boolean>>(emptyMap())

    /** What YouTube has, where it was changed here. */
    private val known = HashMap<String, Boolean>()
    private val busy = HashSet<String>()

    fun liked(c: Comment): Boolean = shown[c.id] ?: c.liked

    /** How many like it, in YouTube's words; empty for none. */
    fun count(c: Comment): String = if (liked(c)) c.likesLiked.ifEmpty { c.likes } else c.likes

    /** Whether the account can change it. */
    fun can(c: Comment): Boolean = (if (liked(c)) c.unlike else c.like) != null

    /** Likes [c], or takes the like away, as [who], the account it was read as. */
    fun toggle(c: Comment, who: Who) {
        if (!can(c)) return
        shown = shown + (c.id to !liked(c))
        if (!busy.add(c.id)) return
        scope.launch {
            var has = known[c.id] ?: c.liked
            try {
                while (true) {
                    val want = shown[c.id] ?: has
                    if (want == has) break
                    val action = (if (want) c.like else c.unlike) ?: break
                    act(action, who)
                    has = want
                    known[c.id] = has
                }
                busy.remove(c.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                busy.remove(c.id)
                shown = shown + (c.id to has)
                failed()
            }
        }
    }
}

/** Every song's [CommentDraft], and the requests they and the likes make. [epoch] counts up when who is signed in changes. */
internal class CommentDesk(private val api: InnerTube, private val scope: CoroutineScope, epoch: StateFlow<Int>, private val tell: (DraftNote) -> Unit) {
    private val drafts = HashMap<String, CommentDraft>()

    /** Counts up when something wasn't sent, as the account its comments were read as isn't the one signed in: they are to be read again. */
    var outdated by mutableIntStateOf(0)
        private set

    init {
        scope.launch { epoch.drop(1).collect { for (d in drafts.values) d.otherAccount() } }
    }

    fun draft(song: String): CommentDraft {
        drafts.values.removeAll { it.blank && it.watcher == null }
        return drafts.getOrPut(song) { CommentDraft(scope, ::post, tell) }
    }

    /** The likes in one list; [draft]'s sheet says when one fails. */
    fun likes(draft: CommentDraft): CommentLikes =
        CommentLikes(scope, { action, who -> ask { api.likeComment(action, who) } }) { draft.mention(DraftNote(R.string.comments_like_failed, bad = true)) }

    private suspend fun post(params: String, text: String, reply: Boolean, who: Who): PostAnswer =
        ask { if (reply) api.postReply(params, text, who) else api.postComment(params, text, who) }

    private suspend fun <T> ask(send: suspend () -> T): T = try {
        withContext(Dispatchers.IO) { send() }
    } catch (e: OtherAccount) {
        outdated++
        throw e
    }
}
