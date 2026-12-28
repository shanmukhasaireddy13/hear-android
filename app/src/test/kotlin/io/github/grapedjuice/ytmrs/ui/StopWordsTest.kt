package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What is said when playback stops by itself, and what is offered with it. */
class StopWordsTest {
    @Test
    fun aRefusalForWantOfAnAccountSaysSo() {
        assertEquals(R.string.playback_sign_in, stopWords(StopReason.SignIn))
        assertEquals(R.string.playback_not_for_account, stopWords(StopReason.NotForAccount))
        assertEquals(R.string.playback_failed, stopWords(StopReason.Songs))
        assertEquals(R.string.playback_offline, stopWords(StopReason.Offline))
        assertEquals(R.string.upload_failed, stopWords(StopReason.Upload))
    }

    @Test
    fun signInIsOfferedOnlyToWhoeverIsSignedOut() {
        assertEquals(R.string.sign_in, stopButton(StopReason.SignIn))
        StopReason.entries.filter { it != StopReason.SignIn }.forEach { assertNull(it.name, stopButton(it)) }
    }
}
