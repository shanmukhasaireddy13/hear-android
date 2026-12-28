package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Mood
import io.github.grapedjuice.ytmrs.innertube.Shelf
import io.github.grapedjuice.ytmrs.innertube.ShelfKind
import io.github.grapedjuice.ytmrs.innertube.Target
import io.github.grapedjuice.ytmrs.innertube.Thumb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MoodRulesTest {
    private fun card(name: String, title: String = name, round: Boolean = false) =
        Card(title, "", listOf(Thumb("https://x/$name.jpg", 544, 544)), Target.Playlist("PL$name"), round)

    private fun shelf(title: String, vararg cards: Card) = Shelf(title, kind = ShelfKind.Cards(cards.toList()))
    private fun mood(title: String) = Mood(title, "p-$title", 0xFF3FC7A0)
    private fun names(covers: List<Thumb>?) = covers?.map { it.url.removePrefix("https://x/").removeSuffix(".jpg") }

    @Test
    fun aRowNamedAfterTheMoodGivesItsCovers() {
        val shelves = listOf(shelf("New releases", card("a"), card("b"), card("c"), card("d")), shelf("Late night chill", card("e"), card("f")))
        val picked = MoodRules.pick(listOf(mood("Party"), mood("Chill")), shelves, emptyList())
        assertEquals(listOf("e", "f"), names(picked["p-Chill"]))
        assertEquals(listOf("a", "b"), names(picked["p-Party"]))
    }

    @Test
    fun listsNamedAfterTheMoodDoToo() {
        val cards = listOf(card("a"), card("b"), card("c", "Focus flow"), card("d", "Deep focus"))
        assertEquals(listOf("c", "d"), names(MoodRules.pick(listOf(mood("Focus")), emptyList(), cards)["p-Focus"]))
    }

    @Test
    fun noCoverShowsTwiceWhileThereAreEnough() {
        val cards = ('a'..'h').map { card("$it") }
        val picked = MoodRules.pick(listOf("One", "Two", "Three", "Four").map(::mood), emptyList(), cards)
        assertEquals(8, picked.values.flatten().distinct().size)
        // With fewer they go around, two different ones on each tile.
        val few = MoodRules.pick(listOf("One", "Two", "Three", "Four").map(::mood), emptyList(), cards.take(3))
        assertTrue(few.values.all { it.size == 2 && it[0] != it[1] })
    }

    @Test
    fun artistsAndASingleCoverGiveNothing() {
        assertTrue(MoodRules.pick(listOf(mood("Chill")), emptyList(), listOf(card("a"), card("b", round = true))).isEmpty())
    }

    @Test
    fun aMoodIsAWordOfItsOwn() {
        assertTrue(MoodRules.names("Pop hits", "Pop"))
        assertTrue(MoodRules.names("The best of R&B", "r&b"))
        assertFalse(MoodRules.names("Popular now", "Pop"))
        assertFalse(MoodRules.names("Anything", ""))
    }

    @Test
    fun theMoodsOwnCoversRoundTrip() {
        val own = mapOf("p\"1" to listOf(Thumb("https://x/a.jpg", 544, 544), Thumb("https://x/b.jpg", 226, 226)))
        assertEquals(own, MoodRules.read(MoodRules.write(own)))
        assertEquals(emptyMap<String, List<Thumb>>(), MoodRules.read(null))
        assertEquals(emptyMap<String, List<Thumb>>(), MoodRules.read("[1]"))
    }
}
