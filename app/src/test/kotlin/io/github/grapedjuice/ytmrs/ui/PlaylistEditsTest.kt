package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a playlist page shows while its edits are answered, in any order. One letter a song. */
class PlaylistEditsTest {
    private val edits = PlaylistEdits<Char> { it.toString() }
    private var shown = "abcde"

    private fun begin(e: ListEdit) = e.also { shown = edits.begin(shown.toList(), it).joinToString("") }
    private fun refused(e: ListEdit) { shown = edits.refused(shown.toList(), e).joinToString("") }

    /** [key] dropped at [to], as the page's drag does. */
    private fun move(key: Char, to: Int): ListEdit {
        val after = shown.toMutableList().apply { remove(key); add(to, key) }
        return begin(ListEdit.Move(key.toString(), after.getOrNull(to + 1)?.toString(), after.getOrNull(to - 1)?.toString()))
    }

    private fun remove(key: Char) = begin(ListEdit.Remove(key.toString()))

    @Test
    fun aRefusedMoveGoesBackAlone() {
        val first = move('a', 3)
        assertEquals("bcdae", shown)
        val second = move('e', 0)
        val third = remove('c')
        assertEquals("ebda", shown)
        // The later ones were answered first, and took.
        edits.done(third)
        edits.done(second)
        // e was asked to go just before b, so that is where YouTube Music has it.
        refused(first)
        assertEquals("aebd", shown)
    }

    @Test
    fun answersInOrderEndTheSame() {
        val first = move('a', 3)
        val second = move('e', 0)
        val third = remove('c')
        refused(first)
        assertEquals("aebd", shown)
        edits.done(second)
        edits.done(third)
        assertEquals("aebd", shown)
        // Nothing waits: the next edit starts from what is shown.
        refused(move('d', 0))
        assertEquals("aebd", shown)
    }

    @Test
    fun severalGoAndComeBackTogether() {
        val gone = begin(ListEdit.RemoveAll(setOf("b", "d", "x")))
        assertEquals("ace", shown)
        val moved = move('e', 0)
        assertEquals("eac", shown)
        edits.done(moved)
        refused(gone)
        assertEquals("eabcd", shown)
        edits.done(begin(ListEdit.RemoveAll(setOf("a", "e"))))
        assertEquals("bcd", shown)
    }

    @Test
    fun aRefusedRemovalComesBackWhereItWas() {
        val gone = remove('b')
        val moved = move('e', 0)
        assertEquals("eacd", shown)
        edits.done(moved)
        refused(gone)
        assertEquals("eabcd", shown)
    }

    @Test
    fun theSameSongMovedAgainStaysWhereItWentLast() {
        val first = move('a', 4)
        val second = move('a', 2)
        edits.done(second)
        refused(first)
        assertEquals("bcade", shown)
    }

    @Test
    fun everyEditRefusedIsTheListAsItWas() {
        val all = listOf(move('a', 4), remove('c'), move('d', 0), remove('a'))
        for (e in listOf(all[2], all[0], all[3], all[1])) refused(e)
        assertEquals("abcde", shown)
    }

    @Test
    fun songsLoadedMeanwhileAreKept() {
        val first = remove('b')
        shown += "fgh"
        val second = remove('g')
        assertEquals("acdefh", shown)
        refused(second)
        assertEquals("acdefgh", shown)
        refused(first)
        assertEquals("abcdefgh", shown)
    }

    @Test
    fun aMoveNextToASongThatIsGoneKeepsItsPlace() {
        // b goes before e, then e is taken out; the first edit (c out) is refused.
        val gone = remove('c')
        val moved = move('b', 2)
        val out = remove('e')
        assertEquals("adb", shown)
        edits.done(moved)
        edits.done(out)
        refused(gone)
        assertEquals("acdb", shown)
    }

    @Test
    fun aChangedCoverIsAskedForUntilTheOldOneIsGone() = kotlinx.coroutines.runBlocking {
        val waits = listOf(1L, 1L)
        suspend fun ask(vararg answers: String): Pair<String, Int> {
            var asked = 0
            return PlaylistEditor.changedFrom("old", waits) { answers[asked++] } to asked
        }
        assertEquals("new" to 1, ask("new"))
        assertEquals("new" to 2, ask("old", "new"))
        // Taking off a picture that was none changes nothing: it is not asked for ever.
        assertEquals("old" to 3, ask("old", "old", "old"))
    }
}
