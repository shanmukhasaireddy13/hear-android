package io.github.grapedjuice.ytmrs.innertube

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SponsorBlockTest {
    private val answer = """[
        {"videoID":"other","segments":[{"segment":[0,30],"actionType":"skip","videoDuration":200}]},
        {"videoID":"song","segments":[
            {"segment":[180.5,200],"actionType":"skip","videoDuration":200.2},
            {"segment":[0,12.25],"actionType":"skip","videoDuration":0},
            {"segment":[40,60],"actionType":"mute"},
            {"segment":[70,70.4],"actionType":"skip"},
            {"segment":[80],"actionType":"skip"}
        ]}
    ]"""

    private var asked: Request? = null

    private fun server(code: Int, body: String) = SponsorBlock(
        OkHttpClient.Builder().addInterceptor { chain ->
            asked = chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
        }.build(),
    )

    @Test fun `the video's own skips come in order, the rest is left out`() {
        assertEquals(listOf(Segment(0.0, 12.25), Segment(180.5, 200.0, 200.2)), SponsorBlock.parse(answer, "song"))
        assertEquals(emptyList(), SponsorBlock.parse(answer, "neither"))
    }

    @Test fun `only the start of the hash is asked for`() = runBlocking {
        assertEquals(2, server(200, answer).segments("song").size)
        val url = asked!!.url
        assertEquals(listOf("api", "skipSegments", SponsorBlock.prefix("song")), url.pathSegments)
        assertEquals(4, SponsorBlock.prefix("song").length)
        assertFalse("song" in url.toString().substringAfter("skipSegments/").substringBefore('?'))
        assertEquals("""["music_offtopic","sponsor","selfpromo","interaction"]""", url.queryParameter("categories"))
        assertEquals("skip", url.queryParameter("actionType"))
    }

    @Test fun `the hash is the real one`() {
        // echo -n abc | sha256sum
        assertEquals("ba78", SponsorBlock.prefix("abc"))
    }

    @Test fun `none marked is no failure, anything else is`() {
        runBlocking { assertEquals(emptyList(), server(404, "Not Found").segments("song")) }
        assertFailsWith<IOException> { runBlocking { server(500, "").segments("song") } }
        assertFailsWith<IOException> { runBlocking { server(200, "<html>").segments("song") } }
    }

    @Test fun `a segment from another cut does not fit`() {
        assertTrue(Segment(0.0, 5.0, 200.0).fits(202.9))
        assertFalse(Segment(0.0, 5.0, 200.0).fits(203.1))
        assertTrue(Segment(0.0, 5.0).fits(90.0))
    }
}
