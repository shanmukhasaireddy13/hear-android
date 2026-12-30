package io.github.grapedjuice.ytmrs.innertube

import io.github.grapedjuice.ytmrs.innertube.update.reply
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimatedCoversTest {
    private val dir = Files.createTempDirectory("aeri-covers").toFile()
    private val index = File(dir, "data/covers.json")
    private val clips = File(dir, "cache/clips")

    @Volatile private var now = 1_800_000_000_000L

    @AfterTest
    fun tidy() {
        dir.deleteRecursively()
    }

    private fun ok(r: Request, text: String) = reply(r, 200, text.toByteArray())

    /** A body that gives [first], then nothing more until its request is cancelled. */
    private class Hanging(private val first: ByteArray = ByteArray(0)) {
        val reading = CountDownLatch(1)
        val cancelled = CountDownLatch(1)

        fun answer(r: Request): Response =
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("").body(body()).build()

        private fun body(): ResponseBody = object : Source {
            private var given = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (!given && first.isNotEmpty()) {
                    given = true
                    sink.write(first)
                    return first.size.toLong()
                }
                reading.countDown()
                // Ends here without a cancel only so that a failing test ends.
                cancelled.await(10, TimeUnit.SECONDS)
                throw IOException("cut off")
            }

            override fun timeout(): Timeout = Timeout.NONE

            override fun close() = Unit
        }.buffer().asResponseBody()
    }

    /** Apple's pages and catalogue. */
    private inner class Apple {
        val asked = CopyOnWriteArrayList<Request>()

        /** The connection is down. */
        @Volatile var down = false

        /** How long a token is good for (s); null for scripts without one. */
        @Volatile var tokenLasts: Long? = 100L * 86_400
        @Volatile var script: ((Request) -> Response)? = null
        @Volatile var search: (Request) -> Response = { ok(it, results()) }

        /** The answer about each album, by its id. */
        @Volatile var albums: Map<String, (Request) -> Response> = emptyMap()

        @Volatile var hanging: Hanging? = null

        fun paths(part: String) = asked.map { it.url.encodedPath }.filter { part in it }
        val pages get() = paths("/us/browse").size
        val searches get() = paths("/search").size

        val client: OkHttpClient = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) {
                    hanging?.cancelled?.countDown()
                }
            })
            .addInterceptor { chain ->
                val r = chain.request()
                asked += r
                if (down) throw IOException("no network")
                val path = r.url.encodedPath
                when {
                    path == "/us/browse" -> ok(r, """<script src="/assets/index~0a1b2c.js"></script><link href='/assets/index~0a1b2c.css'>""")
                    path == "/assets/index~0a1b2c.js" -> script?.invoke(r) ?: ok(r, tokenLasts?.let { """x="eyJ.no";const t="${jwt(now / 1000 + it)}";""" } ?: "nothing here")
                    path.endsWith("/catalog/us/search") -> search(r)
                    "/catalog/us/albums/" in path -> albums[r.url.pathSegments.last()]?.invoke(r) ?: reply(r, 404)
                    else -> error("asked for ${r.url}")
                }
            }
            .build()

        fun covers() = AnimatedCovers(client, index, clips) { now }
    }

    private fun base64(s: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    /** Made up: signed by nobody. */
    private fun jwt(expires: Long) = "${base64("""{"alg":"none"}""")}.${base64("""{"exp":$expires}""")}.c2ln"

    /** A hit as Apple sends them now: no clip and no link, the album's id only in the web address. */
    private fun hit(title: String, artist: String, album: String, albumId: String) =
        """{"attributes":{"name":"$title","artistName":"$artist","albumName":"$album","url":"https://music.apple.com/us/album/x/$albumId?i=5"}}"""

    private fun results(vararg hits: String) = """{"results":{"songs":{"data":[${hits.joinToString(",")}]}}}"""

    private fun album(clip: String?): (Request) -> Response = { r ->
        val video = if (clip == null) "" else """"editorialVideo":{"motionDetailSquare":{"video":"$clip"}}"""
        ok(r, """{"data":[{"attributes":{$video}}]}""")
    }

    private val failing: (Request) -> Response = { reply(it, 500) }

    private val song = CoverSong("id", "Espresso", "Sabrina Carpenter", "Short n' Sweet")
    private val espresso = hit("Espresso", "Sabrina Carpenter", "Short n' Sweet", "1")
    private val clip = "https://clips.example/espresso.m3u8"

    private fun Apple.hasTheClip() {
        search = { ok(it, results(espresso)) }
        albums = mapOf("1" to album(clip))
    }

    private fun days(n: Int) = n * 86_400_000L

    @Test
    fun aSongIsSearchedForAndItsAlbumsClipTaken() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        assertEquals(clip, apple.covers().find(song.copy(title = "Espresso (feat. Nobody)")))
        val search = apple.asked.first { it.url.encodedPath.endsWith("/search") }
        assertEquals("Sabrina Carpenter Espresso Short n' Sweet", search.url.queryParameter("term"))
        assertEquals("songs", search.url.queryParameter("types"))
        assertTrue(search.header("Authorization")!!.startsWith("Bearer eyJ"))
        assertEquals("https://music.apple.com", search.header("Origin"))
        assertEquals(listOf("/v1/catalog/us/albums/1"), apple.paths("/albums/"))
    }

    /** Apple's page answers with a redirect. */
    @Test
    fun theAppsClientFollowsRedirects() {
        assertTrue(defaultHttpClient().followRedirects)
    }

    @Test
    fun withoutAnAlbumOrArtistNothingIsAskedNorRemembered() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        for (s in listOf(song.copy(album = null), song.copy(album = ""), song.copy(album = "  "), song.copy(artist = " "))) assertNull(covers.find(s))
        assertEquals(0, apple.asked.size)
        assertFalse(index.exists())
        assertEquals(clip, covers.find(song))
    }

    @Test
    fun aFoundClipIsTrustedForThirtyDays() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        val found = now
        assertEquals(clip, covers.find(song))
        now = found + days(30) - 1
        assertEquals(clip, covers.find(song))
        assertEquals(1, apple.searches)
        now = found + days(30)
        assertEquals(clip, covers.find(song))
        assertEquals(2, apple.searches)
        // A clock set back is no trouble.
        now = 0
        assertEquals(clip, covers.find(song))
        assertEquals(2, apple.searches)
    }

    @Test
    fun aMissIsTrustedForThreeDays() = runBlocking<Unit> {
        val apple = Apple()
        val covers = apple.covers()
        val missed = now
        assertNull(covers.find(song))
        now = missed + days(3) - 1
        assertNull(covers.find(song))
        assertEquals(1, apple.searches)
        now = missed + days(3)
        assertNull(covers.find(song))
        assertEquals(2, apple.searches)
    }

    @Test
    fun anAnswerWithoutSongsIsAMiss() = runBlocking<Unit> {
        val apple = Apple().apply { search = { ok(it, """{"results":{},"meta":{}}""") } }
        val covers = apple.covers()
        assertNull(covers.find(song))
        assertNull(covers.find(song))
        assertEquals(1, apple.searches)
    }

    @Test
    fun aFailedLookupIsNotRemembered() = runBlocking<Unit> {
        val apple = Apple()
        val covers = apple.covers()
        val failures = listOf<(Request) -> Response>(
            { throw IOException("no network") },
            { reply(it, 500) },
            { ok(it, "<html>") },
            { ok(it, "{\"results\":") },
            { ok(it, """{"errors":[]}""") },
        )
        for (f in failures) {
            apple.search = f
            assertNull(covers.find(song))
            assertFalse(index.exists())
        }
        assertEquals(failures.size, apple.searches)
        apple.hasTheClip()
        assertEquals(clip, covers.find(song))
    }

    @Test
    fun aFailedLookupKeepsTheOldClipAndARealNoneReplacesIt() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        assertEquals(clip, covers.find(song))
        now += days(31)
        apple.down = true
        assertEquals(clip, covers.find(song))
        apple.down = false
        apple.albums = mapOf("1" to album(null))
        assertNull(covers.find(song))
        val searches = apple.searches
        apple.down = true
        // Remembered as a miss, on the phone too.
        assertNull(covers.find(song))
        assertNull(apple.covers().find(song))
        assertEquals(searches, apple.searches)
    }

    @Test
    fun anotherAlbumsOrArtistsHitIsNotTaken() = runBlocking<Unit> {
        val others = arrayOf(
            hit("Espresso", "Sabrina Carpenter", "Emails I Can't Send", "2"),
            hit("Espresso", "Someone Else", "Short n' Sweet", "3"),
            hit("Taste", "Sabrina Carpenter", "Short n' Sweet", "4"),
            hit("Espresso", "Sabrina Carpenter", "Sabrina Carpenter Essentials", "5"),
        )
        val apple = Apple().apply {
            albums = listOf("2", "3", "4", "5").associateWith { album("wrong") } + ("1" to album(clip))
            search = { ok(it, results(*others)) }
        }
        assertNull(apple.covers().find(song))
        assertEquals(emptyList(), apple.paths("/albums/"))
        apple.search = { ok(it, results(*others, espresso)) }
        assertEquals(clip, apple.covers().find(song.copy(id = "again")))
    }

    @Test
    fun aHitsOwnClipAndItsLinkToTheAlbumAreUsedWhenThere() = runBlocking<Unit> {
        val names = """"name":"Espresso","artistName":"Sabrina Carpenter","albumName":"Short n' Sweet""""
        val apple = Apple()
        val covers = apple.covers()
        apple.search = { ok(it, results("""{"attributes":{$names,"editorialVideo":{"motionDetailSquare":{"video":"own"}}}}""")) }
        assertEquals("own", covers.find(song))
        assertEquals(emptyList(), apple.paths("/albums/"))
        apple.search = { ok(it, results("""{"attributes":{$names},"relationships":{"albums":{"data":[{"id":"77"}]}}}""")) }
        apple.albums = mapOf("77" to album("linked"))
        assertEquals("linked", covers.find(song.copy(id = "linked")))
    }

    @Test
    fun aTitleTrackDoesNotTakeASoundtracksClip() = runBlocking<Unit> {
        val title = "Master of Puppets"
        val soundtrack = hit(title, "Metallica", "Stranger Things: Soundtrack from the Netflix Series, Season 4", "2")
        val apple = Apple().apply {
            search = { ok(it, results(soundtrack, hit(title, "Metallica", "Master of Puppets (Remastered)", "1"))) }
            albums = mapOf("1" to album(null), "2" to album("wrong"))
        }
        assertNull(apple.covers().find(CoverSong("m", title, "Metallica", title)))
        assertEquals(listOf("/v1/catalog/us/albums/1"), apple.paths("/albums/"))
    }

    @Test
    fun aTrueSingleTakesItsAlbumsClip() = runBlocking<Unit> {
        val title = "Love Story (Taylor's Version)"
        for ((i, dash) in listOf("-", "–").withIndex()) {
            val apple = Apple().apply {
                search = { ok(it, results(hit(title, "Taylor Swift", "$title $dash Single", "1"), hit(title, "Taylor Swift", "Fearless (Taylor's Version)", "2"))) }
                albums = mapOf("1" to album(null), "2" to album("fearless"))
            }
            assertEquals("fearless", apple.covers().find(CoverSong("l$i", title, "Taylor Swift", title)))
        }
    }

    @Test
    fun theVeryEditionGoesBeforeTheOthers() = runBlocking<Unit> {
        val deluxe = hit("Espresso", "Sabrina Carpenter", "Short n' Sweet (Deluxe)", "2")
        val apple = Apple().apply {
            search = { ok(it, results(deluxe, espresso)) }
            albums = mapOf("1" to album(clip), "2" to album("deluxe"))
        }
        assertEquals(clip, apple.covers().find(song))
        assertEquals("deluxe", apple.covers().find(song.copy(id = "d", album = "Short n’ Sweet (Deluxe)")))
        // The other one's when its own has none.
        apple.albums = mapOf("1" to album(null), "2" to album("deluxe"))
        assertEquals("deluxe", apple.covers().find(song.copy(id = "o")))
    }

    @Test
    fun anAlbumIsAskedAboutOnce() = runBlocking<Unit> {
        val apple = Apple().apply {
            search = { ok(it, results(espresso, espresso, espresso)) }
            albums = mapOf("1" to album(null))
        }
        assertNull(apple.covers().find(song))
        assertEquals(1, apple.paths("/albums/").size)
    }

    @Test
    fun aFailedAlbumLookupIsNoMissButAnotherHitsClipStillCounts() = runBlocking<Unit> {
        val apple = Apple().apply {
            search = { ok(it, results(espresso, hit("Espresso", "Sabrina Carpenter", "Short n' Sweet (Deluxe)", "2"))) }
            albums = mapOf("1" to failing, "2" to album(null))
        }
        val covers = apple.covers()
        assertNull(covers.find(song))
        assertFalse(index.exists())
        apple.albums = mapOf("1" to failing, "2" to album("deluxe"))
        assertEquals("deluxe", covers.find(song))
        assertTrue(index.exists())
    }

    @Test
    fun anAlbumAppleDoesNotHaveIsAMiss() = runBlocking<Unit> {
        val apple = Apple().apply {
            search = { ok(it, results(espresso)) }
            albums = mapOf("1" to { r: Request -> reply(r, 404) })
        }
        val covers = apple.covers()
        assertNull(covers.find(song))
        assertEquals(1, apple.paths("/albums/").size)
        val asked = apple.asked.size
        assertNull(covers.find(song))
        assertEquals(asked, apple.asked.size)
        // The search itself answered that way is a failure.
        apple.search = { reply(it, 404) }
        val other = song.copy(id = "other")
        assertNull(covers.find(other))
        apple.hasTheClip()
        assertEquals(clip, covers.find(other))
    }

    @Test
    fun theTokenIsReusedUntilAMinuteBeforeItExpires() = runBlocking<Unit> {
        val apple = Apple().apply { tokenLasts = 3600 }
        val covers = apple.covers()
        val start = now
        covers.find(song)
        now = start + 3_539_000
        covers.find(song.copy(id = "b"))
        assertEquals(1, apple.pages)
        now = start + 3_540_000
        covers.find(song.copy(id = "c"))
        assertEquals(2, apple.pages)
    }

    @Test
    fun oneTokenIsFetchedForSeveralSongsAndAllAreRemembered() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        val songs = (1..8).map { song.copy(id = "s$it") }
        assertEquals(List(8) { clip }, songs.map { async(Dispatchers.IO) { covers.find(it) } }.awaitAll())
        assertEquals(1, apple.pages)
        apple.down = true
        val later = apple.covers()
        for (s in songs) assertEquals(clip, later.find(s))
        assertEquals(8, apple.searches)
    }

    @Test
    fun pagesWithoutATokenAreLeftAloneForHalfAnHour() = runBlocking<Unit> {
        val apple = Apple().apply {
            hasTheClip()
            tokenLasts = null
        }
        val covers = apple.covers()
        val start = now
        assertNull(covers.find(song))
        now = start + 1_799_000
        assertNull(covers.find(song))
        assertEquals(1, apple.pages)
        assertFalse(index.exists())
        // One that has run out is none.
        now = start + 1_800_000
        apple.tokenLasts = 0
        assertNull(covers.find(song))
        assertEquals(2, apple.pages)
        now += 1_800_000
        apple.tokenLasts = 3600
        assertEquals(clip, covers.find(song))
    }

    @Test
    fun aDroppedConnectionIsNotWaitedOut() = runBlocking<Unit> {
        val apple = Apple().apply {
            hasTheClip()
            down = true
        }
        val covers = apple.covers()
        assertNull(covers.find(song))
        apple.down = false
        apple.script = { throw IOException("dropped") }
        assertNull(covers.find(song))
        assertEquals(2, apple.pages)
        apple.script = null
        assertEquals(clip, covers.find(song))
    }

    @Test
    fun aRefusedTokenIsDroppedAndAppleLeftAloneForHalfAnHour() = runBlocking<Unit> {
        for (code in listOf(401, 403)) {
            val apple = Apple()
            val covers = apple.covers()
            val refused = song.copy(id = "refused$code")
            apple.search = { reply(it, code) }
            assertNull(covers.find(refused))
            val asked = apple.asked.size
            apple.hasTheClip()
            assertNull(covers.find(refused))
            assertEquals(asked, apple.asked.size)
            now += 1_800_000
            assertEquals(clip, covers.find(refused))
            assertEquals(2, apple.pages)
        }
    }

    @Test
    fun onlyTheLatestThreeThousandSongsAreRemembered() = runBlocking<Unit> {
        index.parentFile.mkdirs()
        index.writeText((1..3000).joinToString(",", "{", "}") { """"s$it":{"clip":"c$it","at":${now - 4000 + it}}""" })
        val apple = Apple().apply { hasTheClip() }
        assertEquals(clip, apple.covers().find(song))
        val kept = InnerTube.json.parseToJsonElement(index.readText()) as JsonObject
        assertEquals(3000, kept.size)
        assertFalse("s1" in kept)
        assertTrue("s2" in kept)
        assertTrue(song.id in kept)
    }

    @Test
    fun aDamagedIndexStartsEmpty() = runBlocking<Unit> {
        index.parentFile.mkdirs()
        for ((i, text) in listOf("{\"id\":{\"cl", "[]", "<html>", "", "{\"id\":7}").withIndex()) {
            index.writeText(text)
            val apple = Apple().apply { hasTheClip() }
            assertEquals(clip, apple.covers().find(song), "$i")
            assertEquals(1, apple.searches)
        }
    }

    @Test
    fun aCancelledSearchStopsAtOnceAndLeavesNothing() = runBlocking<Unit>(Dispatchers.IO) {
        val hanging = Hanging("{".toByteArray())
        val apple = Apple()
        val covers = apple.covers()
        apple.hanging = hanging
        apple.search = { hanging.answer(it) }
        val finding = launch { covers.find(song) }
        assertTrue(hanging.reading.await(10, TimeUnit.SECONDS))
        finding.cancelAndJoin()
        assertTrue(finding.isCancelled)
        assertEquals(0L, hanging.cancelled.count)
        assertFalse(index.exists())
        apple.hasTheClip()
        assertEquals(clip, covers.find(song))
    }

    @Test
    fun aDeletedIndexIsForgottenAndNotWrittenBack() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        covers.find(song)
        covers.find(song.copy(id = "other"))
        index.parentFile.deleteRecursively()
        assertEquals(clip, covers.find(song))
        assertEquals(3, apple.searches)
        assertEquals(setOf(song.id), (InnerTube.json.parseToJsonElement(index.readText()) as JsonObject).keys)
    }

    @Test
    fun anIndexDeletedDuringALookupOnlyGetsThatOne() = runBlocking<Unit> {
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        covers.find(song)
        apple.search = {
            index.delete()
            ok(it, results(espresso))
        }
        assertEquals(clip, covers.find(song.copy(id = "during")))
        assertEquals(setOf("during"), (InnerTube.json.parseToJsonElement(index.readText()) as JsonObject).keys)
    }

    @Test
    fun anIndexThatCannotBeWrittenIsStillKnown() = runBlocking<Unit> {
        // A file where its folder should be.
        index.parentFile.writeText("in the way")
        val apple = Apple().apply { hasTheClip() }
        val covers = apple.covers()
        assertEquals(clip, covers.find(song))
        assertEquals(clip, covers.find(song))
        assertEquals(1, apple.searches)
    }

    // The clips themselves.

    private fun box(type: String, size: Int, fill: Int): ByteArray =
        byteArrayOf(0, 0, (size shr 8).toByte(), size.toByte()) + type.toByteArray() + ByteArray(size - 8) { fill.toByte() }

    private fun head(fill: Int = 1) = box("ftyp", 24, fill) + box("moov", 700, fill)
    private fun part(fill: Int, size: Int = 20_000) = box("moof", 100, fill) + box("mdat", size, fill)

    private val base = "https://clips.example/a/"
    private val url = "${base}master.m3u8"

    /** Files under [base]; [asked] has what was asked for, less that. */
    private inner class Server(vararg files: Pair<String, ByteArray>) {
        val files = files.toMap().toMutableMap()
        val asked = CopyOnWriteArrayList<String>()

        /** Answers in place of the file, when it gives one. */
        @Volatile var instead: (Request) -> Response? = { null }
        @Volatile var hanging: Hanging? = null

        val client: OkHttpClient = OkHttpClient.Builder()
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) {
                    hanging?.cancelled?.countDown()
                }
            })
            .addInterceptor { chain ->
                val r = chain.request()
                val name = r.url.toString().removePrefix(base)
                asked += name
                instead(r) ?: this.files[name]?.let { reply(r, 200, it) } ?: reply(r, 404)
            }
            .build()

        fun covers(folderBytes: Long = 1_000_000, clipBytes: Long = 1_000_000) = AnimatedCovers(client, index, clips, { now }, folderBytes, clipBytes)
    }

    /** A playlist the way Apple writes them: byte ranges of one file, the init segment at its start. */
    private fun ranged(file: String) = (
        "#EXTM3U\n#EXT-X-MAP:URI=\"$file\",BYTERANGE=\"724@0\"\n#EXTINF:4.0,\n#EXT-X-BYTERANGE:100@724\n$file\n" +
            "#EXTINF:4.0,\n#EXT-X-BYTERANGE:100@824\n$file\n#EXT-X-ENDLIST\n"
        ).toByteArray()

    private fun playlist(init: String, vararg files: String) =
        ("#EXTM3U\n#EXT-X-MAP:URI=\"$init\"\n" + files.joinToString("") { "#EXTINF:4.0,\n$it\n" }).toByteArray()

    private val whole = head() + part(2) + part(3)

    /** A clip in one rendition, at `<name>.m3u8`. */
    private fun oneFile(name: String = "master", bytes: ByteArray = whole) = arrayOf("$name.m3u8" to ranged("$name.mp4"), "$name.mp4" to bytes)

    private fun inFolder(): List<String> = clips.list().orEmpty().toList()

    @Test
    fun theRightRenditionBecomesOneFile() = runBlocking<Unit> {
        val master = "#EXTM3U\n" + listOf(1080 to 4_000_000, 720 to 900_000, 720 to 1_500_000, 480 to 600_000).joinToString("") { (px, rate) ->
            "#EXT-X-STREAM-INF:BANDWIDTH=$rate,CODECS=\"avc1.64001f\",RESOLUTION=${px}x$px\nv/$px-$rate.m3u8\n"
        }
        val server = Server("master.m3u8" to master.toByteArray(), "v/720-1500000.m3u8" to ranged("x.mp4"), "v/x.mp4" to whole)
        val file = assertNotNull(server.covers().load(url, 600))
        // The init segment is in the file already: it is there once, and asked for once.
        assertContentEquals(whole, file.readBytes())
        assertEquals(listOf("master.m3u8", "v/720-1500000.m3u8", "v/x.mp4"), server.asked.toList())
        assertEquals(listOf(file.name), inFolder())
        assertEquals(clips, file.parentFile)
        assertEquals(now, file.lastModified())
    }

    @Test
    fun aSeparateInitSegmentGoesFirstUpToItsMoov() = runBlocking<Unit> {
        val server = Server(
            "master.m3u8" to playlist("init.mp4", "0.m4s", "1.m4s"),
            "init.mp4" to head() + box("sidx", 60, 9), "0.m4s" to part(2), "1.m4s" to part(3),
        )
        assertContentEquals(whole, server.covers().load(url, 600)?.readBytes())
        assertEquals(listOf("master.m3u8", "init.mp4", "0.m4s", "1.m4s"), server.asked.toList())
    }

    @Test
    fun anInitSegmentInALaterFileIsMovedToTheFront() = runBlocking<Unit> {
        val server = Server("master.m3u8" to playlist("1.mp4", "0.mp4", "1.mp4"), "0.mp4" to part(2), "1.mp4" to head() + part(3))
        assertContentEquals(whole, server.covers().load(url, 600)?.readBytes())
    }

    @Test
    fun aClipOnThePhoneIsUsedAgainWithoutARequest() = runBlocking<Unit> {
        val server = Server(*oneFile())
        val covers = server.covers()
        val file = assertNotNull(covers.load(url, 600))
        val asked = server.asked.size
        now += 60_000
        assertEquals(file, covers.load(url, 600))
        assertEquals(now, file.lastModified())
        assertEquals(file, server.covers().load(url, 600))
        assertEquals(asked, server.asked.size)
        // Another size is another file.
        assertTrue(file != covers.load(url, 1080))
        assertEquals(2, inFolder().size)
    }

    @Test
    fun aClipWantedTwiceAtOnceIsLoadedOnce() = runBlocking<Unit> {
        val server = Server(*oneFile())
        val covers = server.covers()
        val got = List(4) { async(Dispatchers.IO) { covers.load(url, 600) } }.awaitAll()
        assertNotNull(got.first())
        assertEquals(1, got.toSet().size)
        assertEquals(2, server.asked.size)
    }

    @Test
    fun aCutDownloadLeavesNothingAndALaterTryWorks() = runBlocking<Unit> {
        val server = Server(*oneFile())
        val covers = server.covers()
        fun half(r: Request, length: Long) = Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("")
            .body(Buffer().write(whole, 0, 9_000).asResponseBody(null, length)).build()
        val failures = listOf<(Request) -> Response>({ half(it, whole.size.toLong()) }, { reply(it, 503) }, { reply(it, 200) }, { throw IOException("dropped") })
        for (f in failures) {
            server.instead = { r -> if (r.url.encodedPath.endsWith(".mp4")) f(r) else null }
            assertNull(covers.load(url, 600))
            assertEquals(emptyList(), inFolder())
        }
        server.instead = { null }
        assertContentEquals(whole, covers.load(url, 600)?.readBytes())
    }

    @Test
    fun aCancelledDownloadStopsAtOnceAndLeavesNothing() = runBlocking<Unit>(Dispatchers.IO) {
        val hanging = Hanging(whole.copyOf(5_000))
        val server = Server(*oneFile())
        val covers = server.covers()
        server.hanging = hanging
        server.instead = { r -> if (r.url.encodedPath.endsWith(".mp4")) hanging.answer(r) else null }
        val loading = launch { covers.load(url, 600) }
        assertTrue(hanging.reading.await(10, TimeUnit.SECONDS))
        assertEquals(1, inFolder().size)
        loading.cancelAndJoin()
        assertTrue(loading.isCancelled)
        assertEquals(0L, hanging.cancelled.count)
        assertEquals(emptyList(), inFolder())
        server.instead = { null }
        assertContentEquals(whole, covers.load(url, 600)?.readBytes())
    }

    @Test
    fun aCancelledDownloadLeavesTheClipToTheOtherWhoWantsIt() = runBlocking<Unit>(Dispatchers.IO) {
        val hanging = Hanging(whole.copyOf(5_000))
        val server = Server(*oneFile())
        val covers = server.covers()
        server.hanging = hanging
        server.instead = { r -> if (r.url.encodedPath.endsWith(".mp4")) hanging.answer(r) else null }
        val first = launch { covers.load(url, 600) }
        assertTrue(hanging.reading.await(10, TimeUnit.SECONDS))
        // Started here and now, so it is waiting for the first by the next line.
        val second = async(start = CoroutineStart.UNDISPATCHED) { covers.load(url, 600) }
        assertEquals(2, server.asked.size)
        server.instead = { null }
        first.cancelAndJoin()
        assertTrue(first.isCancelled)
        val file = assertNotNull(second.await())
        assertContentEquals(whole, file.readBytes())
        assertEquals(listOf(file.name), inFolder())
        assertEquals(4, server.asked.size)
    }

    @Test
    fun whatCannotBeAClipIsNoFile() = runBlocking<Unit> {
        val hevc = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,CODECS=\"hvc1.2\",RESOLUTION=720x720\nv.m3u8\n"
        val server = Server(
            "hevc.m3u8" to hevc.toByteArray(), "ts.m3u8" to "#EXTM3U\n#EXTINF:4.0,\n0.ts\n".toByteArray(), "html.m3u8" to "<html>".toByteArray(),
        )
        val covers = server.covers()
        for (u in listOf("${base}hevc.m3u8", "${base}ts.m3u8", "${base}html.m3u8", "${base}gone.m3u8", "no address", "")) assertNull(covers.load(u, 600), u)
        assertEquals(emptyList(), inFolder())
    }

    @Test
    fun aClipTooLongIsNotKept() = runBlocking<Unit> {
        val server = Server(*oneFile())
        val covers = server.covers(clipBytes = whole.size - 1L)
        assertNull(covers.load(url, 600))
        // Nor when its length is not told beforehand.
        server.instead = { r ->
            if (!r.url.encodedPath.endsWith(".mp4")) {
                null
            } else {
                Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("").body(Buffer().write(whole).asResponseBody()).build()
            }
        }
        assertNull(covers.load(url, 600))
        assertEquals(emptyList(), inFolder())
        assertNotNull(server.covers(clipBytes = whole.size.toLong()).load(url, 600))
    }

    @Test
    fun theLeastRecentlyUsedClipsMakeRoom() = runBlocking<Unit> {
        val server = Server(*oneFile("a"), *oneFile("b"), *oneFile("c"))
        clips.mkdirs()
        val foreign = File(clips, "other.mp4").apply {
            writeBytes(ByteArray(500_000))
            setLastModified(now - days(9))
        }
        val covers = server.covers(folderBytes = whole.size * 5L / 2)
        val a = assertNotNull(covers.load("${base}a.m3u8", 600))
        now += 60_000
        val b = assertNotNull(covers.load("${base}b.m3u8", 600))
        now += 60_000
        assertEquals(a, covers.load("${base}a.m3u8", 600))
        now += 60_000
        val c = assertNotNull(covers.load("${base}c.m3u8", 600))
        assertTrue(a.isFile)
        assertFalse(b.isFile)
        assertTrue(c.isFile)
        // Even one that is over the limit alone is handed out, and stays.
        now += 60_000
        val alone = assertNotNull(server.covers(folderBytes = 10).load("${base}b.m3u8", 600))
        assertEquals(setOf(foreign.name, alone.name), inFolder().toSet())
    }

    @Test
    fun oldUnfinishedFilesAreClearedOut() = runBlocking<Unit> {
        clips.mkdirs()
        fun left(id: Char, age: Long) = File(clips, "${CoverClips.name("x", 1)}.${"$id".repeat(8)}-0000-0000-0000-000000000000.part").apply {
            writeText("half")
            setLastModified(now - age)
        }
        val old = left('a', 3_700_000)
        val recent = left('b', 60_000)
        val file = assertNotNull(Server(*oneFile()).covers().load(url, 600))
        assertFalse(old.exists())
        assertEquals(setOf(recent.name, file.name), inFolder().toSet())
    }

    @Test
    fun anEmptiedFolderIsMadeAgain() = runBlocking<Unit> {
        val server = Server(*oneFile())
        val covers = server.covers()
        val file = assertNotNull(covers.load(url, 600))
        clips.parentFile.deleteRecursively()
        assertEquals(file, covers.load(url, 600))
        assertContentEquals(whole, file.readBytes())
        assertEquals(4, server.asked.size)
    }

    @Test
    fun aFolderEmptiedDuringADownloadGivesAWholeFileOrNone() = runBlocking<Unit> {
        val server = Server("master.m3u8" to playlist("0.mp4", "0.mp4", "1.mp4"), "0.mp4" to head() + part(2), "1.mp4" to part(3))
        val covers = server.covers()
        server.instead = { r ->
            if (r.url.encodedPath.endsWith("1.mp4")) clips.deleteRecursively()
            null
        }
        // Some systems don't delete a file that is being written.
        covers.load(url, 600)?.let { assertContentEquals(whole, it.readBytes()) }
        server.instead = { null }
        assertContentEquals(whole, covers.load(url, 600)?.readBytes())
    }

    // The clip of a song that is on the phone.

    /** Writes the index as an earlier start of the app left it. */
    private fun remembered(vararg entries: Pair<String, String?>, at: Long = now) {
        index.parentFile.mkdirs()
        index.writeText(entries.joinToString(",", "{", "}") { (id, clip) -> """"$id":{"clip":${clip?.let { "\"$it\"" }},"at":$at}""" })
    }

    @Test
    fun theKeptClipOfASongIsTheLoadedFile() = runBlocking<Unit> {
        // Found long ago: it doesn't matter.
        remembered(song.id to url, "miss" to null, at = now - days(400))
        val server = Server(*oneFile())
        val covers = server.covers()
        assertNull(covers.kept(song, 600))
        val file = assertNotNull(covers.load(url, 600))
        val asked = server.asked.size
        now += 60_000
        assertEquals(file, covers.kept(song, 600))
        assertEquals(now, file.lastModified())
        assertEquals(file, covers.kept(song.copy(artist = "", album = null), 600))
        assertNull(covers.kept(song, 1080))
        assertNull(covers.kept(song.copy(id = "miss"), 600))
        assertNull(covers.kept(song.copy(id = "unknown"), 600))
        file.delete()
        assertNull(covers.kept(song, 600))
        assertEquals(asked, server.asked.size)
    }

    @Test
    fun aKeptClipCountsAsUsed() = runBlocking<Unit> {
        remembered(song.id to "${base}a.m3u8")
        val server = Server(*oneFile("a"), *oneFile("b"), *oneFile("c"))
        val covers = server.covers(folderBytes = whole.size * 5L / 2)
        val a = assertNotNull(covers.load("${base}a.m3u8", 600))
        now += 60_000
        val b = assertNotNull(covers.load("${base}b.m3u8", 600))
        now += 60_000
        assertEquals(a, covers.kept(song, 600))
        now += 60_000
        assertNotNull(covers.load("${base}c.m3u8", 600))
        assertTrue(a.isFile)
        assertFalse(b.isFile)
    }
}
