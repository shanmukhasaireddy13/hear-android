package io.github.grapedjuice.ytmrs.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.util.Base64

class CoverUrisTest {
    private fun raw(s: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(s.toByteArray())

    @Test
    fun aCoversAddressComesBackAsItWas() {
        for (url in listOf(
            "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj",
            "https://yt3.ggpht.com/x/y?z=1",
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg?sqp=a&rs=b",
        )) {
            val name = assertNotNull(CoverUris.name(url), url)
            // One part of a path, with nothing in it to escape.
            assertTrue(name.all { it.isLetterOrDigit() || it == '-' || it == '_' }, name)
            assertEquals(url, CoverUris.url(name))
        }
    }

    @Test
    fun nothingElseIsLoadedForAnotherApp() {
        for (url in listOf(
            "http://lh3.googleusercontent.com/abc",
            "https://example.com/a.jpg",
            "https://googleusercontent.com.example.com/a.jpg",
            "https://notytimg.com/a.jpg",
            "https://i.ytimg.com@example.com/a.jpg",
            "file:///data/data/io.github.grapedjuice.ytmrs/files/queue.json",
            "content://other/1",
            "",
        )) {
            assertNull(CoverUris.name(url), url)
            // Not even when the name is made by hand.
            assertNull(CoverUris.url(raw(url)), url)
        }
        assertNull(CoverUris.name(null))
        assertNull(CoverUris.url("not base64!"))
    }
}
