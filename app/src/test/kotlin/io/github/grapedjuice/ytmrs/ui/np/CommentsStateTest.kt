package io.github.grapedjuice.ytmrs.ui.np

import io.github.grapedjuice.ytmrs.innertube.Comment
import io.github.grapedjuice.ytmrs.innertube.CommentPage
import io.github.grapedjuice.ytmrs.innertube.CommentSource
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Who
import io.github.grapedjuice.ytmrs.ui.Load
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext

class CommentsStateTest {
    private val me = Who("me", null)

    private fun comment(id: String, replies: String = "", token: String? = null) =
        Comment(id, author = "@$id", avatar = null, published = "", text = "", likes = "", replies = replies, repliesToken = token, replyParams = "P-$id")

    private fun page(vararg list: Comment, who: Who? = me) = CommentPage(list.toList(), next = null, top = "TOP", newest = "NEW", create = who?.let { "CREATE" }, who = who)

    private fun answerTo(id: String) = ReplyTo("r", id, "@r", "P", me)

    /** Comments that come when they are told to: [first], and by its token each further page. */
    private class Tube(override val who: Who?, scope: CoroutineScope) : CommentSource {
        var first = CompletableDeferred<CommentPage?>()
        val pages = HashMap<String, CompletableDeferred<CommentPage>>()
        val state = CommentsState({ this }, { null }, Track("song", "Song"), null, scope, CommentLikes(scope, { _, _ -> }) {}, EmptyCoroutineContext)

        override suspend fun first(videoId: String): CommentPage? = first.await()

        override suspend fun more(token: String, replies: Boolean): CommentPage = pages.getOrPut(token) { CompletableDeferred() }.await()
    }

    private suspend fun settle() = repeat(8) { yield() }

    private val CommentsState.ids get() = list.map { it.id }

    @Test
    fun oneWrittenWhileTheyLoadGoesInOnceTheyAreThere() = runBlocking {
        for (theirs in listOf(page(comment("a")), page(comment("a"), comment("n")))) {
            val t = Tube(me, this)
            settle()
            assertFalse(t.state.add(Made(null, comment("n"), me)))
            t.first.complete(theirs)
            settle()
            // Where YouTube's list has it already, it stays there.
            assertEquals(if (theirs.comments.size == 1) listOf("n", "a") else listOf("a", "n"), t.state.ids)
        }
    }

    @Test
    fun oneWrittenWhileTheOrderChangesGoesInOnce() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a")))
        settle()
        t.state.sort(newest = true) {}
        settle()
        assertFalse(t.state.add(Made(null, comment("n"), me)))
        t.pages["NEW"]!!.complete(CommentPage(listOf(comment("b")), null))
        settle()
        assertEquals(listOf("n", "b"), t.state.ids)
        // The next time the list is YouTube's own.
        t.pages["TOP"] = CompletableDeferred(CommentPage(listOf(comment("a")), null))
        t.state.sort(newest = false) {}
        settle()
        assertEquals(listOf("a"), t.state.ids)
        assertFalse(t.state.renewing || t.state.busy)
    }

    @Test
    fun oneWrittenWhileAnOrderFailsGoesIntoTheOldList() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a")))
        settle()
        var failures = 0
        t.state.sort(newest = true) { failures++ }
        settle()
        assertFalse(t.state.add(Made(null, comment("n"), me)))
        t.pages["NEW"]!!.completeExceptionally(IOException())
        settle()
        assertEquals(listOf("n", "a"), t.state.ids)
        assertEquals(1, failures)
        assertFalse(t.state.newest)
    }

    @Test
    fun aReplyShowsInItsThreadOrIsSaidNotTo() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a", replies = "1", token = "R"), comment("b")))
        settle()
        assertTrue(t.state.add(Made(answerTo("a"), comment("n"), me)))
        t.pages["R"] = CompletableDeferred(CommentPage(listOf(comment("old"), comment("n")), null))
        settle()
        val thread = t.state.replies["a"]!!
        assertTrue(thread.open)
        assertEquals(listOf("n", "old"), thread.list.map { it.id })
        assertEquals("2", t.state.list.first().replies)
        assertTrue(t.state.add(Made(answerTo("b"), comment("m"), me)))
        assertEquals("1", t.state.list.last().replies)
        // Its thread isn't in this list.
        assertFalse(t.state.add(Made(answerTo("gone"), comment("x"), me)))
        assertEquals(listOf("a", "b"), t.state.ids)
    }

    @Test
    fun anotherOrderStartsAtItsTopOnceItsCommentsAreIn() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a")))
        settle()
        val before = t.state.reading
        t.state.sort(newest = true) {}
        settle()
        // The one before still shows, where it was.
        assertEquals(before, t.state.reading)
        assertEquals(listOf("a"), t.state.ids)
        t.pages["NEW"]!!.complete(page(comment("b")).copy(next = "NEXT"))
        settle()
        assertEquals(before + 1, t.state.reading)
        assertEquals(listOf("b"), t.state.ids)
        // A further page, or one that doesn't come, leaves the place alone.
        t.pages["NEXT"] = CompletableDeferred(page(comment("c")))
        t.state.more()
        settle()
        t.pages["TOP"] = CompletableDeferred<CommentPage>().apply { completeExceptionally(IOException()) }
        t.state.sort(newest = false) {}
        settle()
        assertEquals(listOf("b", "c"), t.state.ids)
        assertEquals(before + 1, t.state.reading)
    }

    @Test
    fun theCountTakesInWhatIsPosted() = runBlocking {
        val t = Tube(me, this)
        settle()
        t.state.add(Made(null, comment("n"), me))
        t.state.add(Made(null, comment("m"), me))
        // YouTube has one of them already, and counted it.
        t.first.complete(page(comment("n"), comment("a")).copy(count = "48 Comments"))
        settle()
        assertEquals("49 Comments", t.state.count)
        t.state.add(Made(null, comment("o"), me))
        assertEquals("50 Comments", t.state.count)
    }

    @Test
    fun findsAnOpenReplyInTheList() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a", token = "R"), comment("b")))
        settle()
        t.pages["R"] = CompletableDeferred(CommentPage(listOf(comment("x"), comment("y")), null, who = me))
        t.state.toggleReplies(t.state.list.first())
        settle()
        assertEquals(0, t.state.placeOf("a"))
        assertEquals(2, t.state.placeOf("a", "y"))
        assertEquals(3, t.state.placeOf("b"))
        assertNull(t.state.placeOf("a", "gone"))
        assertNull(t.state.placeOf("gone"))
    }

    @Test
    fun oneOfAnotherAccountStaysOut() = runBlocking {
        val t = Tube(me, this)
        settle()
        val other = Who("me", "brand")
        assertFalse(t.state.add(Made(null, comment("early"), other)))
        t.first.complete(page(comment("a")))
        settle()
        assertFalse(t.state.add(Made(null, comment("late"), other)))
        assertEquals(listOf("a"), t.state.ids)
        assertTrue(t.state.add(Made(null, comment("n"), me)))
        assertEquals(listOf("n", "a"), t.state.ids)
        assertEquals("n", t.state.goTo)
    }

    @Test
    fun whatWasReadSignedOutCanBeAskedForAgain() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a"), who = null))
        settle()
        assertTrue(t.state.refused)
        assertNull(t.state.create)
        assertEquals(me, t.state.who)
        // It fails: what showed stays, and it can be asked for once more.
        t.first = CompletableDeferred()
        t.state.again()
        settle()
        assertTrue(t.state.renewing)
        assertEquals(Load.Ready(true), t.state.load)
        assertEquals(listOf("a"), t.state.ids)
        t.first.completeExceptionally(IOException())
        settle()
        assertTrue(t.state.refused && !t.state.renewing)
        assertEquals(listOf("a"), t.state.ids)
        t.first = CompletableDeferred(page(comment("b")))
        t.state.again()
        settle()
        assertFalse(t.state.refused)
        assertEquals("CREATE", t.state.create)
        assertEquals(listOf("b"), t.state.ids)
    }

    @Test
    fun anAccountThatCantCommentIsNoRefusal() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a")).copy(create = null))
        settle()
        assertFalse(t.state.refused)
        assertTrue(t.state.cant)
        val out = Tube(null, this)
        out.first.complete(page(comment("a"), who = null))
        settle()
        assertFalse(out.state.refused || out.state.cant)
        assertNull(out.state.who)
        // Signed out, a further page is as good as the first.
        out.pages["NEW"] = CompletableDeferred(page(comment("b"), who = null))
        out.state.sort(newest = true) {}
        settle()
        assertFalse(out.state.refused)
    }

    @Test
    fun aLaterPageThatCameSignedOutCanBeAskedForAgain() = runBlocking {
        val theirs = page(comment("x"), who = null)
        for (way in listOf("sort", "more", "replies")) {
            val t = Tube(me, this)
            t.first.complete(page(comment("a", replies = "1", token = "R")).copy(next = "NEXT"))
            settle()
            assertFalse(t.state.refused)
            for (token in listOf("NEW", "NEXT", "R")) t.pages[token] = CompletableDeferred(theirs)
            when (way) {
                "sort" -> t.state.sort(newest = true) {}
                "more" -> t.state.more()
                else -> t.state.toggleReplies(t.state.list.first())
            }
            settle()
            assertTrue(way, t.state.refused)
            // What the account got stays as it is: it can still write.
            assertEquals("CREATE", t.state.create)
            assertFalse(t.state.cant)
            t.first = CompletableDeferred(page(comment("a")))
            t.state.again()
            settle()
            assertFalse(way, t.state.refused)
        }
    }

    @Test
    fun aBlankLastPageIsTheEnd() = runBlocking {
        val t = Tube(me, this)
        t.first.complete(page(comment("a")).copy(next = "NEXT"))
        settle()
        t.pages["NEXT"] = CompletableDeferred(CommentPage(emptyList(), null, who = me))
        t.state.more()
        settle()
        assertEquals(listOf("a"), t.state.ids)
        assertNull(t.state.next)
        assertFalse(t.state.refused || t.state.failed || t.state.busy)
        // An order with nothing in it doesn't take the list away.
        var failures = 0
        t.pages["NEW"] = CompletableDeferred(CommentPage(emptyList(), null, who = me))
        t.state.sort(newest = true) { failures++ }
        settle()
        assertEquals(1, failures)
        assertEquals(listOf("a"), t.state.ids)
    }
}
