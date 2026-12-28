package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LikeStatusTest {
    private val page = File("src/test/resources/fixtures/next.json").readText()

    @Test
    fun readsTheSongsOwnButton() {
        assertEquals(false, LikeStatus.of(Json.parseToJsonElement(page), "JhulBGMA7G4"))
        val liked = page.replaceFirst("\"likeStatus\":\"INDIFFERENT\"", "\"likeStatus\":\"LIKE\"")
        assertEquals(true, LikeStatus.of(Json.parseToJsonElement(liked), "JhulBGMA7G4"))
    }

    @Test
    fun saysNothingAboutAnotherSong() {
        assertNull(LikeStatus.of(Json.parseToJsonElement(page), "aaaaaaaaaaa"))
        assertNull(LikeStatus.of(null, "JhulBGMA7G4"))
    }
}
