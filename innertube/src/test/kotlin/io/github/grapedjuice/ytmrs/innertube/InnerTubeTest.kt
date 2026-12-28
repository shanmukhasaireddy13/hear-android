package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InnerTubeTest {
    @Serializable
    private data class Sample(val title: String, val subtitle: String? = null)

    @Test
    fun jsonSkipsUnknownKeys() {
        val parsed = InnerTube.json.decodeFromString<Sample>("""{"title":"Song","extra":{"a":1}}""")
        assertEquals("Song", parsed.title)
        assertNull(parsed.subtitle)
    }

    @Test
    fun baseUrlIsHttps() {
        assertTrue(InnerTube.BASE_URL.startsWith("https://"))
    }
}
