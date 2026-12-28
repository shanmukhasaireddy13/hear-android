package io.github.grapedjuice.ytmrs.ui.home

import androidx.annotation.StringRes
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.ItemKind
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.isEndlessMix
import io.github.grapedjuice.ytmrs.ui.listKey

/** Why a card is among the big ones at the top of Home. */
internal sealed interface HeroReason {
    /** One of the feed's quick picks. */
    data object QuickPick : HeroReason

    /** A mix YouTube Music made for the listener. */
    data object ForYou : HeroReason

    /** The first of the shelf called [title]. */
    data class From(val title: String) : HeroReason
}

/** A big card at the top of Home. */
internal data class HeroPick(val card: Card, val reason: HeroReason) {
    val key: String get() = card.target.listKey
}

/** Picks the big cards from what the feed has. The song that is loaded has a card of its own, before them. */
internal object HeroPicks {
    /** Cards at most, the loaded song's among them. */
    const val MAX = 5

    /** Of one kind at most, so that they aren't all songs or all mixes. */
    private const val OF_A_KIND = 2

    /** The speed dial shows this many of the quick picks: the big cards take from after them. */
    const val DIALED = 8

    /**
     * The picks from [shelves]. First what was played last, two of [again] (it comes with the feed's
     * first page), so that there is something to go on with even when no song is loaded. Then down
     * the feed: two songs of [quick] (the speed dial's shelf), two of the mixes, and the first of
     * each other shelf of covers. As it goes down and never back, more of the feed adds cards at
     * the end and moves none.
     */
    fun of(shelves: List<Shelf>, quick: Shelf?, again: Shelf? = null): List<HeroPick> {
        val picks = ArrayList<HeroPick>()
        fun add(cards: List<Card>, most: Int, reason: HeroReason) {
            var taken = 0
            for (c in cards) {
                if (picks.size == MAX || taken == most) return
                val p = HeroPick(c, reason)
                if (c.thumbs.isEmpty() || c.title.isBlank() || picks.any { it.key == p.key }) continue
                picks += p
                taken++
            }
        }
        if (again != null) add(again.cards().filter { !it.round }, OF_A_KIND, HeroReason.From(again.title))
        for (s in shelves) {
            val covers = (s.kind as? ShelfKind.Cards)?.cards
            when {
                s === quick -> add(quickSongs(s), OF_A_KIND, HeroReason.QuickPick)
                s === again || covers == null -> Unit
                s.look == ShelfLook.Mixes -> add(covers.filter { it.isMix }, OF_A_KIND, HeroReason.ForYou)
                s.look == ShelfLook.Covers -> add(covers.filter { !it.round && !it.isMix }.take(1), 1, HeroReason.From(s.title))
            }
        }
        return picks
    }

    /** The quick picks the speed dial has no room for; when it shows them all, its last ones. */
    private fun quickSongs(s: Shelf): List<Card> {
        val all = s.cards()
        return all.drop(DIALED).ifEmpty { all.asReversed() }
    }

    /**
     * [picks] without the song that is loaded ([playing], which lists may have as [listed]), which has
     * a card of its own, and no more than fit beside it.
     */
    fun beside(picks: List<HeroPick>, playing: String?, listed: String?): List<HeroPick> {
        if (playing == null) return picks.take(MAX)
        return picks.filter { p ->
            val id = (p.card.target as? Target.Song)?.track?.id
            id == null || (id != playing && id != listed)
        }.take(MAX - 1)
    }
}

/** The part of the day, as the words beside "Quick pick" have it. */
internal enum class PartOfDay(@param:StringRes val words: Int) {
    Morning(R.string.for_morning), Afternoon(R.string.for_afternoon), Evening(R.string.for_evening), Night(R.string.for_night);

    companion object {
        /** At [hour], 0 to 23. */
        fun at(hour: Int): PartOfDay = when (hour) {
            in 5..11 -> Morning
            in 12..16 -> Afternoon
            in 17..21 -> Evening
            else -> Night
        }

        fun now(): PartOfDay = at(java.time.LocalTime.now().hour)
    }
}

/** An endless mix, not a list with an end. */
internal val Card.isMix: Boolean get() = (target as? Target.Playlist)?.let { isEndlessMix(it.id) } == true

/** [this] song as a card: what a shelf of songs is drawn from. */
internal fun Track.asCard(): Card =
    Card(title, artistLine, thumbs, Target.Song(this), round = false, kind = if (video) ItemKind.Video else ItemKind.Song, detail = artistLine)
