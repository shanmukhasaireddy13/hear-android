package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.link.LinkCaps
import io.github.grapedjuice.ytmrs.link.LinkKind
import io.github.grapedjuice.ytmrs.link.Taken
import io.github.grapedjuice.ytmrs.player.Between
import io.github.grapedjuice.ytmrs.player.Fades
import io.github.grapedjuice.ytmrs.player.ListPrefs
import io.github.grapedjuice.ytmrs.player.PlaybackPrefs
import io.github.grapedjuice.ytmrs.player.PlayingPrefs
import io.github.grapedjuice.ytmrs.player.QueueSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** A setting that both have: what follows it, what it is as the computer writes it, and what takes that in (false: of no use here). */
private class Shared(val flow: StateFlow<*>, val value: () -> String, val takeIn: (String) -> Boolean)

private fun switch(flow: StateFlow<Boolean>, set: (Boolean) -> Unit) = Shared(flow, { if (flow.value) "1" else "0" }) { text ->
    SoundValues.switch(text)?.let(set) != null
}

/**
 * How songs play and what lists show, as far as the computer has the same setting. Each goes under
 * its name in the computer's settings. One added later would count as changed on whichever side
 * has it first, and overwrite the other's: it needs a kind of its own.
 */
internal class SettingsKind(
    private val playback: PlaybackPrefs,
    private val playing: PlayingPrefs,
    private val queue: QueueSettings,
    private val lists: ListPrefs,
) : LinkKind {
    override val name = LinkCaps.SETTINGS
    override val deletions = false
    override val settles = true

    private val shared = mapOf(
        "autoplay" to switch(queue.autoplay, queue::setAutoplay),
        "crossfade" to Shared(playing.between, { if (playing.between.value == Between.Crossfade) "1" else "0" }, ::takeCrossfade),
        "crossfade_secs" to Shared(playing.fadeSecs, { playing.fadeSecs.value.toString() }) { text ->
            text.toIntOrNull()?.takeIf { it in Fades.MIN_SECS..Fades.MAX_SECS }?.let(playing::setFadeSecs) != null
        },
        "crossfade_skips" to switch(playing.fadeSkips, playing::setFadeSkips),
        "gapless" to switch(playing.gapless, playing::setGapless),
        "hide_explicit" to switch(playback.hideExplicit, playback::setHideExplicit),
        "pause_fade" to switch(playback.fadeWhenPausing, playback::setFadeWhenPausing),
        "play_songs" to switch(lists.playSongs.on, lists.playSongs::set),
        "ratings_dim_disliked" to switch(lists.dimDisliked.on, lists.dimDisliked::set),
        "ratings_skip_disliked" to switch(playback.skipOnDislike, playback::setSkipOnDislike),
        "shuffle_unplayed_albums" to switch(playback.shuffleUnplayedAlbums, playback::setShuffleUnplayedAlbums),
        "skip_silence" to switch(playback.skipSilence, playback::setSkipSilence),
        "sponsorblock" to switch(playing.skipParts, playing::setSkipParts),
    )

    override val changes: Flow<Any?> = shared.values.map { it.flow.drop(1) }.merge()

    /** The computer has no fade without an overlap: to it that is no crossfade, and its "no" leaves one here as it is. */
    private fun takeCrossfade(text: String): Boolean {
        val on = SoundValues.switch(text) ?: return false
        if (on) playing.setBetween(Between.Crossfade)
        else if (playing.between.value == Between.Crossfade) playing.setBetween(Between.Off)
        return true
    }

    override suspend fun items(): Map<String, String> {
        for (read in listOf(playback.loaded, playing.loaded, queue.loaded, lists.loaded)) read.await()
        return withContext(Dispatchers.Main) { shared.mapValues { it.value.value() } }
    }

    override suspend fun data(id: String): JsonElement? = items()[id]?.let { JsonPrimitive(it) }

    /** The first time, the computer's stands. */
    override suspend fun take(id: String, data: JsonElement?, first: Boolean): Taken = withContext(Dispatchers.Main) {
        if (shared[id]?.takeIn?.invoke(data.str.orEmpty()) == true) Taken.Yes else Taken.Unusable
    }

    // No number beside them: they are in four files, and nothing is deleted here, which is what one is for.
    override suspend fun keep(stamp: Long): Boolean = playback.flush() && playing.flush() && queue.flush() && lists.flush()
}
