package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The page of an artist's songs in the library, answered by a made-up server. */
class LibraryArtistPageTest {
    private fun row(id: String) =
        """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $id","navigationEndpoint":{"watchEndpoint":{"videoId":"$id"}}}]}}}]}}"""

    /** Play and Shuffle take the songs that are loaded, so a page of them would leave out the rest. */
    @Test
    fun allOfThemAreThereWithoutScrolling() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = req.body?.let { b -> Buffer().also(b::writeTo).readUtf8() }.orEmpty()
            val answer = when {
                "PAGE2" in body -> """{"continuationContents":{"musicShelfContinuation":{"contents":[${row("c")}]}}}"""
                "MPLAUC1" in body -> """{"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[${row("a")},${row("b")}],"continuations":[{"nextContinuationData":{"continuation":"PAGE2"}}]}}]}}}}]}}}"""
                else -> "\"INNERTUBE_CONTEXT_GL\":\"US\",\"VISITOR_DATA\":\"VIS\",\"INNERTUBE_CLIENT_VERSION\":\"1.20260101.00.00\""
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("").body(answer.toResponseBody("text/plain".toMediaType())).build()
        }.build()
        val pages = PageData(InnerTube(client).also { it.account = Session("SAPISID=abc123", visitorData = "V") }, CoroutineScope(Dispatchers.Default))
        val load = runBlocking { withTimeout(10_000) { pages.playlist("MPLAUC1").state.first { it !is Load.Loading } } }
        val page = (load as Load.Ready).value
        assertEquals(listOf("a", "b", "c"), page.items.map { it.id })
        assertNull(page.token)
        assertEquals(3L, page.head.count)
    }
}
