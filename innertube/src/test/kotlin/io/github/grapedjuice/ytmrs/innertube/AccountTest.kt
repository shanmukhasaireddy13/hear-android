package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountTest {
    private val origin = "https://music.youtube.com"

    @Test
    fun sapisidhashIsTheSha1OfTimeCookieAndOrigin() {
        val s = Session("SID=x; SAPISID=abc123; HSID=y")
        // sha1("1700000000 abc123 https://music.youtube.com")
        assertEquals("SAPISIDHASH 1700000000_597a8411c1c01f9c14cea84b6ec377b76d93be6e", s.authorization(origin, 1_700_000_000))
        assertEquals("562fb9ad59235b9175e0176637d500f3c7f0a33f", Session.sha1Hex("1234567890 SAPISIDvalue https://www.youtube.com"))
    }

    @Test
    fun theOneAndThreePartyHashesFollowWhenTheirCookiesAreThere() {
        val s = Session("SAPISID=abc123; __Secure-1PAPISID=p1; __Secure-3PAPISID=p3")
        assertEquals(
            "SAPISIDHASH 1700000000_597a8411c1c01f9c14cea84b6ec377b76d93be6e " +
                "SAPISID1PHASH 1700000000_2925ad1b3a13edf42429c355dd2c3a5e6d37eda5 " +
                "SAPISID3PHASH 1700000000_b0b4c6f0b13f54bfa874a3b6552191b7573d1672",
            s.authorization(origin, 1_700_000_000),
        )
    }

    @Test
    fun noSapisidNoAuthorization() {
        assertNull(Session("SID=x").authorization(origin, 1))
        // A cookie whose name only ends the same is not it.
        assertNull(Session("XSAPISID=abc").authorization(origin, 1))
    }

    @Test
    fun signedInHeaders() {
        val own = Session("SAPISID=abc123", sessionIndex = 2).headers(origin, 1_700_000_000).toMap()
        assertEquals("SAPISID=abc123", own["Cookie"])
        assertEquals("2", own["X-Goog-AuthUser"])
        assertTrue(own.getValue("Authorization").startsWith("SAPISIDHASH 1700000000_"))
        assertFalse("X-Goog-PageId" in own)
        val brand = Session("SAPISID=abc123", pageId = "1234").headers(origin, 1).toMap()
        assertEquals("1234", brand["X-Goog-PageId"])
        assertEquals("0", brand["X-Goog-AuthUser"])
    }

    @Test
    fun takesReplacedCookiesButNotDeletionsOrOtherDomains() {
        val s = Session("SID=a; __Secure-1PSIDTS=old; SAPISID=k")
        val next = s.updated(
            listOf(
                "__Secure-1PSIDTS=new; Domain=.youtube.com; Path=/; Secure",
                "SIDCC=c; Domain=.youtube.com",
                "SAPISID=; Domain=.youtube.com",
                "SAPISID=x; Domain=.youtube.com; Max-Age=0",
                "SID=gone; Domain=.youtube.com; Expires=Thu, 01 Jan 1970 00:00:00 GMT",
                "OTHER=1; Domain=accounts.google.com",
                "HOSTONLY=1",
            ),
            year = 2026,
        )
        assertEquals("SID=a; __Secure-1PSIDTS=new; SAPISID=k; SIDCC=c", next?.cookie)
        // Nothing new: no copy.
        assertNull(next!!.updated(listOf("SID=a; Domain=.youtube.com"), 2026))
    }

    @Test
    fun aSignedInPageGivesTheSlotChannelAndVisitor() {
        val own = Session.fromPage("SAPISID=k", """x"USER_SESSION_ID":"9","SESSION_INDEX":"1","datasyncId":"111||","VISITOR_DATA":"Cgt2aXM%3D"y""")
        assertEquals(Session("SAPISID=k", 1, null, "Cgt2aXM%3D", "111"), own)
        val brand = Session.fromPage("SAPISID=k", """"USER_SESSION_ID":"9","datasyncId":"222||111"""")
        assertEquals("222", brand?.pageId)
        assertEquals("111", brand?.user)
        assertEquals(0, brand?.sessionIndex)
        assertNull(Session.fromPage("SAPISID=k", """"LOGGED_IN":false"""))
    }

    @Test
    fun sessionSurvivesItsFile() {
        val s = Session("SAPISID=k; SID=s", 3, "page", "visitor", "111")
        assertEquals(s, Session.fromJson(s.toJson()))
        assertNull(Session.fromJson("not json"))
        // The cookies never show in logs.
        assertFalse(s.toString().contains("SAPISID"))
    }

    @Test
    fun aSavedSessionThatCantBeSentIsSignedOut() {
        val s = Session("SAPISID=k; SID=s", 1, "222", "visitor", "111")
        for (bad in listOf("\n", "\r\n", "\u0000", "\u007f", "\u00e9", "\u2028")) {
            assertNull(Session.fromJson(s.copy(cookie = "SAPISID=k$bad; SID=s").toJson()))
            assertNull(Session.fromJson(s.copy(pageId = "2${bad}2").toJson()))
            // A new visitor ID is easily had: no reason to be signed out.
            assertEquals(s.copy(visitorData = null), Session.fromJson(s.copy(visitorData = "v$bad").toJson()))
        }
    }

    @Test
    fun whatFitsAHeaderIsWhatTheClientTakes() {
        for (c in '\u0000'..'\u0100') {
            val text = "a${c}b"
            val taken = runCatching { Request.Builder().url(origin).header("Cookie", text) }.isSuccess
            assertEquals(taken, text.fitsHeader(), "character ${c.code}")
        }
    }

    /** A client that answers everything with [text], and keeps the cookies it was sent in [cookies]. */
    private fun answering(text: String, cookies: MutableList<String?> = ArrayList()): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        cookies += chain.request().header("Cookie")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("").body(text.toResponseBody()).build()
    }.build()

    @Test
    fun aCookieThatCantBeSentIsLeftOutWhenSigningIn() = runBlocking {
        val cookies = ArrayList<String?>()
        val api = InnerTube(answering("""x"USER_SESSION_ID":"9","datasyncId":"111||"y""", cookies))
        assertEquals("SID=s; SAPISID=k", api.sessionFromCookie("SID=s; NAME=\u00e9; SAPISID=k\n").cookie)
        assertEquals(listOf<String?>("SID=s; SAPISID=k"), cookies)
        // With none left, nothing is asked.
        assertFailsWith<NotSignedIn> { api.sessionFromCookie("SAPISID=a\nb") }
        assertEquals(1, cookies.size)
        assertNull(Session("SID=s").updated(listOf("SID=\u00e9; Domain=.youtube.com"), 2026))
    }

    @Test
    fun aKeptVisitorIdThatCantBeSentIsReadAgain() = runBlocking {
        val kept = object : WebCache {
            override fun load(): String = """{"version":"1.2","visitorData":"V\nX","at":${System.currentTimeMillis() / 1000}}"""
            override fun save(value: String) = Unit
        }
        val page = """"INNERTUBE_CONTEXT_GL":"US","VISITOR_DATA":"VIS","INNERTUBE_CLIENT_VERSION":"1.3"""" + " "
        assertEquals("VIS", InnerTube(answering(page), kept).visitorData())
    }

    @Test
    fun theHistoryKeyTellsAccountsAndChannelsApart() {
        val own = Session("SAPISID=k", user = "111")
        // The first 8 bytes of SHA-256("111|"), as the desktop app makes it.
        assertEquals("392150d3771ea7fb", own.historyKey())
        assertEquals(own.historyKey(), own.copy(cookie = "SAPISID=other", sessionIndex = 2).historyKey())
        assertFalse(own.historyKey() == own.copy(pageId = "222").historyKey())
        assertNull(Session("SAPISID=k").historyKey())
    }

    @Test
    fun signedOutAnswers() {
        val out = InnerTube.json.parseToJsonElement("""{"responseContext":{"serviceTrackingParams":[{"params":[{"key":"logged_in","value":"0"}]}]}}""")
        val inn = InnerTube.json.parseToJsonElement("""{"responseContext":{"serviceTrackingParams":[{"params":[{"key":"logged_in","value":"1"}]}]}}""")
        assertTrue(AccountParse.loggedOut(out))
        assertFalse(AccountParse.loggedOut(inn))
    }

    @Test
    fun accountMenuAndChannels() {
        val menu = InnerTube.json.parseToJsonElement(
            """{"actions":[{"openPopupAction":{"popup":{"multiPageMenuRenderer":{"header":{"activeAccountHeaderRenderer":{
              "accountName":{"runs":[{"text":"Mira K."}]},"channelHandle":{"runs":[{"text":"@mira"}]},
              "accountPhoto":{"thumbnails":[{"url":"https://a/s48"},{"url":"https://a/s88"}]}}}}}}}]}""",
        )
        assertEquals(AccountInfo("Mira K.", "https://a/s88", "@mira"), AccountParse.accountMenu(menu))

        fun item(name: String, selected: Boolean, datasync: String, page: String?) = """{"accountItem":{
            "accountName":{"simpleText":"$name"},"isSelected":$selected,"channelHandle":{"simpleText":"@${name.lowercase()}"},
            "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[{"datasyncIdToken":{"datasyncIdToken":"$datasync"}}
            ${if (page != null) """,{"pageIdToken":{"pageId":"$page"}}""" else ""}]}}}}"""
        val list = InnerTube.json.parseToJsonElement(
            """{"data":{"actions":[{"getMultiPageMenuAction":{"menu":{"multiPageMenuRenderer":{"sections":[{"accountSectionListRenderer":{"contents":[
            ${item("Mira", true, "111||", null)},${item("Brand", false, "222||111", "222")},${item("Other", false, "333||", null)},${item("Elsewhere", false, "444||333", "444")}
            ]}}]}}}}]}}""",
        )
        val channels = AccountParse.channels(list)
        assertEquals(listOf("Mira" to null, "Brand" to "222"), channels.map { it.name to it.pageId })
        assertEquals("@mira", channels.first().handle)
    }

    @Test
    fun theHistoryKeepsItsGroups() {
        fun row(id: String) = """{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"$id"},"flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $id","navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Ann"}]}}}]}}"""
        fun shelf(title: String, vararg ids: String) = """{"musicShelfRenderer":{"title":{"runs":[{"text":"$title"}]},"contents":[${ids.joinToString(",") { row(it) }}]}}"""
        val v = InnerTube.json.parseToJsonElement(
            """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              ${shelf("Today", "a", "b", "a")},${shelf("Empty")},${shelf("Yesterday", "a", "c")}]}}}}]}}}""",
        )
        val h = AccountParse.history(v)
        assertEquals(listOf("Today", "Yesterday"), h.map { it.title })
        assertEquals(listOf("a", "b"), h[0].tracks.map { it.id })
        assertEquals(listOf("a", "c"), h[1].tracks.map { it.id })
    }
}
