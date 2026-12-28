package io.github.grapedjuice.ytmrs.ui.settings

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import io.github.grapedjuice.ytmrs.player.Quality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TipRulesTest {
    private val fine = TipFacts(restricted = false, stopped = false, exempt = false, mobileData = false)

    private fun pick(facts: TipFacts, quality: Quality = Quality.Standard, vararg closed: Tip) =
        TipRules.pick(facts, quality, closed.map { it.name }.toSet())

    @Test
    fun noTipWhenNothingIsTheMatter() {
        assertNull(pick(fine))
        // Android's usual battery limits are no reason by themselves.
        assertNull(pick(fine.copy(exempt = true)))
    }

    @Test
    fun aboutTheBatteryWhenItsLimitsStopTheMusic() {
        assertEquals(Tip.Battery, pick(fine.copy(restricted = true)))
        assertEquals(Tip.Battery, pick(fine.copy(stopped = true)))
        // Nothing left to set.
        assertNull(pick(fine.copy(stopped = true, exempt = true)))
    }

    @Test
    fun aboutDataOnMobileDataOnly() {
        assertEquals(Tip.Data, pick(fine.copy(mobileData = true)))
        assertEquals(Tip.Data, pick(fine.copy(mobileData = true), Quality.High))
        assertNull(pick(fine.copy(mobileData = true), Quality.Saver))
    }

    @Test
    fun oneAtATimeAndNeverAClosedOne() {
        val both = fine.copy(restricted = true, mobileData = true)
        assertEquals(Tip.Battery, pick(both))
        assertEquals(Tip.Data, pick(both, Quality.Standard, Tip.Battery))
        assertNull(pick(both, Quality.Standard, Tip.Battery, Tip.Data))
    }

    @Test
    fun aStopWhilePlayingInTheBackgroundCounts() {
        val playing = RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
        assertTrue(TipRules.stopped(ApplicationExitInfo.REASON_OTHER, playing, at = 200, since = 100))
        assertTrue(TipRules.stopped(ApplicationExitInfo.REASON_SIGNALED, playing, at = 200, since = 100))
        // Too long ago.
        assertFalse(TipRules.stopped(ApplicationExitInfo.REASON_OTHER, playing, at = 50, since = 100))
        // Nothing was going on.
        assertFalse(TipRules.stopped(ApplicationExitInfo.REASON_OTHER, RunningAppProcessInfo.IMPORTANCE_CACHED, at = 200, since = 100))
        for (other in listOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_LOW_MEMORY)) {
            assertFalse(TipRules.stopped(other, playing, at = 200, since = 100))
        }
    }
}
