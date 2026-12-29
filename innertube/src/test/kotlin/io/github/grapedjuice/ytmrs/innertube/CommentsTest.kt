package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.Collections

class CommentsTest {
    private fun json(s: String) = InnerTube.json.parseToJsonElement(s)

    private fun entity(id: String, text: String, extra: String = "", likes: String = "12", replies: String = "") =
        """{"entityKey":"k-$id","payload":{"commentEntityPayload":{"author":{"displayName":"@$id","avatarThumbnailUrl":"https://yt3.ggpht.com/$id"$extra},
        "properties":{"content":{"content":"$text"},"publishedTime":"2 weeks ago"},"toolbar":{"likeCountNotliked":"$likes","replyCount":"$replies"}}}}"""

    private fun model(id: String) = """{"commentViewModel":{"commentId":"$id","commentKey":"k-$id","toolbarStateKey":"s-$id"}}"""

    @Test
    fun findsTheCommentsTab() {
        fun watch(tab: String) = json(
            """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
            {"tabRenderer":{"title":"Up next","content":{"musicQueueRenderer":{}}}},{"tabRenderer":{"title":"Lyrics","endpoint":{"browseEndpoint":{"browseId":"MPLYx"}}}},$tab]}}}}}""",
        )
        val list = """"content":{"sectionListRenderer":{"continuations":[{"reloadContinuationData":{"continuation":"TOKEN"}}]}}"""
        assertEquals("TOKEN", CommentParse.firstToken(watch("""{"tabRenderer":{"title":"Comments",$list}}""")))
        assertEquals("TOKEN", CommentParse.firstToken(watch("""{"tabRenderer":{"title":"Kommentare",$list}}""")))
        // Turned off: the tab holds only a message.
        assertNull(CommentParse.firstToken(watch("""{"tabRenderer":{"title":"Comments","content":{"messageRenderer":{}}}}""")))
    }

    @Test
    fun readsAFirstPage() {
        val p = CommentParse.page(
            json(
                """{"onResponseReceivedEndpoints":[
                {"reloadContinuationItemsCommand":{"continuationItems":[{"commentsHeaderRenderer":{"countText":{"runs":[{"text":"1,204"},{"text":" Comments"}]},
                "sortMenu":{"sortFilterSubMenuRenderer":{"subMenuItems":[{"serviceEndpoint":{"continuationCommand":{"token":"TOP"}}},{"serviceEndpoint":{"continuationCommand":{"token":"NEW"}}}]}}}}]}},
                {"reloadContinuationItemsCommand":{"continuationItems":[
                {"commentThreadRenderer":{"commentViewModel":${model("a")},"replies":{"commentRepliesRenderer":{"subThreads":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"R-A"}}}}]}}}},
                {"commentThreadRenderer":{"commentViewModel":${model("b")}}},
                {"commentThreadRenderer":{"commentViewModel":${model("gone")}}},
                {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"PAGE2"}}}}]}}],
                "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity("a", "best part 1:23", replies = "3")},${entity("b", "ok", ",\"isCreator\":true", likes = "0")},
                {"entityKey":"s-a","payload":{"engagementToolbarStateEntityPayload":{"heartState":"TOOLBAR_HEART_STATE_HEARTED"}}}]}}}""",
            ),
        )
        assertEquals("1,204 Comments", p.count)
        assertEquals("TOP", p.top)
        assertEquals("NEW", p.newest)
        assertEquals("PAGE2", p.next)
        // One whose text did not come along is left out.
        assertEquals(listOf("a", "b"), p.comments.map { it.id })
        val a = p.comments[0]
        assertEquals("@a", a.author)
        assertEquals("best part 1:23", a.text)
        assertEquals("12", a.likes)
        assertEquals("3", a.replies)
        assertEquals("R-A", a.repliesToken)
        assertTrue(a.hearted && !a.creator)
        val b = p.comments[1]
        assertEquals("", b.likes)
        assertTrue(b.creator && !b.hearted && b.repliesToken == null)
    }

    @Test
    fun readsRepliesAndTheirReplies() {
        val p = CommentParse.page(
            json(
                """{"onResponseReceivedEndpoints":[{"appendContinuationItemsAction":{"continuationItems":[
                ${model("a")},{"commentThreadRenderer":{"commentViewModel":${model("b")},"replies":{"commentRepliesRenderer":{"subThreads":[{"commentThreadRenderer":{"commentViewModel":${model("c")}}}]}}}},
                {"continuationItemRenderer":{"button":{"buttonRenderer":{"command":{"continuationCommand":{"token":"MORE"}}}}}}]}}],
                "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity("a", "one")},${entity("b", "two")},${entity("c", "three")}]}}}""",
            ),
            replies = true,
        )
        assertEquals(listOf("one", "two", "three"), p.comments.map { it.text })
        assertEquals("MORE", p.next)
        assertNull(p.count)
    }

    // ------------------------------------------------------------------ writing, signed in

    /** What the account can do with comment [id]. */
    private fun surface(id: String) =
        """{"entityKey":"f-$id","payload":{"engagementToolbarSurfaceEntityPayload":{
        "likeCommand":{"innertubeCommand":{"performCommentActionEndpoint":{"action":"LIKE-$id"}}},
        "unlikeCommand":{"innertubeCommand":{"performCommentActionEndpoint":{"action":"UNLIKE-$id"}}},
        "replyCommand":{"innertubeCommand":{"createCommentReplyDialogEndpoint":{"dialog":{"commentReplyDialogRenderer":{"replyButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentReplyEndpoint":{"createReplyParams":"REPLY-$id"}}}}}}}}}}}}"""

    private fun ownModel(id: String) = """{"commentViewModel":{"commentId":"$id","commentKey":"k-$id","toolbarStateKey":"s-$id","toolbarSurfaceKey":"f-$id"}}"""

    /** A first page with comment "a" on it, as an account gets it. */
    private val ownPage = """{"onResponseReceivedEndpoints":[{"reloadContinuationItemsCommand":{"continuationItems":[
        {"commentsHeaderRenderer":{"countText":{"runs":[{"text":"1 Comment"}]},
        "createRenderer":{"commentSimpleboxRenderer":{"submitButton":{"buttonRenderer":{"serviceEndpoint":{"createCommentEndpoint":{"createCommentParams":"CREATE"}}}}}}}},
        {"commentThreadRenderer":{"commentViewModel":${ownModel("a")}}}]}}],
        "frameworkUpdates":{"entityBatchUpdate":{"mutations":[
        {"entityKey":"k-a","payload":{"commentEntityPayload":{"author":{"displayName":"@a"},"properties":{"content":{"content":"hi"}},"toolbar":{"likeCountNotliked":"0","likeCountLiked":"1"}}}},
        {"entityKey":"s-a","payload":{"engagementToolbarStateEntityPayload":{"likeState":"TOOLBAR_LIKE_STATE_LIKED"}}},${surface("a")}]}}}"""

    private fun made(action: String, contents: String, id: String, more: String = "") =
        """{"actions":[{"runAttestationCommand":{}},{"$action":{"contents":$contents}}]$more,"frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity(id, "hello")},${surface(id)}]}}}"""

    @Test
    fun readsWhatTheAccountCanDo() {
        val p = CommentParse.page(json(ownPage))
        assertEquals("CREATE", p.create)
        val a = p.comments.single()
        assertTrue(a.liked)
        assertEquals("", a.likes)
        assertEquals("1", a.likesLiked)
        assertEquals("LIKE-a", a.like)
        assertEquals("UNLIKE-a", a.unlike)
        assertEquals("REPLY-a", a.replyParams)
    }

    @Test
    fun signedOutNothingCanBeDone() {
        val p = CommentParse.page(
            json(
                """{"onResponseReceivedEndpoints":[{"reloadContinuationItemsCommand":{"continuationItems":[
                {"commentsHeaderRenderer":{"countText":{"runs":[{"text":"1 Comment"}]},"createRenderer":{"commentSimpleboxRenderer":{"prepareAccountEndpoint":{"signInEndpoint":{}}}}}},
                {"commentThreadRenderer":{"commentViewModel":${ownModel("a")}}}]}}],
                "frameworkUpdates":{"entityBatchUpdate":{"mutations":[${entity("a", "hi")},
                {"entityKey":"f-a","payload":{"engagementToolbarSurfaceEntityPayload":{"likeCommand":{"innertubeCommand":{"signInEndpoint":{}}},"replyCommand":{"innertubeCommand":{"signInEndpoint":{}}}}}}]}}}""",
            ),
        )
        assertNull(p.create)
        val a = p.comments.single()
        assertTrue(a.like == null && a.unlike == null && a.replyParams == null && !a.liked)
    }

    @Test
    fun buildsTheThreeBodies() {
        assertEquals(json("""{"createCommentParams":"P","commentText":"a \"b\"\nc"}"""), CommentParse.commentBody("P", "a \"b\"\nc"))
        assertEquals(json("""{"createReplyParams":"P","commentText":"@a hi"}"""), CommentParse.replyBody("P", "@a hi"))
        assertEquals(json("""{"actions":["LIKE"]}"""), CommentParse.actionBody("LIKE"))
    }

    @Test
    fun readsAPostedCommentAndAReply() {
        val done = CommentParse.posted(json(made("createCommentAction", """{"commentThreadRenderer":{"commentViewModel":${ownModel("n")}}}""", "n", ""","actionResult":{"status":"STATUS_SUCCEEDED"}""")))
        val c = (done as PostAnswer.Done).comment!!
        assertEquals("n", c.id)
        assertEquals("hello", c.text)
        assertEquals("REPLY-n", c.replyParams)
        // A reply comes without a thread around it, and a status isn't always there.
        val reply = CommentParse.posted(json(made("createCommentReplyAction", ownModel("r"), "r")))
        assertEquals("r", (reply as PostAnswer.Done).comment?.id)
        // It is there, in a form that can't be read.
        assertEquals(PostAnswer.Done(null), CommentParse.posted(json("""{"actions":[{"createCommentAction":{"contents":{"commentThreadRenderer":{"comment":{}}}}}]}""")))
        assertEquals(PostAnswer.Done(null), CommentParse.posted(json("""{"actions":[{"createCommentReplyAction":{}}]}""")))
    }

    @Test
    fun aRefusedCommentIsNoSuccess() {
        val dialog = """{"openPopupAction":{"popup":{"confirmDialogRenderer":{"title":{"runs":[{"text":"Hold on"}]},"dialogMessages":[{"runs":[{"text":"Keep it "},{"text":"friendly"}]}]}}}}"""
        assertEquals(PostAnswer.Refused("Keep it friendly"), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED"},"actions":[$dialog]}""")))
        assertEquals(PostAnswer.Refused(null), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED"}}""")))
        // The reason beside the status comes before the dialog's words.
        val why = """"feedbackText":{"runs":[{"text":"Too many "},{"text":"comments"}]}"""
        assertEquals(PostAnswer.Refused("Too many comments"), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED",$why},"actions":[$dialog]}""")))
        assertEquals(PostAnswer.Refused("No"), CommentParse.posted(json("""{"actionResult":{"status":"STATUS_FAILED","feedbackText":{"simpleText":"No"}}}""")))
        // Without a status or the comment it isn't a yes, and no sure no either.
        assertEquals(PostAnswer.Unclear, CommentParse.posted(json("""{"actions":[$dialog]}""")))
        assertEquals(PostAnswer.Unclear, CommentParse.posted(json("""{"responseContext":{}}""")))
    }

    @Test
    fun aCommentThatIsTakenButNotShownIsHeld() {
        val v = """{"actionResult":{"status":"STATUS_SUCCEEDED"},"actions":[{"openPopupAction":{"popup":{"notificationActionRenderer":{"responseText":{"simpleText":"Held for review"}}}}}]}"""
        assertEquals(PostAnswer.Held("Held for review"), CommentParse.posted(json(v)))
        assertEquals(PostAnswer.Held(null), CommentParse.posted(json("""{"actionResults":[{"status":"STATUS_SUCCEEDED"}]}""")))
    }

    @Test
    fun aLikeIsRefusedByStatusOrByAMessage() {
        assertFalse(CommentParse.refused(json("""{"actionResults":[{"status":"STATUS_SUCCEEDED"}]}""")))
        assertFalse(CommentParse.refused(json("""{"responseContext":{}}""")))
        assertTrue(CommentParse.refused(json("""{"actionResults":[{"status":"STATUS_FAILED"}]}""")))
        assertTrue(CommentParse.refused(json("""{"actions":[{"openPopupAction":{"popup":{"notificationActionRenderer":{}}}}]}""")))
    }

    private class FakeHttp(val answer: (Request) -> Pair<Int, String>) {
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        /** What every answer but the start page has the cookies replaced with. */
        var setCookie: String? = null

        /** Runs while the start page is being read, which is before the first request. */
        var onStart: () -> Unit = {}
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val page = req.url.host == "music.youtube.com" && req.url.encodedPath == "/"
            if (page) onStart() else requests += req
            val (code, body) = if (page) 200 to START else answer(req)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody("text/plain".toMediaType())).apply { if (!page) setCookie?.let { header("Set-Cookie", it) } }.build()
        }.build()

        private companion object {
            const val START = "\"INNERTUBE_CONTEXT_GL\":\"US\",\"VISITOR_DATA\":\"VIS\",\"INNERTUBE_CLIENT_VERSION\":\"1.20260101.00.00\""
        }
    }

    private fun api(http: FakeHttp, signedIn: Boolean = true) = InnerTube(http.client).also { if (signedIn) it.account = Session("SAPISID=abc123", visitorData = "V") }

    private fun Request.own() = header("Authorization") != null

    private fun Request.text(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    private fun readerOf(tube: InnerTube) = CommentReader(tube, tube.who)

    /** A `next` answer whose Comments tab leads to a list. */
    private val tab = """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":{"tabs":[
        {"tabRenderer":{"title":"Comments","content":{"sectionListRenderer":{"continuations":[{"reloadContinuationData":{"continuation":"TOKEN"}}]}}}}]}}}}}"""

    @Test
    fun readsAsTheAccountWhenThereIsOne() = runBlocking {
        val http = FakeHttp { 200 to ownPage }
        val tube = api(http)
        val page = readerOf(tube).more("T")
        assertEquals("CREATE", page.create)
        assertEquals(tube.who, page.who)
        assertTrue(http.requests.single().own())
        val out = FakeHttp { 200 to ownPage }
        assertNull(readerOf(api(out, signedIn = false)).more("T").who)
        assertFalse(out.requests.single().own())
    }

    /** What [tab] and the list behind it answer. */
    private fun tabThenPage(r: Request) = 200 to if (r.text().contains("TOKEN")) ownPage else tab

    private val loggedOut = """{"responseContext":{"serviceTrackingParams":[{"params":[{"key":"logged_in","value":"0"}]}]}}"""

    @Test
    fun aFirstPageTheAccountDoesNotGetIsReadSignedOutFromThenOn() = runBlocking {
        for (answer in listOf(404 to "", 403 to "", 429 to "", 200 to "[", 200 to loggedOut)) {
            val http = FakeHttp { if (it.own()) answer else tabThenPage(it) }
            val reader = readerOf(api(http))
            val page = reader.first("v")!!
            assertEquals("a", page.comments.single().id)
            assertNull(page.who)
            assertNull(reader.more("T").who)
            // One try as the account, and not again.
            assertEquals(listOf(true, false, false, false), http.requests.map { it.own() })
        }
        // A list with nothing in it, where others see one.
        val http = FakeHttp { if (it.own() && it.text().contains("TOKEN")) 200 to "{}" else tabThenPage(it) }
        val reader = readerOf(api(http))
        assertNull(reader.first("v")!!.who)
        assertNull(reader.more("T").who)
        assertEquals(listOf(true, true, false, false, false), http.requests.map { it.own() })
    }

    @Test
    fun aLaterPageTheAccountDoesNotGetIsTheOnlyOneReadSignedOut() = runBlocking {
        for ((answer, tries) in listOf((400 to "") to 2, (403 to "") to 2, (429 to "") to 2, (404 to "") to 1, (200 to "[") to 1, (200 to loggedOut) to 1)) {
            val http = FakeHttp { if (it.own() && it.text().contains("BAD")) answer else tabThenPage(it) }
            val tube = api(http)
            val reader = readerOf(tube)
            assertEquals(tube.who, reader.first("v")?.who)
            val page = reader.more("BAD-TOKEN")
            assertEquals("a", page.comments.single().id)
            assertNull(page.who)
            // The next one is asked for as the account again.
            assertEquals(tube.who, reader.more("TOKEN").who)
            assertEquals(listOf(true, true) + List(tries) { true } + listOf(false, true), http.requests.map { it.own() })
        }
    }

    @Test
    fun aLaterPageTurnedDownOnceStaysTheAccounts() = runBlocking {
        var turnedDown = 0
        val http = FakeHttp { if (turnedDown++ == 0) 429 to "" else 200 to ownPage }
        val tube = api(http)
        val page = readerOf(tube).more("T")
        assertEquals(tube.who, page.who)
        assertEquals("LIKE-a", page.comments.single().like)
        assertEquals(listOf(true, true), http.requests.map { it.own() })
    }

    @Test
    fun aBlankLastPageIsNoRefusal() = runBlocking {
        val http = FakeHttp { 200 to if (it.text().contains("LAST")) "{}" else ownPage }
        val tube = api(http)
        val reader = readerOf(tube)
        val last = reader.more("LAST")
        assertTrue(last.comments.isEmpty() && last.next == null)
        assertEquals(tube.who, last.who)
        assertEquals(tube.who, reader.more("T").who)
        assertEquals(listOf(true, true), http.requests.map { it.own() })
    }

    @Test
    fun aFirstPageTheAccountMissesIsReadSignedOut() = runBlocking {
        val http = FakeHttp { 200 to if (it.own()) "{}" else if (it.text().contains("TOKEN")) ownPage else tab }
        val reader = readerOf(api(http))
        assertNotNull(reader.first("v"))
        reader.more("T")
        assertEquals(listOf(true, false, false, false), http.requests.map { it.own() })
        // Turned off for everyone: that is no refusal, and the next video is asked for as the account.
        val off = FakeHttp { 200 to if (it.text().contains("\"off\"")) "{}" else if (it.text().contains("TOKEN")) ownPage else tab }
        val tube = api(off)
        val both = readerOf(tube)
        assertNull(both.first("off"))
        assertEquals(tube.who, both.first("v")?.who)
    }

    @Test
    fun aTimeoutWhileReadingIsTriedOnceMore() = runBlocking {
        val http = FakeHttp { throw SocketTimeoutException() }
        assertThrows(IOException::class.java) { runBlocking { readerOf(api(http)).more("T") } }
        assertThrows(IOException::class.java) { runBlocking { readerOf(api(http)).first("v") } }
        // Not signed out either.
        assertEquals(listOf(true, true, true, true), http.requests.map { it.own() })
        var late = 0
        val once = FakeHttp { if (late++ == 0) throw SocketTimeoutException() else 200 to ownPage }
        val tube = api(once)
        assertEquals(tube.who, readerOf(tube).more("T").who)
        assertEquals(2, once.requests.size)
    }

    @Test
    fun aPageThatOnlySaysHowToWriteIsNotBlank() {
        assertFalse(CommentPage(emptyList(), null, create = "CREATE").blank)
        assertTrue(CommentPage(emptyList(), null).blank)
    }

    @Test
    fun aCommentIsSentOnceWhateverComesBack() {
        for (code in listOf(400, 403, 429, 500)) {
            val http = FakeHttp { code to "" }
            val tube = api(http)
            assertThrows(ApiError::class.java) { runBlocking { tube.postComment("P", "hi", tube.who!!) } }
            assertEquals(1, http.requests.size)
        }
        val late = FakeHttp { throw SocketTimeoutException() }
        val tube = api(late)
        assertThrows(IOException::class.java) { runBlocking { tube.postReply("P", "hi", tube.who!!) } }
        val sent = late.requests.single()
        assertEquals("/youtubei/v1/comment/create_comment_reply", sent.url.encodedPath)
        assertTrue(sent.body!!.isOneShot())
        val none = FakeHttp { 200 to "{}" }
        assertThrows(NotSignedIn::class.java) { runBlocking { api(none, signedIn = false).postComment("P", "hi", Who("u", null)) } }
        assertTrue(none.requests.isEmpty())
    }

    @Test
    fun aLikeGoesOutAsTheAccountAndSaysWhenItIsTurnedDown() {
        val http = FakeHttp { 200 to """{"actionResults":[{"status":"STATUS_SUCCEEDED"}]}""" }
        val tube = api(http)
        runBlocking { tube.likeComment("LIKE-a", tube.who!!) }
        val sent = http.requests.single()
        assertTrue(sent.own() && sent.text().contains(""""actions":["LIKE-a"]"""))
        assertEquals("/youtubei/v1/comment/perform_comment_action", sent.url.encodedPath)
        val no = api(FakeHttp { 200 to """{"actionResults":[{"status":"STATUS_FAILED"}]}""" })
        assertThrows(IOException::class.java) { runBlocking { no.likeComment("LIKE-a", no.who!!) } }
    }

    private fun session(user: String?, pageId: String? = null, sapisid: String = "abc123") = Session("SAPISID=$sapisid", pageId = pageId, visitorData = "V", user = user)

    @Test
    fun anAccountIsToldApartByItsIdAndChannel() {
        assertEquals(session("u").who, session("u", sapisid = "new").who)
        assertFalse(session("u").who == session("other").who)
        assertFalse(session("u").who == session("u", pageId = "brand").who)
        // Without an ID its sign-in stands for it.
        assertEquals(session(null).who, session(null).who)
        assertFalse(session(null).who == session(null, sapisid = "new").who)
        assertFalse(session("u", "brand").who.toString().contains(Regex("\\bu\\b|brand")))
    }

    @Test
    fun nothingGoesOutAsAnotherAccount() {
        for (next in listOf(session("other"), session("u", pageId = "brand"), session(null))) {
            val http = FakeHttp { 200 to "{}" }
            val api = InnerTube(http.client).also { it.account = session("u") }
            val who = api.who!!
            api.account = next
            assertThrows(OtherAccount::class.java) { runBlocking { api.postComment("P", "hi", who) } }
            assertThrows(OtherAccount::class.java) { runBlocking { api.postReply("P", "hi", who) } }
            assertThrows(OtherAccount::class.java) { runBlocking { api.likeComment("LIKE-a", who) } }
            assertTrue(http.requests.isEmpty())
        }
    }

    @Test
    fun anAccountSwitchedWhileARequestWaitsStopsIt() {
        // The start page is read first; someone else signs in meanwhile.
        for (next in listOf(session("other"), null)) {
            val http = FakeHttp { 200 to "{}" }
            val api = InnerTube(http.client).also { it.account = session("u") }
            val who = api.who!!
            http.onStart = { api.account = next }
            assertThrows(OtherAccount::class.java) { runBlocking { api.postComment("P", "hi", who) } }
            assertTrue(http.requests.isEmpty())
        }
    }

    @Test
    fun aRequestOfOneAccountDoesNotTakeAnothersCookies() {
        fun sent(next: Session): String? {
            val http = FakeHttp { 200 to "{}" }
            val api = InnerTube(http.client).also { it.account = session("u") }
            http.onStart = { api.account = next }
            runBlocking { api.call("browse", InnerTube.json.parseToJsonElement("{}") as kotlinx.serialization.json.JsonObject) }
            return http.requests.single().header("Cookie")
        }
        assertEquals("SAPISID=abc123", sent(session("other", sapisid = "theirs")))
        // The same account's newer ones are taken, and so are those of a session that doesn't know its account.
        assertEquals("SAPISID=newer", sent(session("u", sapisid = "newer")))
        assertEquals("SAPISID=newer", sent(session(null, sapisid = "newer")))
    }

    @Test
    fun newCookiesGoOnlyToTheAccountTheyAreFor() {
        fun after(next: Session?): String? {
            lateinit var api: InnerTube
            val http = FakeHttp {
                // The Premium check also asks YouTube Music's account menu, and drops that once the
                // logo says yes: it can get here at any time, even during the next step. It is
                // answered with nothing and changes nothing.
                if (it.url.encodedPath == "/youtubei/v1/account/account_menu") throw SocketTimeoutException()
                // Someone signs in before the answer is there.
                if (next != null) api.account = next
                // The Premium logo, so that the logo's request decides the Premium check.
                200 to """{"topbar":{"desktopTopbarRenderer":{"logo":{"topbarLogoRenderer":{"iconImage":{"iconType":"YOUTUBE_PREMIUM_LOGO"}}}}}}"""
            }
            http.setCookie = "SIDCC=fresh; Domain=.youtube.com; Path=/"
            api = InnerTube(http.client).also { it.account = session("u") }
            runBlocking { api.rotateCookies() }
            val rotated = api.account?.cookie
            api.account = session("u")
            runBlocking { api.isPremium(session("u")) }
            assertEquals(rotated, api.account?.cookie)
            api.account = session("u")
            runBlocking { api.callSignedIn("browse", kotlinx.serialization.json.JsonObject(emptyMap())) }
            assertEquals(rotated, api.account?.cookie)
            return rotated
        }
        assertEquals("SAPISID=abc123; SIDCC=fresh", after(null))
        // Another channel of the account has the same cookies.
        assertEquals("SAPISID=abc123; SIDCC=fresh", after(session("u", pageId = "brand")))
        assertEquals("SAPISID=theirs", after(session("other", sapisid = "theirs")))
        assertEquals("SAPISID=theirs", after(session(null, sapisid = "theirs")))
    }

    @Test
    fun findsTimesInAText() {
        fun at(text: String, length: Int? = null) = TextTimes.find(text, length).map { it.seconds }
        assertEquals(listOf(83), at("best part 1:23"))
        assertEquals(listOf(83, 225), at("1:23 and (3:45)!"))
        assertEquals(listOf(3723), at("mix goes off at 1:02:03."))
        assertEquals(listOf(4500), at("75:00"))
        // Past the end of the song, or no time at all.
        assertEquals(emptyList<Int>(), at("9:59", 200))
        assertEquals(emptyList<Int>(), at("a 16:9 screen, 1:234, 10:75, 1.2:30, 1:99:10"))
        val m = TextTimes.find("at 1:23 yes", null).single()
        assertEquals("1:23", "at 1:23 yes".substring(m.range))
    }
}
