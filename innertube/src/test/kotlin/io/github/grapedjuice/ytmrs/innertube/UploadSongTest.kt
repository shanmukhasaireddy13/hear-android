package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Uploading a song, against canned answers: nothing here reaches YouTube. */
class UploadSongTest {
    private class Answer(val code: Int, vararg val headers: Pair<String, String>, val body: String = "")

    /** A request that was made, with the bytes it sent. */
    private class Sent(val request: Request, val body: ByteArray) {
        val command: String? get() = request.header("X-Goog-Upload-Command")
        val offset: String? get() = request.header("X-Goog-Upload-Offset")
    }

    /** Answers with what [answer] says, or fails with what it throws. The start page is answered by itself. */
    private class FakeHttp(val answer: (Sent) -> Answer) {
        val sent: MutableList<Sent> = Collections.synchronizedList(mutableListOf())
        val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            if (req.url.host == "music.youtube.com" && req.url.encodedPath == "/") return@addInterceptor response(req, Answer(200), START)
            val body = Buffer()
            req.body?.writeTo(body)
            val s = Sent(req, body.readByteArray())
            sent += s
            answer(s).let { response(req, it, it.body) }
        }.build()

        private fun response(req: Request, a: Answer, body: String): Response =
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(a.code).message("").body(body.toResponseBody("text/plain".toMediaType()))
                .apply { a.headers.forEach { (name, value) -> addHeader(name, value) } }.build()

        private companion object {
            const val START = "\"INNERTUBE_CONTEXT_GL\":\"US\",\"VISITOR_DATA\":\"VIS\",\"INNERTUBE_CLIENT_VERSION\":\"1.20260101.00.00\""
        }
    }

    private val there = "https://upload.youtube.com/upload/usermusic/http?upload_id=1"
    private val started = Answer(200, "X-Goog-Upload-URL" to there, "X-Goog-Upload-Status" to "active")
    private val done = Answer(200, "X-Goog-Upload-Status" to "final")

    private fun active(bytes: Int) = Answer(200, "X-Goog-Upload-Status" to "active", "X-Goog-Upload-Size-Received" to "$bytes")

    private val session = Session("SAPISID=abc123", sessionIndex = 2, visitorData = "V")

    private fun api(http: FakeHttp, account: Session? = session) = InnerTube(http.client).also { it.account = account }

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + it / 251).toByte() }

    private fun file(data: ByteArray, name: String = "song.mp3", size: Long = data.size.toLong()) = SongFile(name, size) { ByteArrayInputStream(data) }

    /** Uploads without real waits; the waits it wanted. */
    private suspend fun send(tube: InnerTube, file: SongFile, beforeRetry: suspend () -> Unit = {}, onProgress: (Long) -> Unit = {}): List<Long> {
        val waits = mutableListOf<Long>()
        tube.uploadSong(session.who, file, beforeRetry, { waits += it }, onProgress)
        return waits
    }

    private fun problem(http: FakeHttp, file: SongFile = file(bytes(10))): UploadProblem = runBlocking {
        uploadProblem(assertFailsWith<IOException> { send(api(http), file) })
    }

    @Test
    fun announcesTheFileAndThenSendsIt() = runBlocking {
        val data = bytes(100_000)
        val http = FakeHttp { if (it.command == "start") started else done }
        assertEquals(emptyList(), send(api(http), file(data, "Ünder & over = 100%.mp3")))
        val (start, whole) = http.sent
        assertEquals(2, http.sent.size)
        assertEquals("https://upload.youtube.com/upload/usermusic/http?authuser=2", start.request.url.toString())
        assertEquals("filename=Ünder & over = 100%.mp3", start.body.decodeToString())
        assertEquals("start", start.command)
        assertNull(start.offset)
        assertEquals(there, whole.request.url.toString())
        assertEquals("upload, finalize", whole.command)
        assertEquals("0", whole.offset)
        assertContentEquals(data, whole.body)
        assertEquals(100_000L, whole.request.body!!.contentLength())
        assertTrue(whole.request.body!!.isOneShot())
        for (s in http.sent) {
            val r = s.request
            assertEquals("POST", r.method)
            assertEquals(InnerTube.WEB_UA, r.header("User-Agent"))
            assertEquals("https://music.youtube.com", r.header("Origin"))
            assertEquals("https://music.youtube.com", r.header("X-Origin"))
            assertEquals("https://music.youtube.com/", r.header("Referer"))
            assertEquals("67", r.header("X-YouTube-Client-Name"))
            assertEquals("1.20260101.00.00", r.header("X-YouTube-Client-Version"))
            assertEquals("application/x-www-form-urlencoded;charset=utf-8", r.header("Content-Type"))
            assertEquals("V", r.header("X-Goog-Visitor-Id"))
            assertEquals("SAPISID=abc123", r.header("Cookie"))
            assertTrue(r.header("Authorization")!!.startsWith("SAPISIDHASH "))
            assertEquals("2", r.header("X-Goog-AuthUser"))
            assertEquals("resumable", r.header("X-Goog-Upload-Protocol"))
            assertEquals("100000", r.header("X-Goog-Upload-Header-Content-Length"))
        }
    }

    @Test
    fun aPlaylistsCoverIsUploadedAndThenSet() = runBlocking {
        val picture = bytes(5_000)
        val http = FakeHttp {
            when (it.command) {
                "start" -> Answer(200, "X-Goog-Upload-URL" to "https://music.youtube.com/playlist_image_upload/x?upload_id=1")
                "upload, finalize" -> Answer(200, body = """{"encryptedBlobId":"blob"}""")
                else -> Answer(200, body = """{"status":"STATUS_SUCCEEDED"}""")
            }
        }
        api(http).setPlaylistCover("VLPLabc", picture)
        val (start, whole, set) = http.sent
        assertEquals(3, http.sent.size)
        assertEquals("https://music.youtube.com/playlist_image_upload/playlist_custom_thumbnail", start.request.url.toString())
        // Google turns an empty request down that doesn't say it is one.
        assertEquals(0L, start.request.body!!.contentLength())
        assertEquals("https://music.youtube.com/playlist_image_upload/x?upload_id=1", whole.request.url.toString())
        assertEquals("0", whole.offset)
        assertContentEquals(picture, whole.body)
        for (s in listOf(start, whole)) {
            assertEquals("https://music.youtube.com/playlist?list=PLabc", s.request.header("Referer"))
            assertEquals("5000", s.request.header("X-Goog-Upload-Header-Content-Length"))
        }
        assertTrue(set.request.url.encodedPath.endsWith("browse/edit_playlist"))
        assertTrue("\"playlistScottyEncryptedBlobId\":\"blob\"" in set.body.decodeToString())
    }

    @Test
    fun aCoverThatWasNotTakenIsNotSet() = runBlocking {
        val http = FakeHttp { if (it.command == "start") started else Answer(200, body = "{}") }
        assertFailsWith<IOException> { api(http).setPlaylistCover("PLabc", bytes(10)) }
        assertEquals(listOf("start", "upload, finalize"), http.sent.map { it.command })
    }

    @Test
    fun aCoverIsNotSetInAnotherAccount() = runBlocking {
        lateinit var tube: InnerTube
        val http = FakeHttp {
            if (it.command == "start") return@FakeHttp started
            tube.account = Session("SAPISID=other", sessionIndex = 0, visitorData = "V")
            Answer(200, body = """{"encryptedBlobId":"blob"}""")
        }
        tube = api(http)
        assertFailsWith<OtherAccount> { tube.setPlaylistCover("PLabc", bytes(10)) }
        assertEquals(2, http.sent.size)
    }

    @Test
    fun takingTheCoverOffUploadsNothing() = runBlocking {
        val http = FakeHttp { Answer(200, body = """{"status":"STATUS_SUCCEEDED"}""") }
        api(http).setPlaylistCover("PLabc", null)
        assertTrue("ACTION_REMOVE_CUSTOM_THUMBNAIL" in http.sent.single().body.decodeToString())
    }

    @Test
    fun aNameCanNotAddLinesToTheRequest() = runBlocking {
        val http = FakeHttp { if (it.command == "start") started else done }
        send(api(http), file(bytes(5), "a\r\nb\u0000\u2028.mp3"))
        assertEquals("filename=ab.mp3", http.sent.first().body.decodeToString())
    }

    @Test
    fun saysHowFarItIs() = runBlocking {
        val http = FakeHttp { if (it.command == "start") started else done }
        val heard = Collections.synchronizedList(mutableListOf<Long>())
        send(api(http), file(bytes(100_000))) { heard += it }
        assertTrue(heard.size > 2)
        assertEquals(heard.sorted(), heard.toList())
        assertEquals(100_000L, heard.last())
    }

    @Test
    fun takesInReplacedCookies() = runBlocking {
        val http = FakeHttp {
            if (it.command == "start") Answer(200, "X-Goog-Upload-URL" to there, "Set-Cookie" to "SIDCC=new; Domain=.youtube.com; Path=/; Secure") else done
        }
        val tube = api(http, session.copy(cookie = "SAPISID=abc123; SIDCC=old"))
        send(tube, file(bytes(5)))
        assertTrue("SIDCC=new" in tube.account!!.cookie)
        assertTrue("SIDCC=new" in http.sent.last().request.header("Cookie")!!)
    }

    @Test
    fun anErrorSaysWhatIsWrongAndIsNotTriedAgain() {
        val means = mapOf(
            302 to UploadProblem.SignedOut,
            401 to UploadProblem.SignedOut,
            403 to UploadProblem.NotAllowed,
            409 to UploadProblem.AlreadyThere,
            413 to UploadProblem.TooLarge,
            415 to UploadProblem.WrongType,
            400 to UploadProblem.Refused,
        )
        for ((code, wanted) in means) {
            val atOnce = FakeHttp { Answer(code) }
            assertEquals(wanted, problem(atOnce))
            assertEquals(1, atOnce.sent.size)
            val later = FakeHttp { if (it.command == "start") started else Answer(code) }
            assertEquals(wanted, problem(later))
            assertEquals(listOf("start", "upload, finalize"), later.sent.map { it.command })
        }
    }

    @Test
    fun aServerErrorIsTriedAgainAndThenRefused() = runBlocking {
        for (code in listOf(500, 503, 429)) {
            val http = FakeHttp { Answer(code) }
            assertEquals(UploadProblem.Refused, uploadProblem(assertFailsWith<ApiError> { send(api(http), file(bytes(5))) }))
            assertEquals(6, http.sent.size)
        }
        var n = 0
        val http = FakeHttp { if (it.command != "start") done else if (n++ < 2) Answer(503) else started }
        assertEquals(listOf(1_000L, 2_000L), send(api(http), file(bytes(5))))
    }

    @Test
    fun followsNoRedirectWithTheCookies() {
        val client = api(FakeHttp { Answer(302, "Location" to "https://accounts.google.com/") }).uploadHttp
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    @Test
    fun sendsOverConnectionsWithNothingElseOnThem() {
        assertEquals(listOf(Protocol.HTTP_1_1), api(FakeHttp { done }).uploadHttp.protocols)
    }

    @Test
    fun hasConnectionsOfItsOwnAndIsMadeOnce() {
        val http = FakeHttp { done }
        val tube = api(http)
        assertNotEquals(http.client.connectionPool, tube.uploadHttp.connectionPool)
        assertTrue(tube.uploadHttp === tube.uploadHttp)
    }

    @Test
    fun sendsNothingToAnAddressThatIsNotGoogles() {
        val bad = listOf(
            "https://example.com/upload", "https://notyoutube.com/upload", "https://youtube.com.example.com/upload", "http://upload.youtube.com/upload", "upload", null,
        )
        for (url in bad) {
            val http = FakeHttp { if (url == null) Answer(200) else Answer(200, "X-Goog-Upload-URL" to url) }
            assertEquals(UploadProblem.Refused, problem(http))
            assertEquals(1, http.sent.size)
        }
        for (url in listOf("https://upload.google.com/u", "https://youtube.com/u")) {
            val http = FakeHttp { if (it.command == "start") Answer(200, "X-Goog-Upload-URL" to url) else done }
            runBlocking { send(api(http), file(bytes(5))) }
            assertEquals(url, http.sent.last().request.url.toString())
        }
    }

    @Test
    fun goesOnFromWhatArrived() = runBlocking {
        val data = bytes(50_000)
        var sends = 0
        val http = FakeHttp {
            when (it.command) {
                "start" -> started
                "query" -> active(20_000)
                else -> if (sends++ == 0) throw SocketException("reset") else done
            }
        }
        var asked = 0
        assertEquals(listOf(1_000L), send(api(http), file(data), beforeRetry = { asked++ }))
        assertEquals(1, asked)
        assertEquals(listOf("start", "upload, finalize", "query", "upload, finalize"), http.sent.map { it.command })
        val query = http.sent[2]
        assertEquals(there, query.request.url.toString())
        assertEquals(0, query.body.size)
        val rest = http.sent.last()
        assertEquals("20000", rest.offset)
        assertEquals(30_000L, rest.request.body!!.contentLength())
        assertContentEquals(data.copyOfRange(20_000, 50_000), rest.body)
    }

    @Test
    fun aSkipThatGoesNowhereIsReadPast() = runBlocking {
        val data = bytes(3_000)
        var sends = 0
        val http = FakeHttp {
            when (it.command) {
                "start" -> started
                "query" -> active(1_000)
                else -> if (sends++ == 0) throw SocketException("reset") else done
            }
        }
        val stuck = SongFile("a.mp3", 3_000) {
            object : InputStream() {
                val from = ByteArrayInputStream(data)
                override fun read() = from.read()
                override fun skip(n: Long) = 0L
            }
        }
        send(api(http), stuck)
        assertContentEquals(data.copyOfRange(1_000, 3_000), http.sent.last().body)
    }

    @Test
    fun allOfItMayHaveArrivedThoughTheAnswerDidNot() = runBlocking {
        val http = FakeHttp {
            when (it.command) {
                "start" -> started
                "query" -> done
                else -> throw SocketTimeoutException("timeout")
            }
        }
        send(api(http), file(bytes(10)))
        assertEquals(listOf("start", "upload, finalize", "query"), http.sent.map { it.command })
    }

    @Test
    fun startsOverOnceWhenItCanNotSayHowMuchArrived() {
        for (answer in listOf(Answer(404), Answer(200), Answer(200, "X-Goog-Upload-Status" to "active"), active(11))) {
            val http = FakeHttp {
                when (it.command) {
                    "start" -> started
                    "query" -> answer
                    else -> throw SocketException("reset")
                }
            }
            assertEquals(if (answer.code == 404) UploadProblem.Refused else UploadProblem.Offline, problem(http))
            assertEquals(listOf("start", "upload, finalize", "query", "start", "upload, finalize", "query"), http.sent.map { it.command })
            assertEquals("0", http.sent[4].offset)
        }
    }

    @Test
    fun asksAgainWhenTheQuestionFailsForAMoment() = runBlocking {
        val data = bytes(50_000)
        var sends = 0
        var queries = 0
        val http = FakeHttp {
            when (it.command) {
                "start" -> started
                "query" -> if (queries++ == 0) Answer(503) else active(20_000)
                else -> if (sends++ == 0) throw SocketException("reset") else done
            }
        }
        assertEquals(listOf(1_000L, 2_000L), send(api(http), file(data)))
        assertEquals(listOf("start", "upload, finalize", "query", "query", "upload, finalize"), http.sent.map { it.command })
        assertEquals("20000", http.sent.last().offset)
        assertContentEquals(data.copyOfRange(20_000, 50_000), http.sent.last().body)
    }

    @Test
    fun doesNotAskForever() {
        for (code in listOf(503, 429)) {
            val http = FakeHttp {
                when (it.command) {
                    "start" -> started
                    "query" -> Answer(code)
                    else -> throw SocketException("reset")
                }
            }
            assertEquals(UploadProblem.Refused, problem(http))
            assertEquals(listOf("start", "upload, finalize") + List(5) { "query" }, http.sent.map { it.command })
        }
    }

    @Test
    fun givesUpAfterFiveMoreTriesUnlessItGetsSomewhere() = runBlocking {
        fun breaking(got: () -> Int) = FakeHttp {
            when (it.command) {
                "start" -> started
                "query" -> active(got())
                else -> throw SocketException("reset")
            }
        }
        val stuck = breaking { 0 }
        assertFailsWith<SocketException> { send(api(stuck), file(bytes(10))) }
        assertEquals(6, stuck.sent.count { it.command == "upload, finalize" })
        var at = 0
        val slow = breaking { minOf(++at, 8) }
        assertFailsWith<SocketException> { send(api(slow), file(bytes(10))) }
        // Eight times a byte more arrived, and then never again.
        assertEquals(1 + 8 + 5, slow.sent.count { it.command == "upload, finalize" })
    }

    @Test
    fun waitingForTheNetworkCanGiveUp() = runBlocking {
        val http = FakeHttp { throw UnknownHostException("upload.youtube.com") }
        val e = assertFailsWith<IOException> { send(api(http), file(bytes(10)), beforeRetry = { throw IOException("offline") }) }
        assertEquals("offline", e.message)
        assertEquals(UploadProblem.Offline, uploadProblem(e))
        assertEquals(1, http.sent.size)
    }

    @Test
    fun aFileThatCanNotBeReadIsNotTriedAgain() {
        val data = bytes(40_000)
        val broken = listOf(
            SongFile("a.mp3", 10) { throw FileNotFoundException() },
            SongFile("a.mp3", 10) { throw SecurityException() },
            // Shorter, and longer, than it was.
            file(data, size = 40_001),
            file(data, size = 39_999),
            SongFile("a.mp3", 10) {
                object : InputStream() {
                    override fun read(): Int = throw IOException("card removed")
                }
            },
        )
        for (f in broken) {
            val opened = FakeHttp { if (it.command == "start") started else done }
            assertEquals(UploadProblem.Unreadable, problem(opened, f))
            // Its body was never sent whole, so what is listed is only the start.
            assertEquals(listOf("start"), opened.sent.map { it.command })
        }
    }

    @Test
    fun closesTheFile() = runBlocking {
        var closed = 0
        val f = SongFile("a.mp3", 10) {
            object : ByteArrayInputStream(bytes(10)) {
                override fun close() {
                    closed++
                }
            }
        }
        send(api(FakeHttp { if (it.command == "start") started else done }), f)
        assertEquals(1, closed)
    }

    @Test
    fun sendsNothingAsAnotherAccount() = runBlocking {
        val http = FakeHttp { if (it.command == "start") started else done }
        assertFailsWith<OtherAccount> { send(api(http, Session("SAPISID=other")), file(bytes(5))) }
        assertFailsWith<OtherAccount> { send(api(http, session.copy(pageId = "1")), file(bytes(5))) }
        assertFailsWith<NotSignedIn> { send(api(http, null), file(bytes(5))) }
        assertEquals(0, http.sent.size)
    }

    @Test
    fun stopsWhenTheAccountChangesInBetween() = runBlocking {
        lateinit var tube: InnerTube
        val http = FakeHttp {
            tube.account = Session("SAPISID=other")
            started
        }
        tube = api(http)
        assertEquals(UploadProblem.OtherAccount, uploadProblem(assertFailsWith<OtherAccount> { send(tube, file(bytes(5))) }))
        assertEquals(listOf("start"), http.sent.map { it.command })
    }

    @Test
    fun saysWhatAnExceptionMeans() {
        assertEquals(UploadProblem.SignedOut, uploadProblem(NotSignedIn()))
        assertEquals(UploadProblem.OtherAccount, uploadProblem(OtherAccount()))
        assertEquals(UploadProblem.Offline, uploadProblem(SocketTimeoutException()))
        assertEquals(UploadProblem.Refused, uploadProblem(ApiError(500, "")))
        assertEquals(UploadProblem.Refused, uploadProblem(IllegalStateException()))
    }

    private fun check(name: String, mime: String? = null, size: Long = 1) = UploadRules.check(name, mime, size)

    @Test
    fun theTypeGoesByTheEnding() {
        for (name in listOf("a.mp3", "a.m4a", "a.flac", "a.ogg", "a.wma", "A.MP3", "a.b.Flac")) assertEquals(UploadRules.Checked(name, null), check(name))
        // Whatever the phone thinks it is.
        assertNull(check("a.mp3", "video/mp4").problem)
        for (name in listOf("a.wav", "a.opus", "a.aac", "a.mp4", "a.txt")) assertEquals(UploadProblem.WrongType, check(name, "audio/mpeg").problem)
    }

    @Test
    fun aNameWithoutAnEndingGetsOneFromItsType() {
        val types = mapOf(
            "audio/mpeg" to "mp3", "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/m4a" to "m4a", "audio/flac" to "flac", "audio/x-flac" to "flac",
            "audio/ogg" to "ogg", "application/ogg" to "ogg", "audio/x-ms-wma" to "wma", "Audio/MPEG" to "mp3", "audio/ogg; codecs=vorbis" to "ogg",
        )
        for ((mime, ending) in types) assertEquals(UploadRules.Checked("song.$ending", null), check("song", mime))
        assertEquals("No. 5.mp3", check("No. 5", "audio/mpeg").name)
        assertEquals("Mr. Blue Sky.mp3", check("Mr. Blue Sky", "audio/mpeg").name)
        assertEquals("song.mp3", check("", "audio/mpeg").name)
        for (mime in listOf(null, "audio/wav", "audio/*")) assertEquals(UploadProblem.WrongType, check("song", mime).problem)
    }

    @Test
    fun theSizeHasToFit() {
        assertEquals(314_572_800L, UploadRules.MAX_BYTES)
        assertNull(check("a.mp3", size = UploadRules.MAX_BYTES).problem)
        assertEquals(UploadProblem.TooLarge, check("a.mp3", size = UploadRules.MAX_BYTES + 1).problem)
        assertNull(check("a.mp3", size = 1).problem)
        assertEquals(UploadProblem.Unreadable, check("a.mp3", size = 0).problem)
    }
}
