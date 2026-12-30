package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.DefaultContentMetadata
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Want
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(UnstableApi::class)
class SongCacheTest {
    /** A cache with one file in it, of which the bytes up to [cached] are there. */
    private fun cache(length: Long?, want: String, cached: Long): Cache {
        var m = ContentMetadataMutations().set(SongCopies.WANT, want)
        if (length != null) m = ContentMetadataMutations.setContentLength(m, length)
        val metadata = DefaultContentMetadata().copyWithMutationsApplied(m)
        return fake { name, args ->
            when (name) {
                "getContentMetadata" -> metadata
                "isCached" -> (args[1] as Long) + (args[2] as Long) <= cached
                else -> error(name)
            }
        }
    }

    private fun fake(answer: (String, Array<Any?>) -> Any?): Cache =
        Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { self, method, args ->
            when (method.name) {
                "hashCode" -> System.identityHashCode(self)
                "equals" -> self === args[0]
                else -> answer(method.name, args ?: emptyArray())
            }
        } as Cache

    @Test fun `a file is named by its song, format and size`() {
        val key = SongKey.youtube("abc-_123", 251, 3_500_000)
        assertEquals(251 to 3_500_000L, SongKey.parse(key))
        assertTrue(key.startsWith(SongKey.prefix("abc-_123")))
        // Another format, another upload of the same format, another song: never the same file.
        assertEquals(4, setOf(key, SongKey.youtube("abc-_123", 140, 3_500_000), SongKey.youtube("abc-_123", 251, 3_500_001), SongKey.youtube("abc", 251, 3_500_000)).size)
        assertFalse(key.startsWith(SongKey.prefix("abc")))
    }

    @Test fun `a source's file has the source's name for it`() {
        val audio = Resolved.External(provider = "sources", key = "home/42", url = "https://example.com/a?token=secret")
        val key = SongKey.external("song", audio)
        assertEquals("song|sources|home/42", key)
        assertNull(SongKey.parse(key), "never taken for one of YouTube's")
        assertNotEquals(key, SongKey.external("song", audio.copy(key = "home/43")))
    }

    @Test fun `only a file with every byte there is whole`() {
        val key = SongKey.youtube("song", 251, 1000)
        assertEquals(SongCopy(key, 251, 1000, Want.Play), SongCopies.whole(cache(1000, "Play", 1000), key))
        assertNull(SongCopies.whole(cache(1000, "Play", 999), key), "its last byte is missing")
        assertNull(SongCopies.whole(cache(null, "Play", 1000), key), "its length was never known")
        assertNull(SongCopies.whole(cache(900, "Play", 1000), key), "another length than its name says")
        assertNull(SongCopies.whole(cache(1000, "Other", 1000), key), "nothing says what it was picked for")
        assertNull(SongCopies.whole(cache(1000, "Play", 1000), "song|sources|home/42"))
    }

    private fun noted(m: ContentMetadataMutations) = DefaultContentMetadata().copyWithMutationsApplied(m)

    private fun old(source: Source, figure: String = "-3.5") =
        ContentMetadataMutations().set(SongCopies.SOURCE, source.name).set(SongCopies.LOUDNESS, figure)

    @Test fun `an old figure of the web player is corrected`() {
        assertEquals(3.5f, SongCopies.loudness(noted(old(Source.WebMusicSignedIn))))
        assertEquals(-3.5f, SongCopies.loudness(noted(old(Source.VisionOs))))
        assertNull(SongCopies.loudness(noted(old(Source.WebMusicSignedIn, ""))))
    }

    @Test fun `a new figure is not shifted`() {
        val m = ContentMetadataMutations().set(SongCopies.SOURCE, Source.WebMusicSignedIn.name)
        assertEquals(-3.5f, SongCopies.loudness(noted(SongCopies.noteLoudness(m, -3.5f))))
        assertNull(SongCopies.loudness(noted(SongCopies.noteLoudness(m, null))))
        // Noted anew over an old figure.
        val again = noted(old(Source.WebMusicSignedIn)).copyWithMutationsApplied(SongCopies.noteLoudness(ContentMetadataMutations(), 2f))
        assertEquals(2f, SongCopies.loudness(again))
    }

    @Test fun `a copy does for the quality wanted or a lower one`() {
        val saver = SongCopy("s", 249, 1, Want.Saver)
        val play = SongCopy("p", 251, 2, Want.Play)
        val high = SongCopy("h", 774, 3, Want.High)
        assertEquals(play, SongCopies.choose(listOf(saver, play), Want.Play, online = true))
        assertEquals(play, SongCopies.choose(listOf(saver, play), Want.Saver, online = true), "the better one, being here")
        assertEquals(high, SongCopies.choose(listOf(play, high), Want.Play, online = true))
        assertNull(SongCopies.choose(listOf(saver, play), Want.High, online = true), "there may be a better one")
        assertEquals(play, SongCopies.choose(listOf(saver, play), Want.High, online = false), "offline any will do")
        assertNull(SongCopies.choose(emptyList(), Want.Play, online = false))
    }

    @Test fun `standard AAC does not stand in for Opus with a network`() {
        for (picked in listOf(Want.Aac, Want.Play)) {
            for (itag in listOf(140, 139)) {
                val aac = listOf(SongCopy("a", itag, 1, picked))
                for (want in listOf(Want.Play, Want.High, Want.HighOpus)) {
                    assertNull(SongCopies.choose(aac, want, online = true), "$itag kept as $picked, wanted as $want")
                    assertEquals(aac[0], SongCopies.choose(aac, want, online = false), "offline any will do")
                }
            }
            val aac = SongCopy("a", 140, 1, picked)
            assertEquals(aac, SongCopies.choose(listOf(aac), Want.Aac, online = true))
            assertEquals(aac, SongCopies.choose(listOf(aac), Want.Saver, online = true))
        }
    }

    @Test fun `standard AAC does where there is no Opus to be had`() {
        val aac = SongCopy("a", 140, 1, Want.Aac)
        assertEquals(aac, SongCopies.choose(listOf(aac), Want.Play, online = true, opus = false))
        assertNull(SongCopies.choose(listOf(aac), Want.High, online = true, opus = false), "still a lesser one")
    }

    @Test fun `a better copy is taken before the codec wanted`() {
        val high = SongCopy("h", 141, 1, Want.High)
        val opus = SongCopy("o", 251, 2, Want.Play)
        for (copies in listOf(listOf(high, opus), listOf(opus, high))) {
            assertEquals(high, SongCopies.choose(copies, Want.Play, online = true))
        }
    }

    @Test fun `offline the codec wanted is taken too`() {
        val opus = SongCopy("o", 251, 1, Want.Play)
        val aac = SongCopy("a", 140, 2, Want.Aac)
        for (copies in listOf(listOf(opus, aac), listOf(aac, opus))) {
            assertEquals(opus, SongCopies.choose(copies, Want.Play, online = false))
            assertEquals(aac, SongCopies.choose(copies, Want.Aac, online = false))
        }
    }

    @Test fun `256 kbps AAC does for Opus`() {
        val best = SongCopy("h", 141, 1, Want.High)
        assertEquals(best, SongCopies.choose(listOf(best), Want.Play, online = true))
        assertEquals(best, SongCopies.choose(listOf(best), Want.High, online = true))
    }

    @Test fun `of equally good copies the codec wanted is taken`() {
        val opus = SongCopy("o", 251, 1, Want.Play)
        val aac = SongCopy("a", 140, 2, Want.Aac)
        for (copies in listOf(listOf(opus, aac), listOf(aac, opus))) {
            assertEquals(opus, SongCopies.choose(copies, Want.Play, online = true))
            assertEquals(aac, SongCopies.choose(copies, Want.Aac, online = true))
        }
    }

    @Test fun `a copy is not blamed for what is not its doing`() {
        val external = Resolved.External(provider = "sources", key = "1", url = "https://example.com/1")
        assertTrue(SongCache.mayBeTheCopy(listOf(IOException("malformed"))))
        assertFalse(SongCache.mayBeTheCopy(listOf(ResolveFailed("a", IOException()))))
        assertFalse(SongCache.mayBeTheCopy(listOf(IOException(), StreamRefused("a", Source.VisionOs))))
        assertTrue(SongCache.mayBeTheCopy(listOf(ExternalFailed(Track(id = "a", title = "A"), external, IOException()))), "kept from the person's own source")
    }

    @Test fun `sizes are the ones offered`() {
        assertTrue(SongCacheSize.DEFAULT_MB in SongCacheSize.CHOICES)
        assertEquals(0, SongCacheSize.nearest(-5))
        assertEquals(10240, SongCacheSize.nearest(Int.MAX_VALUE))
        assertEquals(1024, SongCacheSize.nearest(1024))
        assertEquals(10L * 1024 * 1024 * 1024, SongCacheSize.bytes(10240))
    }

    @Test fun `what was read longest ago makes room`() {
        val evictor = SongEvictor(100)
        val there = ArrayList<String>()
        lateinit var cache: Cache
        cache = fake { name, args ->
            check(name == "removeSpan")
            val span = args[0] as CacheSpan
            there -= span.key
            evictor.onSpanRemoved(cache, span)
        }
        fun span(key: String, length: Long, touched: Long) = CacheSpan(key, 0, length, touched, File(key))
        fun add(s: CacheSpan) {
            there += s.key
            evictor.onSpanAdded(cache, s)
        }
        val a = span("a", 40, 1)
        add(a)
        add(span("b", 40, 2))
        // Played again, so no longer the oldest.
        evictor.onSpanTouched(cache, a, span("a", 40, 3))
        evictor.onStartFile(cache, "c", 0, 30)
        assertEquals(listOf("a"), there)
        add(span("c", 30, 4))
        assertEquals(listOf("a", "c"), there)
        evictor.setMax(cache, 35)
        assertEquals(listOf("c"), there, "a smaller size makes room at once")
        evictor.setMax(null, 1000)
        add(span("d", 500, 5))
        assertEquals(listOf("c", "d"), there)
    }
}
