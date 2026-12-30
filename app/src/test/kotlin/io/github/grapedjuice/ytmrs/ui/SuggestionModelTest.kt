package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.innertube.Card
import io.github.grapedjuice.ytmrs.innertube.Suggestion
import io.github.grapedjuice.ytmrs.innertube.Target
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class SuggestionModelTest {
    private val past = MutableStateFlow(true)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val asked = ArrayList<String>()
    private val answers = ArrayList<CompletableDeferred<Pair<List<Suggestion>, List<Card>>>>()
    private val removed = ArrayList<String>()
    private val removals = ArrayList<CompletableDeferred<Unit>>()
    private var failures = 0

    /** Answers come even after their request was cancelled. */
    private fun model(pause: Long = 0) = SuggestionModel(
        scope,
        find = { q ->
            asked += q
            val answer = CompletableDeferred<Pair<List<Suggestion>, List<Card>>>().also { answers += it }
            withContext(NonCancellable) { answer.await() }
        },
        forget = { token ->
            removed += token
            CompletableDeferred<Unit>().also { removals += it }.await()
        },
        past = past,
        failed = { failures++ },
        pause = pause,
    )

    private val suggesting = model()

    @After
    fun stop() = scope.cancel()

    private val tide = Suggestion("tide", "t1")
    private val tidal = Suggestion("tidal pools")
    private val tides = Suggestion("tides of may", "t2")
    private val album = Card("Tide Tables", "", emptyList(), Target.Album("a"), round = false)

    private fun answer(i: Int, vararg terms: Suggestion) = answers[i].complete(terms.toList() to listOf(album))

    private val shown: List<Suggestion> get() = suggesting.shown.value.terms

    @Test
    fun whatShowedStaysUntilTheNewAnswerIsHere() {
        suggesting.type("ti")
        answer(0, tide, tidal)
        assertEquals(Suggestions("ti", listOf(tide, tidal), listOf(album)), suggesting.shown.value)
        suggesting.type("tid")
        assertEquals(Suggestions("ti", listOf(tide, tidal), listOf(album)), suggesting.shown.value)
        answer(1, tidal)
        assertEquals(Suggestions("tid", listOf(tidal), listOf(album)), suggesting.shown.value)
    }

    @Test
    fun aLateAnswerForEarlierTextIsNotShown() {
        suggesting.type("ti")
        suggesting.type("tid")
        answer(1, tidal)
        answer(0, tide)
        assertEquals("tid", suggesting.shown.value.query)
        assertEquals(listOf(tidal), shown)
    }

    @Test
    fun anEmptyFieldHasNoneAtOnce() {
        suggesting.type("ti")
        answer(0, tide)
        suggesting.type("tid")
        suggesting.type("  ")
        assertEquals(Suggestions("", emptyList(), emptyList()), suggesting.shown.value)
        answer(1, tidal)
        assertEquals(emptyList<Suggestion>(), shown)
    }

    @Test
    fun theSpacesAroundTheTextDoNotCount() {
        suggesting.type(" ti ")
        assertEquals(listOf("ti"), asked)
    }

    @Test
    fun aFailureLeavesWhatShows() {
        suggesting.type("ti")
        answer(0, tide)
        suggesting.type("tid")
        answers[1].completeExceptionally(IOException())
        assertEquals(listOf(tide), shown)
        assertEquals(0, failures)
    }

    @Test
    fun nothingIsAskedForWhileTyping() {
        // Longer than any test takes.
        val slow = model(pause = 3_600_000)
        slow.type("t")
        slow.type("ti")
        assertEquals(emptyList<String>(), asked)
        // Not for typing, so there is nothing to wait for.
        slow.again()
        assertEquals(listOf("ti"), asked)
    }

    @Test
    fun pastSearchesShowOnlyWhileTheyMay() {
        past.value = false
        suggesting.type("ti")
        answer(0, tide, tidal, tides)
        assertEquals(listOf(tidal), shown)
        past.value = true
        assertEquals(listOf(tide, tidal, tides), shown)
        past.value = false
        assertEquals(listOf(tidal), shown)
    }

    @Test
    fun aRemovedOneGoesAtOnceAndStaysOut() {
        suggesting.type("ti")
        answer(0, tide, tidal, tides)
        suggesting.remove(tide)
        assertEquals(listOf("t1"), removed)
        assertEquals(listOf(tidal, tides), shown)
        // Asked for before it was gone.
        suggesting.type("tid")
        answer(1, tide, tidal)
        assertEquals(listOf(tidal), shown)
        removals[0].complete(Unit)
        // Asked for again, without it coming back meanwhile.
        assertEquals(listOf("ti", "tid", "tid"), asked)
        assertEquals(listOf(tidal), shown)
        // Searched for again since, it may be back.
        answer(2, tide, tidal)
        assertEquals(listOf(tide, tidal), shown)
        assertEquals(0, failures)
    }

    @Test
    fun aSearchTermOfTheSameWordsStays() {
        val term = Suggestion("tide")
        suggesting.type("ti")
        answer(0, tide, term)
        suggesting.remove(tide)
        assertEquals(listOf(term), shown)
        suggesting.remove(term)
        assertEquals(listOf(term), shown)
        assertEquals(listOf("t1"), removed)
    }

    @Test
    fun oneTapTooManyRemovesOnce() {
        suggesting.type("ti")
        answer(0, tide)
        suggesting.remove(tide)
        suggesting.remove(tide)
        assertEquals(listOf("t1"), removed)
    }

    @Test
    fun oneThatCouldNotBeRemovedIsBackInItsPlace() {
        suggesting.type("ti")
        answer(0, tidal, tide, tides)
        suggesting.remove(tide)
        suggesting.remove(tides)
        assertEquals(listOf(tidal), shown)
        removals[0].completeExceptionally(IOException())
        assertEquals(listOf(tidal, tide), shown)
        assertEquals(1, failures)
        // The other is still on its way: nothing is asked for yet.
        assertEquals(listOf("ti"), asked)
        removals[1].complete(Unit)
        assertEquals(listOf(tidal, tide), shown)
        assertEquals(listOf("ti", "ti"), asked)
        assertEquals(1, failures)
    }

    @Test
    fun oneThatCouldNotBeRemovedDoesNotGetIntoOtherSuggestions() {
        suggesting.type("ti")
        answer(0, tide, tidal)
        suggesting.remove(tide)
        suggesting.type("tid")
        answer(1, tidal)
        removals[0].completeExceptionally(IOException())
        assertEquals(listOf(tidal), shown)
        assertEquals(1, failures)
    }

    @Test
    fun anotherAccountStartsOver() {
        suggesting.type("ti")
        answer(0, tide, tidal)
        suggesting.remove(tide)
        suggesting.again()
        assertEquals(Suggestions("", emptyList(), emptyList()), suggesting.shown.value)
        assertEquals(listOf("ti", "ti"), asked)
        // Its own past search of the same words shows.
        answer(1, tide, tidal)
        assertEquals(listOf(tide, tidal), shown)
        // The removal was the former account's: how it went is nothing to this one.
        removals[0].completeExceptionally(IOException())
        assertEquals(listOf(tide, tidal), shown)
        assertEquals(0, failures)
        assertEquals(2, asked.size)
    }

    @Test
    fun anAnswerForTheFormerAccountIsNotShown() {
        suggesting.type("ti")
        suggesting.again()
        answer(0, tide)
        assertEquals(emptyList<Suggestion>(), shown)
        answer(1, tidal)
        assertEquals(listOf(tidal), shown)
    }

    @Test
    fun anEmptyFieldIsNotAskedForAgain() {
        suggesting.again()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun whatWasTypedStandsOut() {
        assertEquals(3, typedLength("tide tables", "tid"))
        assertEquals(3, typedLength("Tide Tables", "tID"))
        assertEquals(4, typedLength("tide", "tide"))
        assertEquals(0, typedLength("low tide", "tide"))
        assertEquals(0, typedLength("tid", "tide"))
        assertEquals(0, typedLength("tide", ""))
        // Two chars for one letter, and a capital whose small letter is longer.
        assertEquals(3, typedLength("🌊a wave", "🌊A"))
        assertEquals(3, typedLength("İki yol", "İKI"))
    }
}
