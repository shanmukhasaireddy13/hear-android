package io.github.grapedjuice.ytmrs.player

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.Who
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class SavedPremiumTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val mine = Who("mine", null)
    private val channel = Who("mine", "channel")
    private val theirs = Who("theirs", null)

    private fun prefs(): PlaybackPrefs = runBlocking { PlaybackPrefs(context).also { it.loaded.await() } }

    /** As the next launch has it, once what was changed in [from] is written. */
    private fun next(from: PlaybackPrefs): PlaybackPrefs = runBlocking {
        from.flush()
        prefs()
    }

    @Test
    fun theAnswerIsKeptForTheAccountAndChannelItIsAbout() {
        val first = prefs()
        assertNull(first.savedPremium(mine))
        first.savePremium(mine, true)
        first.savePremium(channel, false)
        val second = next(first)
        assertEquals(true, second.savedPremium(mine))
        assertEquals(false, second.savedPremium(channel))
        assertNull(second.savedPremium(theirs))
        second.savePremium(mine, false)
        assertEquals(false, next(second).savedPremium(mine))
    }

    @Test
    fun signingOutForgetsTheAnswersAndNotTheSwitch() {
        val first = prefs()
        first.savePremium(mine, false)
        first.setMusicPremium(true)
        first.forgetSavedPremium()
        assertNull(first.savedPremium(mine))
        val second = next(first)
        assertNull(second.savedPremium(mine))
        assertTrue(second.musicPremium.value)
    }

    @Test
    fun nothingOfItGoesInABackupAndNoIdIsWritten() {
        val first = prefs()
        first.savePremium(mine, true)
        first.setMusicPremium(true)
        next(first)
        assertFalse(BackupParts.settings(PlaybackPrefs.PREMIUM_FILE))
        val written = context.getSharedPreferences(PlaybackPrefs.PREMIUM_FILE, Context.MODE_PRIVATE).all.keys
        assertEquals(2, written.size)
        assertTrue(written.none { "mine" in it })
        assertFalse("musicPremium" in context.getSharedPreferences("playback", Context.MODE_PRIVATE).all)
    }

    @Test
    fun theScriptIsWantedOnlyWhenHighIsAskedOnThisNetwork() {
        val p = prefs()
        assertTrue(p.asksHigh(metered = false, mayHavePremium = true))
        assertTrue(p.asksHigh(metered = true, mayHavePremium = true))
        assertFalse(p.asksHigh(metered = false, mayHavePremium = false))
        p.setMobileQuality(Quality.Saver)
        assertTrue(p.asksHigh(metered = false, mayHavePremium = true))
        assertFalse(p.asksHigh(metered = true, mayHavePremium = true))
        p.setQuality(Quality.Standard)
        p.setMobileQuality(Quality.High)
        assertFalse(p.asksHigh(metered = false, mayHavePremium = true))
        assertTrue(p.asksHigh(metered = true, mayHavePremium = true))
    }
}
