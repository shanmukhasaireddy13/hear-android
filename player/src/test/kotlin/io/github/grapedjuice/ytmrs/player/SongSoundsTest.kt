package io.github.grapedjuice.ytmrs.player

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SongSoundsTest {
    private fun atSpeed(speed: Float) = SoundSet(tempo = TempoSound(speed = speed))
    private val bass = EqSound(true, listOf(6f, 5f) + List(8) { 0f })
    private fun saved(id: String, sound: SoundSet) = SongSound(id, "Song $id", "Someone", sound.eq, sound.tempo)

    @Test
    fun eachSongPlaysWithItsOwnSoundAndTheRestWithTheUsualOne() {
        val l = SoundLayers()
        l.songs = listOf(saved("a", atSpeed(1.25f)), saved("b", SoundSet(eq = bass)))
        l.play("plain")
        assertEquals(SoundSet(), l.live)
        l.play("a")
        assertEquals(atSpeed(1.25f), l.live)
        assertEquals(SoundSet(), l.usual, "the settings save the usual one meanwhile")
        l.play("b")
        assertEquals(SoundSet(eq = bass), l.live, "none of the last song's is left")
        l.play("plain")
        assertEquals(SoundSet(), l.live)
        assertNull(l.own)
    }

    @Test
    fun whatIsChangedDuringARememberedSongIsTheSongs() {
        val l = SoundLayers()
        l.songs = listOf(saved("a", atSpeed(0.8f)))
        l.play("a")
        l.change(atSpeed(0.7f))
        assertEquals(atSpeed(0.7f), l.live)
        l.play("b")
        assertEquals(SoundSet(), l.live)
        l.change(atSpeed(1.5f))
        assertEquals(atSpeed(1.5f), l.usual)
        l.play("a")
        assertEquals(atSpeed(0.7f), l.live)
    }

    @Test
    fun rememberingASongPutsTheUsualSoundBackAsItWasBeforeIt() {
        val l = SoundLayers()
        l.change(atSpeed(1.1f))
        l.play("a")
        l.change(SoundSet(bass, TempoSound(speed = 0.85f, reverb = 40)))
        l.remember("Song a", "Someone", tempoInUse = true)
        assertEquals(SoundSet(bass, TempoSound(speed = 0.85f, reverb = 40)), l.live)
        assertEquals(atSpeed(1.1f), l.usual)
        l.play("b")
        assertEquals(atSpeed(1.1f), l.live)
    }

    @Test
    fun aShowKeepsTheSpeedItsEpisodesArePlayedAt() {
        val l = SoundLayers()
        l.play("MPSPPL1", "Radiolab")
        // The equalizer alone is the usual one's, as with any song.
        l.change(SoundSet(bass))
        assertNull(l.own)
        l.change(SoundSet(bass, TempoSound(speed = 1.5f)))
        assertEquals("Radiolab", l.own?.title)
        assertEquals(1.5f, l.live.tempo.speed)
        assertEquals(SoundSet(bass), l.usual, "songs go on at their own speed")
        l.play("song")
        assertEquals(SoundSet(bass), l.live)
        l.change(SoundSet(bass, TempoSound(speed = 0.9f)))
        assertNull(l.own, "a song is only remembered when asked")
        // Another episode of it.
        l.play("MPSPPL1", "Radiolab")
        assertEquals(1.5f, l.live.tempo.speed)
        l.forget(setOf("MPSPPL1"))
        assertEquals(0.9f, l.live.tempo.speed)
    }

    @Test
    fun aSpeedOutOfUseIsNotRemembered() {
        val l = SoundLayers()
        l.play("a")
        l.change(SoundSet(bass, TempoSound(speed = 1.5f)))
        l.remember("Song a", "Someone", tempoInUse = false)
        assertNull(l.own?.tempo)
        // The speed stays as it is set; the equalizer was for this song.
        assertEquals(atSpeed(1.5f), l.usual)
        l.change(l.live.copy(eq = EqSound()))
        assertNull(l.own?.tempo)
        // Changed while the song plays, it is the song's from then on.
        l.change(l.live.copy(tempo = TempoSound(speed = 0.9f)))
        assertEquals(0.9f, l.own?.tempo?.speed)
        assertEquals(atSpeed(1.5f), l.usual)
    }

    @Test
    fun aForgottenSongGoesBackToTheUsualSoundAndCanBePutBack() {
        val l = SoundLayers()
        l.songs = listOf("0", "a", "2", "3").map { saved(it, atSpeed(0.8f)) }
        val before = l.songs
        l.play("a")
        val gone = l.forget(setOf("a", "3"))
        assertEquals(SoundSet(), l.live)
        assertEquals(listOf("0", "2"), l.songs.map { it.id })
        l.putBack(gone)
        assertEquals(before, l.songs)
        assertEquals(atSpeed(0.8f), l.live)
        // One remembered anew since is not undone.
        val again = l.forget(setOf("a"))
        l.change(atSpeed(1.3f))
        l.remember("Song a", "Someone", tempoInUse = true)
        l.putBack(again)
        assertEquals(1.3f, l.own?.tempo?.speed)
    }

    @Test
    fun theSongsSavedLongestAgoGoFirst() {
        val list = (0..SongSounds.MAX + 1).fold(emptyList<SongSound>()) { l, i -> SongSounds.add(l, saved("$i", SoundSet())) }
        assertEquals(SongSounds.MAX to "2", list.size to list[0].id)
        assertEquals(SongSounds.MAX, SongSounds.putBack(list, listOf(IndexedValue(0, saved("0", SoundSet())))).size)
        // Saved again, it is the newest.
        assertEquals("5", SongSounds.add(list, saved("5", SoundSet())).last().id)
    }

    @Test
    fun theFileIsTheDesktopsAndReadsBack() {
        val hall = SoundSet(bass, TempoSound(speed = 0.85f, keepPitch = false, transpose = -2, reverb = 40, room = RoomSize.BigHall))
        val list = listOf(saved("a", hall), saved("b", SoundSet()).copy(tempo = null))
        val json = SongSounds.encode(list)
        assertEquals(list, SongSounds.decode(json))
        assertEquals(
            Json.parseToJsonElement(
                """[{"id":"a","title":"Song a","artist":"Someone","eq":{"on":true,"gains":[6.0,5.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0]},
                "tempo":{"speed":0.85,"keep_pitch":false,"transpose":-2,"reverb":40,"room":"big_hall"}},
                {"id":"b","title":"Song b","artist":"Someone","eq":{"on":false,"gains":[0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0,0.0]}}]""",
            ),
            json,
        )
    }

    @Test
    fun aBrokenSongCostsOnlyItself() {
        val zeros = List(10) { 0 }.joinToString(",")
        val list = SongSounds.decode(
            Json.parseToJsonElement(
                """[{"id":"b"}, 7, {"id":"c","title":"C","artist":"","eq":{"on":true,"gains":[1,2]}},
                {"id":"a","title":"A","artist":"X","eq":{"on":true,"gains":[99,${zeros.drop(2)}]},"tempo":{"speed":9,"keep_pitch":true,"transpose":-40,"reverb":400,"room":"cave"}}]""",
            ),
        )
        assertEquals(listOf("a"), list.map { it.id })
        assertEquals(TempoSound(2f, true, -12, 100, RoomSize.Room), list[0].tempo)
        assertEquals(12f, list[0].eq.gains[0])
        assertEquals(emptyList(), SongSounds.decode(null))
    }
}
