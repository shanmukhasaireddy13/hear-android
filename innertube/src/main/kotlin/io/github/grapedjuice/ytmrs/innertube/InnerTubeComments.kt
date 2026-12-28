package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.IOException
import java.io.InterruptedIOException

/** A comment on a song or video, or a reply to one. */
data class Comment(
    val id: String,
    /** The writer's handle ("@name"). */
    val author: String,
    val avatar: String?,
    /** When, in words ("2 weeks ago"). */
    val published: String,
    val text: String,
    /** How many liked it, as YouTube writes it ("1.2K"); empty for none. */
    val likes: String,
    /** How many replies, the same way. */
    val replies: String,
    /** Written by the channel the video is on. */
    val creator: Boolean = false,
    /** The channel gave it a heart. */
    val hearted: Boolean = false,
    /** Loads its replies ([CommentSource.more]). */
    val repliesToken: String? = null,
    /** The account likes it. */
    val liked: Boolean = false,
    /** [likes] as it is with the account's like. */
    val likesLiked: String = "",
    /** Likes it ([likeComment]); null where the account can't, and signed out. */
    val like: String? = null,
    /** Takes the like away, the same way. */
    val unlike: String? = null,
    /** Answers it ([postReply]); null where the account can't, and signed out. */
    val replyParams: String? = null,
)

/** One page of comments, or of a comment's replies. */
data class CommentPage(
    val comments: List<Comment>,
    /** Loads the page after it. */
    val next: String?,
    /** How many there are in all, in words; on the first page. */
    val count: String? = null,
    /** Load the list in the other orders; on the first page. */
    val top: String? = null,
    val newest: String? = null,
    /** Writes a new comment ([postComment]); on the first page, null where the account can't, and signed out. */
    val create: String? = null,
    /** The account it was read as; null when it was read signed out. */
    val who: Who? = null,
) {
    /** Nothing at all was in the answer, not even that there are no comments. */
    internal val blank: Boolean get() = comments.isEmpty() && next == null && count == null && create == null
}

/** What became of a comment or a reply that was sent. */
sealed interface PostAnswer {
    /** It is on YouTube; [comment] is null when it did not come back in a form that can be read. */
    data class Done(val comment: Comment?) : PostAnswer

    /** YouTube took it but doesn't show it, which may be until someone reviewed it; [words] are YouTube's own. */
    data class Held(val words: String?) : PostAnswer

    /** YouTube didn't take it; [words] are YouTube's own. */
    data class Refused(val words: String?) : PostAnswer

    /** The answer doesn't tell: it may be on YouTube. */
    data object Unclear : PostAnswer
}

/** The account and channel signed in now; null signed out. */
val InnerTube.who: Who? get() = account?.who

/** Where one list of comments is read from. */
interface CommentSource {
    /** The account it is read as, and the only one that may act on what is read; null signed out. */
    val who: Who?

    /** The first comments on [videoId], the top ones first; null when comments are turned off there. */
    suspend fun first(videoId: String): CommentPage?

    /** The comments behind [token]: a further page, another order, or a comment's [replies]. */
    suspend fun more(token: String, replies: Boolean = false): CommentPage
}

/**
 * Reads comments as the account [who], since only then YouTube says how to like, answer and write
 * them. When the account doesn't get the first page, it is read signed out, and so is everything
 * after it. A later page it doesn't get is the only one read so. [CommentPage.who] says which it was.
 */
class CommentReader(private val api: InnerTube, override val who: Who?) : CommentSource {
    /** The account didn't get the first page. */
    @Volatile private var refused = false

    override suspend fun first(videoId: String): CommentPage? {
        val ask = buildJsonObject { put("videoId", videoId) }
        // Without a token it may be that comments are off: signed out it shows.
        val own = asAccount(onRefused = { refused = true }) { who ->
            CommentParse.firstToken(read(who, ask))?.let { CommentParse.page(read(who, CommentParse.behind(it))) }
        }
        if (own?.blank == false) return own
        if (own != null) refused = true
        val token = CommentParse.firstToken(api.callSignedOut("next", ask)) ?: return null
        refused = true
        return CommentParse.page(api.callSignedOut("next", CommentParse.behind(token)))
    }

    override suspend fun more(token: String, replies: Boolean): CommentPage {
        val ask = CommentParse.behind(token)
        // One with nothing in it is the end, not a refusal.
        return asAccount { who -> CommentParse.page(read(who, ask, later = true), replies) }
            ?: CommentParse.page(api.callSignedOut("next", ask), replies)
    }

    /**
     * Asks as [who], and once more after a timeout. A [later] page is also asked for once more when
     * YouTube turned it down, which it often takes back: the list has the account's comments already.
     */
    private suspend fun read(who: Who, ask: JsonObject, later: Boolean = false): JsonObject {
        suspend fun once() = api.tryAsWho(who, "next", ask, once = false)
        val v = try {
            once()
        } catch (e: IOException) {
            val again = e is InterruptedIOException || (later && e is ApiError && (e.status == 400 || e.status == 403 || e.status == 429))
            if (!again) throw e
            delay(AGAIN_MS)
            once()
        }
        // Cookies that don't sign in any more get what anyone gets.
        if (AccountParse.loggedOut(v)) throw NotSignedIn()
        return v
    }

    /** What [ask] gets as the account; null without one, when it gets no page, and when YouTube refuses it, now ([onRefused]) or on the first page. */
    private suspend fun asAccount(onRefused: () -> Unit = {}, ask: suspend (Who) -> CommentPage?): CommentPage? {
        val by = who?.takeUnless { refused } ?: return null
        try {
            return ask(by)?.copy(who = by)
        } catch (_: ApiError) {
        } catch (_: NotSignedIn) {
        } catch (_: IllegalArgumentException) {
            // Not JSON, or not the JSON it should be.
        }
        onRefused()
        return null
    }

    private companion object {
        const val AGAIN_MS = 500L
    }
}

/**
 * Writes [text] under the video [params] came from ([CommentPage.create]). Sent one time, whatever
 * happens, and only as [who], the account that got them: fails with [OtherAccount] otherwise.
 */
suspend fun InnerTube.postComment(params: String, text: String, who: Who): PostAnswer =
    CommentParse.posted(tryAsWho(who, "comment/create_comment", CommentParse.commentBody(params, text), once = true))

/** Answers the comment [params] came from ([Comment.replyParams]). Sent as [postComment] is. */
suspend fun InnerTube.postReply(params: String, text: String, who: Who): PostAnswer =
    CommentParse.posted(tryAsWho(who, "comment/create_comment_reply", CommentParse.replyBody(params, text), once = true))

/** Does [action], a comment's [Comment.like] or [Comment.unlike], only as [who], the account that got it. Throws when YouTube turns it down. */
suspend fun InnerTube.likeComment(action: String, who: Who) {
    val v = callAsWho(who, "comment/perform_comment_action", CommentParse.actionBody(action))
    if (CommentParse.refused(v)) throw IOException("YouTube turned the like down")
}

/** The official music video of [song], by a signed-out search; only a sure match counts. */
suspend fun InnerTube.videoOf(song: Track): Track? {
    val artist = song.artists.firstOrNull() ?: return null
    if (song.duration == null || song.video) return null
    val hits = videosNamed("${song.title} ${artist.name}")
    return hits.take(5).firstOrNull { it.musicVideo && SongMatch.sameSong(it, song) }
}

/** Reads comments out of YouTube's answers: threads point by key at entities sent beside them. Makes the requests' bodies too. */
internal object CommentParse {
    fun behind(token: String): JsonObject = buildJsonObject { put("continuation", token) }

    fun commentBody(params: String, text: String): JsonObject = buildJsonObject {
        put("createCommentParams", params)
        put("commentText", text)
    }

    fun replyBody(params: String, text: String): JsonObject = buildJsonObject {
        put("createReplyParams", params)
        put("commentText", text)
    }

    fun actionBody(action: String): JsonObject = buildJsonObject { putJsonArray("actions") { add(action) } }

    /** Reads the answer to a comment or a reply: the new one comes back under `actions`, as the lists have them. */
    fun posted(v: JsonElement?): PostAnswer {
        val created = v["actions"].items.flatMap { a -> listOf(a["createCommentAction"], a["createCommentReplyAction"]) }.filter { !it.isNull }
        if (created.isNotEmpty()) {
            val made = created.flatMap { a -> a["contents"].let { c -> c.items.ifEmpty { listOfNotNull(c.takeIf { it is JsonObject }) } } }
            val out = ArrayList<Comment>()
            read(made, entities(v), reply = true, out)
            return PostAnswer.Done(out.firstOrNull())
        }
        val statuses = statuses(v)
        return when {
            statuses.any { !it.contains("SUCCEEDED") } -> PostAnswer.Refused(said(v))
            statuses.isNotEmpty() -> PostAnswer.Held(said(v))
            // Only a status says yes or no: a dialog alone, or nothing at all, doesn't.
            else -> PostAnswer.Unclear
        }
    }

    /** Whether the answer to an action says no: with a status, or with a message where the status should be. */
    fun refused(v: JsonElement?): Boolean {
        val statuses = statuses(v)
        return if (statuses.isEmpty()) !popup(v).isNull else statuses.any { !it.contains("SUCCEEDED") }
    }

    private fun statuses(v: JsonElement?): List<String> =
        (listOf(v["status"], v["actionResult"]["status"]) + v["actionResults"].items.map { it["status"] }).mapNotNull { it.str }

    private fun popup(v: JsonElement?): JsonElement? = AccountParse.findKey(v, "openPopupAction")["popup"]

    /** What YouTube says about it: beside the status, or in the dialog or message it answered with. */
    private fun said(v: JsonElement?): String? {
        words(v["actionResult"]["feedbackText"])?.let { return it }
        val popup = popup(v) ?: return null
        return listOf("dialogMessages", "responseText", "message", "title").firstNotNullOfOrNull { words(AccountParse.findKey(popup, it)) }
    }

    private fun words(t: JsonElement?): String? {
        val s = when (t) {
            is JsonArray -> t.mapNotNull { words(it) }.joinToString(" ")
            is JsonObject -> t["simpleText"].str ?: t["content"].str ?: t["runs"].items.joinToString("") { it["text"].str.orEmpty() }
            else -> t.str.orEmpty()
        }
        return s.trim().ifEmpty { null }
    }

    private fun entities(v: JsonElement?): Map<String, JsonElement?> =
        v["frameworkUpdates"]["entityBatchUpdate"]["mutations"].items.mapNotNull { m -> m["entityKey"].str?.let { it to m["payload"] } }.toMap()

    /** The token of the first page, on the Comments tab of a `next` answer. */
    fun firstToken(watch: JsonElement?): String? {
        val tabs = watch["contents"]["singleColumnMusicWatchNextResultsRenderer"]["tabbedRenderer"]["watchNextTabbedResultsRenderer"]["tabs"].items
            .map { it["tabRenderer"] }
        // By its title in English; in another language by what it holds: Up next holds the queue,
        // Lyrics and Related are pages of their own, Comments a list loaded later.
        val tab = tabs.firstOrNull { it["title"].str == "Comments" } ?: tabs.firstOrNull { !it["content"]["sectionListRenderer"].isNull }
        return first(tab["content"], "continuation")
    }

    /** One page in [v]; with [replies] it is the replies to a comment. */
    fun page(v: JsonElement?, replies: Boolean = false): CommentPage {
        val items = v["onResponseReceivedEndpoints"].items.flatMap {
            it["reloadContinuationItemsCommand"]["continuationItems"].items + it["appendContinuationItemsAction"]["continuationItems"].items
        }
        val header = items.map { it["commentsHeaderRenderer"] }.firstOrNull { !it.isNull }
        val orders = header["sortMenu"]["sortFilterSubMenuRenderer"]["subMenuItems"].items.map { first(it["continuation"], "continuation") ?: first(it["serviceEndpoint"], "token") }
        val out = ArrayList<Comment>()
        read(items, entities(v), reply = replies, out)
        return CommentPage(
            comments = out.distinctBy { it.id },
            next = items.firstNotNullOfOrNull { token(it["continuationItemRenderer"]) },
            count = header["countText"]["runs"].items.joinToString("") { it["text"].str.orEmpty() }.ifEmpty { null },
            top = orders.getOrNull(0),
            newest = orders.getOrNull(1),
            create = first(header["createRenderer"], "createCommentParams"),
        )
    }

    /** A thread keeps its replies behind a token; a reply's own replies come inline, one level down. */
    private fun read(items: List<JsonElement>, entities: Map<String, JsonElement?>, reply: Boolean, out: MutableList<Comment>) {
        for (item in items) {
            val thread = item["commentThreadRenderer"]
            if (!thread.isNull) {
                val subs = thread["replies"]["commentRepliesRenderer"].let { r -> r["subThreads"].items.ifEmpty { r["contents"].items } }
                val token = if (reply) null else subs.firstNotNullOfOrNull { token(it["continuationItemRenderer"]) }
                comment(thread["commentViewModel"], entities, token)?.let { out += it }
                if (reply) read(subs, entities, reply = true, out)
            } else if (!item["commentViewModel"].isNull) {
                comment(item["commentViewModel"], entities, null)?.let { out += it }
            }
        }
    }

    private fun comment(model: JsonElement?, entities: Map<String, JsonElement?>, repliesToken: String?): Comment? {
        val vm = model["commentViewModel"].takeUnless { it.isNull } ?: model
        val id = vm["commentId"].str ?: return null
        val e = entities[vm["commentKey"].str]["commentEntityPayload"].takeUnless { it.isNull } ?: return null
        val state = entities[vm["toolbarStateKey"].str]["engagementToolbarStateEntityPayload"]
        // Signed out its commands lead to the sign-in; signed in they say what to send.
        val surface = entities[vm["toolbarSurfaceKey"].str]["engagementToolbarSurfaceEntityPayload"]
        fun action(command: String) = surface[command]["innertubeCommand"]["performCommentActionEndpoint"]["action"].str
        val toolbar = e["toolbar"]
        return Comment(
            id = id,
            author = e["author"]["displayName"].str.orEmpty(),
            avatar = e["author"]["avatarThumbnailUrl"].str?.takeIf { it.isNotEmpty() },
            published = e["properties"]["publishedTime"].str.orEmpty(),
            text = e["properties"]["content"]["content"].str.orEmpty().trimStart('\u200b').trim(),
            likes = count(toolbar["likeCountNotliked"]),
            replies = count(toolbar["replyCount"]),
            creator = e["author"]["isCreator"].bool == true,
            hearted = state["heartState"].str == "TOOLBAR_HEART_STATE_HEARTED",
            repliesToken = repliesToken,
            liked = state["likeState"].str == "TOOLBAR_LIKE_STATE_LIKED",
            likesLiked = count(toolbar["likeCountLiked"]),
            like = action("likeCommand"),
            unlike = action("unlikeCommand"),
            replyParams = first(surface["replyCommand"], "createReplyParams"),
        )
    }

    /** A count in YouTube's words; empty for none. */
    private fun count(v: JsonElement?): String = v.str.orEmpty().trim().takeIf { it != "0" }.orEmpty()

    private fun token(r: JsonElement?): String? =
        r["continuationEndpoint"]["continuationCommand"]["token"].str ?: r["button"]["buttonRenderer"]["command"]["continuationCommand"]["token"].str

    /** The first string under [key], anywhere in [v]. */
    private fun first(v: JsonElement?, key: String): String? = when (v) {
        is JsonObject -> v[key].str ?: v.values.firstNotNullOfOrNull { first(it, key) }
        is JsonArray -> v.firstNotNullOfOrNull { first(it, key) }
        else -> null
    }
}

/** Times written in a text ("1:23", "at 1:02:03"), to jump there. */
object TextTimes {
    class At(val range: IntRange, val seconds: Int)

    private val pattern = Regex("(?<![\\d:.])(?:(\\d{1,2}):)?(\\d{1,3}):([0-5]\\d)(?![\\d:])")

    /** The times in [text] that are within [length] seconds (any, when it is not known). */
    fun find(text: String, length: Int?): List<At> = pattern.findAll(text).mapNotNull { m ->
        val (h, min, s) = m.destructured
        val minutes = min.toInt()
        // With hours, the minutes go up to 59.
        if (h.isNotEmpty() && minutes > 59) return@mapNotNull null
        val at = (h.toIntOrNull() ?: 0) * 3600 + minutes * 60 + s.toInt()
        if (length == null || at < length) At(m.range, at) else null
    }.toList()
}
