package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartDownloadsTest {
    private val day = 86_400_000L
    private val now = 1_000 * day

    private fun play(id: String, daysAgo: Int = 0, heardMs: Long = 180_000, lengthMs: Long = 180_000, ended: PlayEnd = PlayEnd.Done) =
        Play(Track(id, id), now - daysAgo * day - 1, 0, heardMs, lengthMs, ended)

    private fun skip(id: String) = play(id, heardMs = 5_000, ended = PlayEnd.Changed)

    private fun got(id: String, auto: Boolean, size: Long = 9) = Downloaded(Track(id, id), at = 1, size = size, auto = auto)

    private fun plan(
        plays: List<Play>, count: Int = 2, downloads: List<Downloaded> = emptyList(), wanted: Set<String> = emptySet(),
        busy: Set<String> = emptySet(), out: (Track) -> Boolean = { false },
    ) = SmartDownloads.plan(plays, now, count, downloads, wanted, busy, out)

    private fun ids(plays: List<Play>) = SmartDownloads.ranked(plays, now).map { it.id }

    @Test
    fun oftenAndLatelyComeFirst() {
        val plays = List(3) { play("often", daysAgo = 2) } + play("once", daysAgo = 1) + List(4) { play("lastYear", daysAgo = 300) }
        assertEquals(listOf("often", "once", "lastYear"), ids(plays))
    }

    @Test
    fun skippedUnheardAndVeryLongOnesAreNotPicked() {
        val plays = listOf(play("skipped"), skip("skipped"), skip("skipped"), play("mixed"), skip("mixed"), skip("only"), play("mix", heardMs = 300_000, lengthMs = 3_600_000))
        assertEquals(listOf("mixed"), ids(plays))
    }

    @Test
    fun theBestAreFetchedAndTheWorstGoOnceThereAreTooMany() {
        val plays = List(3) { play("a") } + List(2) { play("b") } + play("c")
        val before = listOf(got("b", auto = true), got("c", auto = true))
        val p = plan(plays, downloads = before)
        assertEquals(listOf("a"), p.fetch.map { it.id })
        // The new one may wait for Wi-Fi for long.
        assertEquals(emptySet(), p.drop)
        assertEquals(emptySet(), plan(plays, downloads = before + got("a", auto = true, size = 0)).drop)
        assertEquals(setOf("c"), plan(plays, downloads = before + got("a", auto = true)).drop)
        // Never played before those hardly played.
        assertEquals(setOf("never"), plan(plays, count = 3, downloads = before + got("a", auto = true) + got("never", auto = true)).drop)
    }

    @Test
    fun aClearedHistoryDoesNotEmptyThePhone() {
        val here = List(5) { got("s$it", auto = true) }
        assertEquals(emptySet(), plan(listOf(play("new")), count = 5, downloads = here).drop)
        assertEquals(1, plan(listOf(play("new")), count = 5, downloads = here + got("new", auto = true)).drop.size)
    }

    @Test
    fun oneNoLongerPickedIsNotWaitedFor() =
        assertEquals(setOf("old"), plan(List(2) { play("a") } + play("old"), count = 1, downloads = listOf(got("old", auto = true, size = 0))).drop)

    /** A music video kept as its song plays, and is played, as that song. */
    @Test
    fun aMusicVideoAndItsSongAreOne() {
        val plays = List(2) { play("song") } + play("b")
        fun video(auto: Boolean) = got("video", auto).copy(song = Track("song", "song"))
        assertEquals(listOf("b"), plan(plays, downloads = listOf(video(auto = false))).fetch.map { it.id })
        assertEquals(listOf("b"), plan(plays, downloads = listOf(video(auto = true))).fetch.map { it.id })
        assertEquals(setOf("c"), plan(plays, count = 1, downloads = listOf(video(auto = true), got("c", auto = true))).drop)
        // The listener downloaded the song too: once is enough, but not while it may be playing.
        val twice = listOf(video(auto = true), got("song", auto = false))
        assertEquals(setOf("video"), plan(plays, downloads = twice).drop)
        assertEquals(emptySet(), plan(plays, downloads = twice, busy = setOf("song")).drop)
    }

    @Test
    fun aVideoDroppedForTheListenersSongIsNotFetchedAgain() {
        val plays = List(3) { play("video") } + List(2) { play("b") } + play("c")
        val here = listOf(got("video", auto = true).copy(song = Track("song", "song")), got("song", auto = false))
        val p = plan(plays, downloads = here)
        assertEquals(setOf("video"), p.drop)
        assertEquals(listOf("b", "c"), p.fetch.map { it.id })
    }

    @Test
    fun aVideoWhoseSongIsNotToBeHereGoesForGood() {
        val plays = List(3) { play("video") } + List(2) { play("b") } + play("c")
        val video = got("video", auto = true).copy(song = Track("song", "song"))
        val p = plan(plays, downloads = listOf(video)) { it.id == "song" }
        assertEquals(setOf("video"), p.drop)
        assertEquals(setOf("video"), p.leaveOut)
        assertEquals(listOf("b", "c"), p.fetch.map { it.id })
        // Playing, or soon the listener's: it stays for now, is not asked for, and is settled later.
        for (id in listOf("video", "song")) {
            for (later in listOf(plan(plays, downloads = listOf(video), busy = setOf(id)) { it.id == "song" }, plan(plays, downloads = listOf(video), wanted = setOf(id)) { it.id == "song" })) {
                assertEquals(SmartDownloads.Plan(later.fetch, emptySet()), later)
                assertEquals(listOf("b", "c"), later.fetch.map { it.id })
            }
        }
        // The listener's own is not touched.
        assertEquals(emptySet(), plan(plays, downloads = listOf(video.copy(auto = false))) { it.id == "song" }.drop)
    }

    /** Hidden or disliked itself, it is known by that, and may come back once it no longer is. */
    @Test
    fun aVideoThatIsItselfNotToBeHereMayComeBack() {
        val plays = listOf(play("video"))
        val p = plan(plays, downloads = listOf(got("video", auto = true).copy(song = Track("song", "song")))) { true }
        assertEquals(SmartDownloads.Plan(emptyList(), setOf("video")), p)
        assertEquals(listOf("video"), plan(plays).fetch.map { it.id })
    }

    @Test
    fun theListenersOwnAndLikedOnesStayAndDontCount() {
        val plays = List(4) { play("own") } + List(3) { play("liked") } + List(2) { play("b") } + play("c")
        val p = plan(plays, downloads = listOf(got("own", auto = false), got("other", auto = false), got("liked", auto = true)), wanted = setOf("liked"))
        assertEquals(listOf("b", "c"), p.fetch.map { it.id })
        assertTrue(p.drop.isEmpty())
    }

    @Test
    fun whatIsLeftOutMakesRoomAndWhatMayBePlayingStaysForNow() {
        val plays = List(3) { play("hidden") } + List(2) { play("a") } + play("b")
        val p = plan(plays, downloads = listOf(got("hidden", auto = true), got("playing", auto = true)), busy = setOf("playing")) { it.id == "hidden" }
        assertEquals(listOf("a", "b"), p.fetch.map { it.id })
        assertEquals(setOf("hidden"), p.drop)
    }

    @Test
    fun oneThatDidNotFinishIsAskedForAgain() =
        assertEquals(listOf("a"), plan(listOf(play("a")), downloads = listOf(got("a", auto = true, size = 0))).fetch.map { it.id })

    @Test
    fun withNoHistoryNothingChanges() =
        assertEquals(SmartDownloads.Plan(emptyList(), emptySet()), plan(emptyList(), downloads = listOf(got("a", auto = true))))

    @Test
    fun aSongTheListenerAskedForIsTheirs() {
        fun after(first: Boolean, second: Boolean) =
            DownloadsJson.put(DownloadsJson.put(emptyList(), got("a", auto = first)), got("a", auto = second)).single().auto
        // What it plays as is not lost with it.
        val song = Track("song", "Song")
        assertEquals(song, DownloadsJson.put(listOf(got("a", auto = true).copy(song = song)), got("a", auto = false)).single().song)
        assertTrue(after(first = true, second = true))
        assertFalse(after(first = true, second = false))
        assertFalse(after(first = false, second = true))
        val both = listOf(got("a", auto = true), got("b", auto = true))
        assertEquals(listOf(false, true), DownloadsJson.own(both, setOf("a")).map { it.auto })
        // It is kept in the file; one written before there was any is the listener's own.
        assertEquals(both, DownloadsJson.decode(TrackJson.read(TrackJson.write(DownloadsJson.encode(both)))))
        assertFalse(DownloadsJson.decode(TrackJson.read("""[{"track":{"id":"c","title":"C"},"at":4}]""")).single().auto)
    }
}
