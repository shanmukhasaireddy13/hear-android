package io.github.grapedjuice.ytmrs.player

import androidx.media3.exoplayer.dash.manifest.DashManifest
import androidx.media3.exoplayer.dash.manifest.Location
import androidx.media3.exoplayer.dash.manifest.Period
import io.github.grapedjuice.ytmrs.innertube.AudioStream
import io.github.grapedjuice.ytmrs.innertube.NeedsAccount
import io.github.grapedjuice.ytmrs.innertube.Refused
import io.github.grapedjuice.ytmrs.innertube.Resolved
import io.github.grapedjuice.ytmrs.innertube.Source
import io.github.grapedjuice.ytmrs.innertube.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AudioProviderTest {
    private val song = Track("a1", "First")
    private val youtube = Resolved.File(AudioStream("u", 251, 1000, 1000, null, "audio/webm", "ua"), Source.VisionOs)
    private val request = AudioRequest(song, AudioRequest.Purpose.Play, Quality.Standard)
    private var now = 0L

    private fun audio(key: String = "k", provider: String = "one", url: String = "https://example.com/$key", expiresAt: Long? = null) =
        Resolved.External(provider, key, url, expiresAt = expiresAt)

    /** A provider that answers with [answer], and remembers what it was asked and told. */
    private class Fake(override val id: String = "one", val pieces: DashManifest? = null, val answer: suspend (AudioRequest) -> Resolved.External?) : AudioProvider {
        val asked = ArrayList<AudioRequest>()
        val failed = ArrayList<Pair<String, Throwable>>()

        override suspend fun find(request: AudioRequest): Resolved.External? {
            asked += request
            return answer(request)
        }

        override fun failed(track: Track, audio: Resolved.External, error: Throwable) {
            failed += audio.key to error
        }

        override fun pieces(audio: Resolved.External): DashManifest? = pieces
    }

    /** Long waits by default: a test that needs one to run out would hang, and fail. */
    private fun providers(vararg p: AudioProvider, headStart: Long = 60_000, youtubeAfter: Long = 30_000, lastChance: Long = 60_000) =
        AudioProviders(headStart, youtubeAfter, lastChance, clock = { now }).also { a -> p.forEach(a::add) }

    private fun <T> quickly(block: suspend () -> T): T = runBlocking { withTimeout(10_000) { block() } }

    @Test
    fun withNoProviderItIsYouTubes() {
        val all = providers()
        assertTrue(all.none)
        assertSame(youtube, quickly { all.play(request) { youtube } })
        assertNull(quickly { all.download(request) })
    }

    @Test
    fun oneThatIsThereMayStillHaveNothing() {
        assertFalse(providers().mayHave(song))
        assertTrue(providers(Fake { null }).mayHave(song))
        // The account's own uploads are asked of none.
        assertFalse(providers(Fake { null }).mayHave(song.copy(uploadEntity = "e")))
        val off = object : AudioProvider {
            override val id = "off"
            override suspend fun find(request: AudioRequest): Resolved.External? = null
            override fun mayHave(track: Track) = false
        }
        assertFalse(providers(off).none)
        assertFalse(providers(off).mayHave(song))
        assertTrue(providers(off, Fake { null }).mayHave(song))
    }

    @Test
    fun aProvidersAudioIsUsed() {
        val p = Fake { audio() }
        val all = providers(p)
        assertEquals(audio(), quickly { all.play(request) { error("YouTube was not needed") } })
        assertEquals(audio(), quickly { all.download(request.copy(purpose = AudioRequest.Purpose.Download)) })
        assertEquals(listOf(AudioRequest.Purpose.Play, AudioRequest.Purpose.Download), p.asked.map { it.purpose })
        all.remove("one")
        assertSame(youtube, quickly { all.play(request) { youtube } })
        assertEquals(2, p.asked.size)
    }

    @Test
    fun declinedItIsTheNextOnesOrYouTubesAtOnce() {
        val no = Fake("no") { null }
        val broken = Fake("broken") { throw IOException("down") }
        // Something it waited for ran out of time: not the player calling the search off.
        val timedOut = Fake("late") { throw CancellationException("timed out") }
        assertSame(youtube, quickly { providers(no, broken, timedOut).play(request) { youtube } })
        assertNull(quickly { providers(no, broken, timedOut).download(request) })
        val yes = Fake("yes") { audio(provider = "yes") }
        assertEquals("yes", (quickly { providers(no, broken, timedOut, yes).play(request) { youtube } } as Resolved.External).provider)
    }

    @Test
    fun aSlowOneIsNotWaitedForPastTheHeadStart() {
        val slow = Fake { awaitCancellation() }
        assertSame(youtube, quickly { providers(slow, headStart = 100, youtubeAfter = 20).play(request) { youtube } })
        // Not even one that can't be stopped.
        val release = CountDownLatch(1)
        val stuck = Fake {
            release.await()
            null
        }
        assertSame(youtube, quickly { providers(stuck, headStart = 100, youtubeAfter = 20).play(request) { youtube } })
        release.countDown()
    }

    @Test
    fun youTubeIsLookedUpBesideItAndStillLosesWithinTheHeadStart() {
        val youtubeAsked = CompletableDeferred<Unit>()
        val p = Fake {
            youtubeAsked.await()
            delay(20)
            audio()
        }
        val r = quickly {
            providers(p, youtubeAfter = 20).play(request) {
                youtubeAsked.complete(Unit)
                youtube
            }
        }
        assertEquals(audio(), r)
    }

    @Test
    fun youTubesOwnErrorComesThrough() {
        val e = assertFailsWith<NeedsAccount> {
            quickly { providers(Fake { null }).play(request) { throw NeedsAccount(Refused("LOGIN_REQUIRED", "sign in")) } }
        }
        assertEquals("sign in to play this song", e.message)
    }

    @Test
    fun aSongYouTubeWantsAnAccountForIsWaitedForLonger() {
        val no: suspend () -> Resolved = { throw NeedsAccount(Refused("LOGIN_REQUIRED", "sign in")) }
        val late = Fake {
            delay(200)
            audio()
        }
        assertEquals(audio(), quickly { providers(late, headStart = 40, youtubeAfter = 20).play(request, no) })
        // Though not for good.
        val never = Fake { awaitCancellation() }
        assertFailsWith<NeedsAccount> { quickly { providers(never, headStart = 40, youtubeAfter = 20, lastChance = 50).play(request, no) } }
        // Any other failure of YouTube's is tried again soon, and them with it.
        assertFailsWith<IOException> { quickly { providers(never, headStart = 40, youtubeAfter = 20).play(request) { throw IOException("down") } } }
    }

    @Test
    fun aSongPickedUpPartwayIsTheirsOnceYouTubeWantsAnAccount() {
        val p = Fake { r -> if (r.startMs > 0) null else audio() }
        val partway = request.copy(startMs = 30_000)
        assertSame(youtube, quickly { providers(p).play(partway) { youtube } })
        assertEquals(audio(), quickly { providers(p).play(partway) { throw NeedsAccount(Refused("LOGIN_REQUIRED", "sign in")) } })
        assertEquals(listOf(30_000L, 30_000L, 0L), p.asked.map { it.startMs })
    }

    @Test
    fun oneThatFailsIsAskedForAnotherAndThenLeftAlone() {
        var n = 0
        val p = Fake { audio("k${++n}") }
        val all = providers(p)
        repeat(AudioProviders.MAX_FAILURES) {
            val got = quickly { all.play(request) { youtube } } as Resolved.External
            all.failed(ExternalFailed(song, got, IOException("broken")))
        }
        assertEquals(listOf("k1", "k2", "k3"), p.failed.map { it.first })
        assertEquals("broken", p.failed[0].second.message)
        // Enough for this song, though not for others.
        assertSame(youtube, quickly { all.play(request) { youtube } })
        assertNull(quickly { all.download(request) })
        assertEquals(3, p.asked.size)
        assertEquals("k4", (quickly { all.play(request.copy(track = Track("b2", "Second"))) { youtube } } as Resolved.External).key)
        now += AudioProviders.LEFT_ALONE_MS
        assertEquals("k5", (quickly { all.play(request) { youtube } } as Resolved.External).key)
    }

    @Test
    fun anExpiredAddressIsNotUsed() {
        now = 1_000
        val old = Fake("old") { audio(provider = "old", expiresAt = 1_000) }
        val good = Fake("good") { audio(provider = "good", expiresAt = 1_001) }
        assertSame(youtube, quickly { providers(old).play(request) { youtube } })
        assertEquals("good", (quickly { providers(old, good).play(request) { youtube } } as Resolved.External).provider)
    }

    @Test
    fun whatCantBeReadIsPassedOver() {
        val dash = audio().copy(kind = Resolved.External.Kind.Dash)
        assertSame(youtube, quickly { providers(Fake { dash }).play(request) { youtube } })
        // In pieces that are known it plays, but it isn't a file to download.
        val pieces = DashManifest(0, 200_000, 0, false, 0, 0, 0, 0, null, null, null, emptyList<Period>(), emptyList<Location>())
        assertSame(dash, quickly { providers(Fake(pieces = pieces) { dash }).play(request) { youtube } })
        assertNull(quickly { providers(Fake(pieces = pieces) { dash }).download(request.copy(purpose = AudioRequest.Purpose.Download)) })
        assertSame(youtube, quickly { providers(Fake { audio(url = "http://example.com/a") }).play(request) { youtube } })
    }

    @Test
    fun plainHttpOnlyOnTheLocalNetwork() {
        for (url in listOf(
            "https://example.com/a?k=1", "https://192.168.1.4/a", "http://localhost:8080/a", "http://127.0.0.1/a", "http://10.0.2.2:3000/a",
            "http://172.31.0.1/a", "http://192.168.1.4/a", "http://100.64.0.1/a", "http://music.local/a", "http://[::1]/a", "http://[fd00::1]/a",
        )) {
            assertTrue(AudioProviders.addressAllowed(url), url)
        }
        for (url in listOf(
            "http://example.com/a", "http://172.32.0.1/a", "http://8.8.8.8/a", "http://100.128.0.1/a", "http://169.254.1.1/a", "http://[fe80::1]/a",
            "http://[2001:db8::1]/a", "http://local.example.com/a", "http://notlocal/a", "ftp://192.168.1.4/a", "file:///a", "", "not an address",
        )) {
            assertFalse(AudioProviders.addressAllowed(url), url)
        }
    }

    @Test
    fun anUploadIsNobodyElsesBusiness() {
        val p = Fake { audio() }
        val all = providers(p)
        val upload = request.copy(track = song.copy(uploadEntity = "e1"))
        assertSame(youtube, quickly { all.play(upload) { youtube } })
        assertNull(quickly { all.download(upload) })
        assertTrue(p.asked.isEmpty())
    }

    @Test
    fun theAddressStaysOutOfText() {
        val a = audio(url = "https://example.com/t0ken/a.flac").copy(headers = mapOf("Authorization" to "s3cret"))
        val e = ExternalFailed(song, a, IOException("x"))
        for (text in listOf("$a", "$e", "${e.cause}")) assertFalse("t0ken" in text || "s3cret" in text, text)
    }
}
