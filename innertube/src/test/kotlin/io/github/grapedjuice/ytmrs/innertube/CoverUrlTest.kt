package io.github.grapedjuice.ytmrs.innertube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoverUrlTest {
    @Test
    fun sizesRoundUpToABucket() {
        assertEquals(256, coverBucket(1))
        assertEquals(256, coverBucket(144))
        assertEquals(256, coverBucket(256))
        assertEquals(544, coverBucket(257))
        assertEquals(544, coverBucket(432))
        assertEquals(1200, coverBucket(545))
        assertEquals(1200, coverBucket(1140))
        assertEquals(1200, coverBucket(4000))
    }

    @Test
    fun googleCoversAskForTheBucket() {
        val base = "https://lh3.googleusercontent.com/abc"
        val thumbs = listOf(Thumb("$base=w60-h60-l90-rj", 60, 60), Thumb("$base=w120-h120-l90-rj", 120, 120), Thumb("$base=w544-h544-l90-rj", 544, 544))
        assertEquals("$base=w256-h256-l90-rj", coverUrl(thumbs, 144))
        assertEquals("$base=w544-h544-l90-rj", coverUrl(thumbs, 432))
        assertEquals("$base=w1200-h1200-l90-rj", coverUrl(thumbs, 744))
        // A square crop stays one, from either form of the options.
        val face = "https://yt3.ggpht.com/xyz"
        assertEquals("$face=w544-h544-p-l90-rj", coverUrl(listOf(Thumb("$face=s88-c-k-c0x00ffffff-no-rj", 88, 88)), 400))
        assertEquals("$face=w1200-h1200-p-l90-rj", coverUrl(listOf(Thumb("$face=w120-h120-p-l90-rj", 120, 120)), 900))
        assertEquals(listOf("$base=w544-h544-l90-rj"), coverUrls(thumbs, 300))
    }

    @Test
    fun videoThumbnailsDropTheSmallCropAndAskBigger() {
        val q = "?sqp=-oaymwEbCKgBEF5IVfKriqkDDggBFQAAiEIYAXABwAEG&rs=AOn4CLB"
        val thumbs = listOf(
            Thumb("https://i.ytimg.com/vi/abc123/hqdefault.jpg$q", 168, 94),
            Thumb("https://i.ytimg.com/vi/abc123/hqdefault.jpg$q", 336, 188),
        )
        assertEquals(
            listOf(
                "https://i.ytimg.com/vi/abc123/maxresdefault.jpg",
                "https://i.ytimg.com/vi/abc123/hqdefault.jpg",
                "https://i.ytimg.com/vi/abc123/hqdefault.jpg$q",
            ),
            coverUrls(thumbs, 744),
        )
        assertEquals("https://i.ytimg.com/vi/abc123/maxresdefault.jpg", coverUrl(thumbs, 400))
        // Rows get the small 16:9 one.
        assertEquals("https://i.ytimg.com/vi/abc123/mqdefault.jpg", coverUrl(thumbs, 144))
        // A listed hq720 is there for sure and as large as the full one.
        assertEquals("https://i.ytimg.com/vi/v1/hq720.jpg", coverUrl(listOf(Thumb("https://i.ytimg.com/vi/v1/hq720.jpg?sqp=x", 686, 386)), 1200))
        // The webp folder maps to the same image.
        assertEquals("https://i.ytimg.com/vi/w1/maxresdefault.jpg", coverUrl(listOf(Thumb("https://i.ytimg.com/vi_webp/w1/sddefault.webp", 640, 480)), 1200))
        // The player's own 1200 URL comes back to itself, and rows of it to the small one.
        val art = "https://i.ytimg.com/vi/abc123/maxresdefault.jpg"
        assertEquals(art, coverUrl(listOf(Thumb(art, 1200, 1200)), 1200))
        assertEquals("https://i.ytimg.com/vi/abc123/mqdefault.jpg", coverUrl(listOf(Thumb(art, 1200, 1200)), 168))
    }

    @Test
    fun missingSizesFallBackToTheOneEveryVideoHas() {
        assertEquals(
            listOf("https://i.ytimg.com/vi/a/maxresdefault.jpg", "https://i.ytimg.com/vi/a/hqdefault.jpg"),
            coverFallbacks("https://i.ytimg.com/vi/a/maxresdefault.jpg"),
        )
        assertEquals(listOf("https://i.ytimg.com/vi/a/hqdefault.jpg"), coverFallbacks("https://i.ytimg.com/vi/a/hqdefault.jpg"))
        assertEquals(listOf("https://i.ytimg.com/vi/a/hqdefault.jpg?sqp=1"), coverFallbacks("https://i.ytimg.com/vi/a/hqdefault.jpg?sqp=1"))
        assertEquals(listOf("https://lh3.googleusercontent.com/x=w544-h544"), coverFallbacks("https://lh3.googleusercontent.com/x=w544-h544"))
        assertTrue(ytimgLetterboxed("https://i.ytimg.com/vi/a/hqdefault.jpg"))
        assertTrue(ytimgLetterboxed("https://i.ytimg.com/vi/a/sddefault.jpg"))
        assertFalse(ytimgLetterboxed("https://i.ytimg.com/vi/a/hqdefault.jpg?sqp=1"))
        assertFalse(ytimgLetterboxed("https://i.ytimg.com/vi/a/maxresdefault.jpg"))
        assertFalse(ytimgLetterboxed("https://lh3.googleusercontent.com/x=w544-h544"))
    }

    @Test
    fun noThumbsNoUrl() {
        assertEquals(emptyList(), coverUrls(emptyList(), 544))
        assertEquals(null, coverUrl(emptyList(), 544))
    }
}
