package io.github.grapedjuice.ytmrs.player

import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.security.InvalidKeyException
import java.security.ProviderException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeystoreTest {
    @Test
    fun everyKeystoreFailureIsNoStoredSecret() {
        for (e in listOf(InvalidKeyException("secret"), ProviderException("secret"), IllegalStateException("secret"))) {
            val heard = ArrayList<String>()
            assertNull(orWithoutKeystore<String?>(null, { heard += it }) { throw e })
            // The kind of failure only, never what it says.
            assertEquals(listOf(e.javaClass.simpleName), heard)
        }
        val heard = ArrayList<String>()
        assertNull(orWithoutKeystore<String?>(null, { heard += it }) { throw IOException("disk") })
        assertEquals(listOf("IOException"), heard)
        assertEquals("ok", orWithoutKeystore("no", {}) { "ok" })
    }

    @Test
    fun anUnreadableSecretIsTriedAgainAndThenLeft() = runBlocking {
        var tries = 0
        assertTrue(readUntilKnown(listOf(1, 1, 1)) { ++tries == 3 })
        assertEquals(3, tries)
        tries = 0
        assertFalse(readUntilKnown(listOf(1, 1, 1)) { tries++; false })
        assertEquals(4, tries)
        tries = 0
        // Known at once: no second look.
        assertTrue(readUntilKnown(listOf(60_000)) { tries++; true })
        assertEquals(1, tries)
    }

    @Test
    fun aMistakeOfOurOwnIsNotHidden() {
        var heard = false
        assertFailsWith<IllegalArgumentException> { orWithoutKeystore("no", { heard = true }) { throw IllegalArgumentException("bug") } }
        assertTrue(!heard)
    }
}
