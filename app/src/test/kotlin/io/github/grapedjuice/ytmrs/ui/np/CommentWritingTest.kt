package io.github.grapedjuice.ytmrs.ui.np

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.ApiError
import io.github.grapedjuice.ytmrs.innertube.Comment
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.OtherAccount
import io.github.grapedjuice.ytmrs.innertube.PostAnswer
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class CommentWritingTest {
    private val me = Who("me", null)

    private fun comment(id: String, liked: Boolean = false, replyParams: String? = "P-$id") = Comment(
        id, author = "@$id", avatar = null, published = "", text = "", likes = "3", replies = "",
        liked = liked, likesLiked = "4", like = "like-$id", unlike = "unlike-$id", replyParams = replyParams,
    )

    /** A YouTube that answers when it is told to. */
    private class Tube(scope: CoroutineScope) {
        val sent = ArrayList<Triple<String, String, Boolean>>()
        val by = ArrayList<Who>()
        val told = ArrayList<DraftNote>()
        var answer = CompletableDeferred<PostAnswer>()
        val draft = CommentDraft(scope, { params, text, reply, who -> sent += Triple(params, text, reply); by += who; answer.await() }) { told += it }
    }

    private suspend fun settle() = repeat(5) { yield() }

    @Test
    fun aCommentIsSentOnceAndLeavesTheFieldOnceItIsThere() = runBlocking {
        val t = Tube(this)
        val d = t.draft
        val made = ArrayList<Made?>()
        d.watcher = CommentWatcher { made += it; true }
        assertFalse(d.ready)
        d.write("  \n ")
        assertFalse(d.ready)
        d.write(" hello ")
        // A double tap.
        d.send("CREATE", me)
        d.send("CREATE", me)
        settle()
        d.send("CREATE", me)
        assertEquals(listOf(Triple("CREATE", "hello", false)), t.sent)
        assertTrue(d.sending && !d.ready)
        // What is on its way can't be changed.
        d.write("other")
        assertEquals(" hello ", d.shown)
        t.answer.complete(PostAnswer.Done(comment("n")))
        settle()
        assertEquals("", d.shown)
        assertFalse(d.sending)
        assertEquals(listOf(Made(null, comment("n"), me)), made)
        assertNull(d.note)
        assertTrue(t.told.isEmpty())
    }

    @Test
    fun aFailedOneStaysInTheFieldAndIsNotSentAgainByItself() = runBlocking {
        for ((failure, words) in listOf(
            UnknownHostException() to R.string.comments_post_failed,
            ApiError(403, "") to R.string.comments_post_failed,
            OtherAccount() to R.string.comments_post_failed,
            ApiError(500, "") to R.string.comments_unsure,
            SocketTimeoutException() to R.string.comments_unsure,
        )) {
            val t = Tube(this)
            t.draft.watcher = CommentWatcher { true }
            t.draft.write("hello")
            t.draft.send("CREATE", me)
            t.answer.completeExceptionally(failure)
            settle()
            assertEquals(1, t.sent.size)
            assertEquals("hello", t.draft.shown)
            assertEquals(DraftNote(words, bad = true), t.draft.note)
            assertTrue(t.draft.ready)
            t.draft.write("hello!")
            assertNull(t.draft.note)
        }
    }

    @Test
    fun aRefusedOneStaysAndAHeldOneGoes() = runBlocking {
        val no = Tube(this)
        no.draft.watcher = CommentWatcher { true }
        no.draft.write("hello")
        no.draft.send("CREATE", me)
        no.answer.complete(PostAnswer.Refused("Keep it friendly"))
        settle()
        assertEquals("hello", no.draft.shown)
        assertEquals("Keep it friendly", no.draft.note?.words)
        val held = Tube(this)
        held.draft.watcher = CommentWatcher { true }
        held.draft.write("hello")
        held.draft.send("CREATE", me)
        held.answer.complete(PostAnswer.Held(null))
        settle()
        assertEquals("", held.draft.shown)
        assertEquals(DraftNote(R.string.comments_held), held.draft.note)
    }

    @Test
    fun withTheSheetClosedItSaysHowItWent() = runBlocking {
        val t = Tube(this)
        t.draft.write("hello")
        t.draft.send("CREATE", me)
        t.answer.complete(PostAnswer.Done(comment("n")))
        settle()
        assertEquals(listOf(DraftNote(R.string.comments_posted)), t.told)
        assertNull(t.draft.note)
        t.answer = CompletableDeferred()
        t.draft.write("again")
        t.draft.send("CREATE", me)
        t.answer.completeExceptionally(UnknownHostException())
        settle()
        assertEquals(DraftNote(R.string.comments_post_failed, bad = true), t.told.last())
        // Still in the field the next time, with the reason.
        assertEquals("again", t.draft.shown)
        assertEquals(t.told.last(), t.draft.note)
    }

    @Test
    fun postedButNotInTheListItIsSaid() = runBlocking {
        val t = Tube(this)
        t.draft.watcher = CommentWatcher { false }
        t.draft.write("hello")
        t.draft.send("CREATE", me)
        t.answer.complete(PostAnswer.Done(comment("n")))
        settle()
        // Over the field while the sheet is open, not in a toast behind the keyboard.
        val posted = t.draft.note!!
        assertEquals(DraftNote(R.string.comments_posted), posted)
        assertTrue(posted.brief)
        t.draft.answer(comment("a").replyIn(comment("a"), me)!!)
        t.draft.write("hi")
        t.draft.send("CREATE", me)
        settle()
        assertEquals(DraftNote(R.string.comments_reply_posted), t.draft.note)
        assertTrue(t.told.isEmpty())
        // The one before has gone already.
        t.draft.forget(posted)
        assertEquals(DraftNote(R.string.comments_reply_posted), t.draft.note)
        t.draft.forget(t.draft.note!!)
        assertNull(t.draft.note)
        // With the sheet closed it is a toast, and isn't there the next time.
        t.draft.watcher = null
        t.draft.mention(DraftNote(R.string.comments_like_failed, bad = true))
        assertEquals(listOf(DraftNote(R.string.comments_like_failed, bad = true)), t.told)
        assertNull(t.draft.note)
    }

    @Test
    fun aSheetThatIsClosingSeesNothing() = runBlocking {
        val answers = listOf(
            PostAnswer.Done(comment("n")) to DraftNote(R.string.comments_posted),
            PostAnswer.Held(null) to DraftNote(R.string.comments_held),
            PostAnswer.Refused("No") to DraftNote(R.string.comments_post_failed, "No", bad = true),
            PostAnswer.Unclear to DraftNote(R.string.comments_unsure, bad = true),
        )
        for ((answer, words) in answers) {
            val t = Tube(this)
            var up = true
            var taken = 0
            t.draft.watcher = CommentWatcher({ up }) { taken++; true }
            t.draft.write("hello")
            t.draft.send("CREATE", me)
            settle()
            // It still slides away as the answer comes.
            up = false
            t.answer.complete(answer)
            settle()
            assertEquals(0, taken)
            assertEquals(listOf(words), t.told)
            // A failure is said in the field the next time as well.
            assertEquals(words.takeIf { it.bad }, t.draft.note)
            val like = DraftNote(R.string.comments_like_failed, bad = true)
            t.draft.mention(like)
            assertEquals(like, t.told.last())
            // One that stays up after all sees again.
            up = true
            t.draft.mention(like)
            assertEquals(like, t.draft.note)
            assertEquals(2, t.told.size)
        }
    }

    @Test
    fun anUnclearAnswerKeepsTheText() = runBlocking {
        val t = Tube(this)
        t.draft.watcher = CommentWatcher { true }
        t.draft.write("hello")
        t.draft.send("CREATE", me)
        t.answer.complete(PostAnswer.Unclear)
        settle()
        assertEquals("hello", t.draft.shown)
        assertEquals(DraftNote(R.string.comments_unsure, bad = true), t.draft.note)
    }

    @Test
    fun aSwitchedAccountEndsTheReplyOnceItIsThrough() = runBlocking {
        val to = comment("a").replyIn(comment("a"), me)!!
        for (answer in listOf(Result.success(PostAnswer.Done(comment("n"))), Result.failure(UnknownHostException()))) {
            val t = Tube(this)
            val made = ArrayList<Made?>()
            t.draft.watcher = CommentWatcher { made += it; false }
            t.draft.answer(to)
            t.draft.write("hi")
            t.draft.send(null, null)
            settle()
            t.draft.otherAccount()
            assertEquals(to, t.draft.replyTo)
            if (answer.isSuccess) t.answer.complete(answer.getOrThrow()) else t.answer.completeExceptionally(answer.exceptionOrNull()!!)
            settle()
            // It was sent as the one who wrote it, and says so to the list.
            assertEquals(listOf(me), t.by)
            assertNull(t.draft.replyTo)
            assertFalse(t.draft.sending)
            assertEquals(if (answer.isSuccess) listOf(Made(to, comment("n"), me)) else emptyList<Made>(), made)
            t.draft.answer(to)
            assertEquals(if (answer.isSuccess) "" else "hi", t.draft.shown)
        }
        // With nothing on its way it goes at once.
        val t = Tube(this)
        t.draft.answer(to)
        t.draft.otherAccount()
        assertNull(t.draft.replyTo)
    }

    @Test
    fun queuedLikesGoOutAsTheOneWhoTapped() = runBlocking {
        val by = ArrayList<Who>()
        val gate = CompletableDeferred<Unit>()
        var failures = 0
        val likes = CommentLikes(this, { _, who -> if (by.isNotEmpty()) throw OtherAccount(); by += who; gate.await() }) { failures++ }
        val c = comment("a")
        likes.toggle(c, me)
        settle()
        likes.toggle(c, me)
        gate.complete(Unit)
        settle()
        // The second one was not sent: what YouTube has shows again.
        assertEquals(listOf(me), by)
        assertTrue(likes.liked(c))
        assertEquals(1, failures)
    }

    @Test
    fun whereNothingCanBeWrittenNothingIsSent() = runBlocking {
        val t = Tube(this)
        t.draft.write("hello")
        t.draft.send(null, me)
        t.draft.send("CREATE", null)
        settle()
        assertTrue(t.sent.isEmpty() && !t.draft.sending)
    }

    @Test
    fun aReplyToAReplyGoesToItsThreadByName() = runBlocking {
        val top = comment("a")
        val to = comment("b").replyIn(top, me)!!
        assertEquals(ReplyTo("b", "a", "@b", "P-b", me, "@b "), to)
        assertEquals(ReplyTo("a", "a", "@a", "P-a", me), top.replyIn(top, me))
        assertEquals("P-a", comment("b", replyParams = null).replyIn(top, me)?.params)
        assertNull(comment("b").replyIn(top, null))
        assertNull(comment("b", replyParams = null).replyIn(comment("a", replyParams = null), me))

        val t = Tube(this)
        val d = t.draft
        d.write("a new one")
        d.answer(to)
        assertEquals("@b ", d.shown)
        // The name alone is no answer.
        assertFalse(d.ready)
        d.write("@b yes")
        // Another comment's answer, or none, doesn't lose it.
        d.answer(top.replyIn(top, me)!!)
        assertEquals("", d.shown)
        d.leaveReply()
        assertEquals("a new one", d.shown)
        d.answer(to)
        assertEquals("@b yes", d.shown)
        d.send("CREATE", me)
        d.leaveReply()
        assertEquals(to, d.replyTo)
        t.answer.complete(PostAnswer.Done(null))
        settle()
        assertEquals(listOf(Triple("P-b", "@b yes", true)), t.sent)
        assertNull(d.replyTo)
        assertEquals("a new one", d.shown)
        d.answer(to)
        assertEquals("@b ", d.shown)
    }

    @Test
    fun aSongsDraftIsKept() = runBlocking {
        val work = launch {
            val desk = CommentDesk(InnerTube(), this, MutableStateFlow(0)) {}
            desk.draft("one").write("hello")
            desk.draft("two")
            assertEquals("hello", desk.draft("one").shown)
            assertEquals("", desk.draft("two").shown)
        }
        settle()
        // It listens for another account as long as the app runs.
        work.cancel()
    }

    @Test
    fun aLikeShowsAtOnceAndGoesBackWhenItFails() = runBlocking {
        val sent = ArrayList<String>()
        var gate = CompletableDeferred<Unit>()
        var failures = 0
        val likes = CommentLikes(this, { action, _ -> sent += action; gate.await() }) { failures++ }
        val c = comment("a")
        assertEquals("3", likes.count(c))
        likes.toggle(c, me)
        assertTrue(likes.liked(c))
        assertEquals("4", likes.count(c))
        settle()
        gate.completeExceptionally(java.io.IOException())
        settle()
        assertFalse(likes.liked(c))
        assertEquals(1, failures)
        assertEquals(listOf("like-a"), sent)
        // It can be tried again.
        gate = CompletableDeferred(Unit)
        likes.toggle(c, me)
        settle()
        assertTrue(likes.liked(c))
        assertEquals(listOf("like-a", "like-a"), sent)
    }

    @Test
    fun quickTapsEndWhereTheLastOneSaid() = runBlocking {
        val sent = ArrayList<String>()
        val gate = CompletableDeferred<Unit>()
        val likes = CommentLikes(this, { action, _ -> sent += action; gate.await() }) {}
        val c = comment("a", liked = true)
        likes.toggle(c, me)
        settle()
        likes.toggle(c, me)
        likes.toggle(c, me)
        likes.toggle(c, me)
        assertEquals(listOf("unlike-a"), sent)
        gate.complete(Unit)
        settle()
        assertTrue(likes.liked(c))
        assertEquals(listOf("unlike-a", "like-a"), sent)
    }

    @Test
    fun aLikeTheAccountCantGiveDoesNothing() = runBlocking {
        val likes = CommentLikes(this, { _, _ -> error("nothing to send") }) {}
        val c = comment("a").copy(like = null)
        likes.toggle(c, me)
        settle()
        assertFalse(likes.can(c) || likes.liked(c))
    }

    @Test
    fun aCountGoesUpWhereItIsAWholeOne() {
        assertEquals("1", CommentsState.oneMore(""))
        assertEquals("12", CommentsState.oneMore("11"))
        assertEquals("999", CommentsState.oneMore("999"))
        assertEquals("1.2K", CommentsState.oneMore("1.2K"))
    }

    @Test
    fun theCountOverTheListGoesUpWhereItIsExact() {
        for ((count, more) in listOf(
            "48 Comments" to "49 Comments",
            "0 Comments" to "1 Comment",
            "1 Comment" to "2 Comments",
            "999 Comments" to "1,000 Comments",
            "1,204 Comments" to "1,205 Comments",
            "1,234,999 Comments" to "1,235,000 Comments",
            "1.204 Kommentare" to "1.205 Kommentare",
            "1\u202f204 commentaires" to "1\u202f205 commentaires",
            "48" to "49",
        )) assertEquals(more, CommentsState.oneMoreInAll(count))
        for (count in listOf("1.2K Comments", "12K Comments", "1,2 Tsd. Kommentare", "12 mil comentarios", "3 k commentaires", "1.2\u4e07", "Comments")) {
            assertEquals(count, CommentsState.oneMoreInAll(count))
        }
    }
}
