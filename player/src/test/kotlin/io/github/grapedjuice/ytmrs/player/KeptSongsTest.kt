package io.github.grapedjuice.ytmrs.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.DefaultContentMetadata
import java.io.File
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Which songs lists draw as playable offline: the ones the cache holds a whole file of, as it changes. */
@OptIn(UnstableApi::class)
class KeptSongsTest {
    private val files = HashMap<String, ArrayList<CacheSpan>>()
    private var on = true
    private val kept = KeptSongs { on }
    private val evictor = SongEvictor(10_000, kept)
    private var source = "VisionOs"

    /** A cache that knows its pieces and tells the evictor of them as the real one does: once they are there, or gone. */
    private val cache: Cache = Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args[0]
            "getContentMetadata" -> {
                val size = SongKey.parse(args[0] as String)!!.second
                val m = ContentMetadataMutations().set(SongCopies.WANT, "Play").set(SongCopies.SOURCE, source)
                DefaultContentMetadata().copyWithMutationsApplied(ContentMetadataMutations.setContentLength(m, size))
            }
            "isCached" -> files[args[0] as String].orEmpty().sumOf { it.length } >= (args[2] as Long)
            "removeSpan" -> remove(args[0] as CacheSpan)
            else -> error(method.name)
        }
    } as Cache

    private fun add(key: String, position: Long, length: Long, touched: Long = 0): CacheSpan {
        val span = CacheSpan(key, position, length, touched, File(key))
        files.getOrPut(key) { ArrayList() } += span
        evictor.onSpanAdded(cache, span)
        return span
    }

    private fun remove(span: CacheSpan) {
        files.getValue(span.key) -= span
        evictor.onSpanRemoved(cache, span)
    }

    private val song = SongKey.youtube("song", 251, 1000)

    @Test fun `a song is there once every byte of it is, and gone with the first that goes`() {
        evictor.onCacheInitialized()
        add(song, 0, 600)
        assertEquals(emptySet(), kept.ids.value)
        val last = add(song, 600, 400)
        assertEquals(setOf("song"), kept.ids.value)
        remove(last)
        assertEquals(emptySet(), kept.ids.value)
    }

    @Test fun `what was there already is told when the cache is open`() {
        add(song, 0, 1000)
        add(SongKey.youtube("half", 251, 1000), 0, 500)
        assertEquals(emptySet(), kept.ids.value)
        evictor.onCacheInitialized()
        assertEquals(setOf("song"), kept.ids.value)
    }

    @Test fun `playing it again changes nothing`() {
        evictor.onCacheInitialized()
        val span = add(song, 0, 1000)
        val before = kept.ids.value
        evictor.onSpanTouched(cache, span, CacheSpan(song, 0, 1000, 5, File(song)))
        assertSame(before, kept.ids.value)
    }

    @Test fun `songs that make room for others go`() {
        evictor.onCacheInitialized()
        add(song, 0, 1000, touched = 1)
        add(SongKey.youtube("other", 140, 900), 0, 900, touched = 2)
        assertEquals(setOf("song", "other"), kept.ids.value)
        evictor.setMax(cache, 950)
        assertEquals(setOf("other"), kept.ids.value)
    }

    @Test fun `one of two files of a song is enough`() {
        evictor.onCacheInitialized()
        val opus = add(song, 0, 1000)
        val aac = add(SongKey.youtube("song", 140, 900), 0, 900)
        remove(opus)
        assertEquals(setOf("song"), kept.ids.value)
        remove(aac)
        assertEquals(emptySet(), kept.ids.value)
    }

    @Test fun `a source's file doesn't count, as it can't be played without asking`() {
        evictor.onCacheInitialized()
        add("song|sources|home", 0, 1000)
        assertEquals(emptySet(), kept.ids.value)
    }

    @Test fun `nor does one of YouTube's that nothing says enough about`() {
        evictor.onCacheInitialized()
        source = "Gone"
        add(song, 0, 1000)
        assertEquals(emptySet(), kept.ids.value)
        // Noted when it is read again.
        source = "VisionOs"
        kept.added(cache, song)
        assertEquals(setOf("song"), kept.ids.value)
    }

    @Test fun `a copy that would not play is no longer counted on`() {
        evictor.onCacheInitialized()
        val span = add(song, 0, 1000)
        kept.doubted("song")
        assertEquals(emptySet(), kept.ids.value)
        // It goes, and is fetched afresh.
        remove(span)
        add(song, 0, 1000)
        assertEquals(setOf("song"), kept.ids.value)
    }

    @Test fun `with keeping songs switched off none is there`() {
        evictor.onCacheInitialized()
        on = false
        add(song, 0, 1000)
        assertEquals(emptySet(), kept.ids.value)
    }
}
