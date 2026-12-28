package io.github.grapedjuice.ytmrs.player

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RestorePlacesTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A copy to go back to, with a settings file of 1,000 bytes. */
    private fun copyIn(root: File) = File(root, "undo/settings").run {
        mkdirs()
        File(this, "queue.json").writeText(" ".repeat(1000))
        File(root, "undo/backup.json").writeText("""{"made":5}""")
    }

    @Test
    fun withoutRoomNothingIsReadyAndTheCopyStays() {
        val root = tmp.newFolder()
        copyIn(root)
        val full = RestorePlaces(root) { to, _ ->
            // As much as there was room for.
            to.writeText("0")
            throw IOException("No space left on device")
        }
        assertFailsWith<IOException> { full.ready("undo") }
        assertEquals(listOf("undo"), root.list()?.toList())
        assertEquals(5L, full.undone())
    }

    @Test
    fun theRoomIsHeldUntilItIsPutInPlace() {
        val root = tmp.newFolder()
        copyIn(root)
        val places = RestorePlaces(root)
        places.ready("undo")
        assertEquals("undo", places.go.readText())
        assertTrue(File(root, "held").length() >= 4 * 1000)
        places.release()
        places.note("undo 1")
        assertEquals("undo 1", places.go.readText())
        assertEquals(setOf("undo", "go"), root.list()?.toSet())
    }
}
