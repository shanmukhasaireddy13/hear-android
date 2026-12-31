package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.update.Update
import io.github.grapedjuice.ytmrs.innertube.update.UpdateChannel
import io.github.grapedjuice.ytmrs.innertube.update.UpdateProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateRulesTest {
    @Test
    fun upgradeFromBeforeVersionTrackingUsesPackageHistoryOnlyWhenNeeded() {
        assertFalse(isUpgrade(null, "0.0.4") { false })
        assertTrue(isUpgrade(null, "0.0.4") { true })
        assertFalse(isUpgrade("0.0.4", "0.0.4") { error("Already tracked") })
        assertFalse(isUpgrade("0.0.5", "0.0.4") { true })
        assertTrue(isUpgrade("0.0.3", "0.0.4") { false })
    }

    private val one = Update("1.1.0", "https://github.com/a.apk", size = 100)
    private val two = Update("1.2.0", "https://github.com/b.apk", size = 200)

    private fun after(from: UpdateState, vararg events: UpdateEvent): UpdateState = events.fold(from) { s, e -> UpdateRules.next(s, e) }

    @Test
    fun theChannelIsNightlyWhileStableIsNotAvailable() {
        for (picked in listOf(null, "Stable", "Nightly", "junk")) {
            assertEquals(UpdateChannel.Nightly, UpdateRules.channel(picked, stableAvailable = false), picked)
        }
        assertEquals(UpdateChannel.Stable, UpdateRules.channel("Stable", stableAvailable = true))
        for (picked in listOf(null, "Nightly", "junk")) {
            assertEquals(UpdateChannel.Nightly, UpdateRules.channel(picked, stableAvailable = true), picked)
        }
    }

    @Test
    fun fromTheCheckToTheInstall() {
        var s: UpdateState = UpdateState.Idle
        fun step(e: UpdateEvent, want: UpdateState) {
            s = UpdateRules.next(s, e)
            assertEquals(want, s)
        }
        step(UpdateEvent.Check, UpdateState.Checking)
        step(UpdateEvent.Found(one), UpdateState.Available(one))
        step(UpdateEvent.Start(one), UpdateState.Downloading(one, 0, 100))
        step(UpdateEvent.Progress(40, 100), UpdateState.Downloading(one, 40, 100))
        step(UpdateEvent.Finished, UpdateState.Ready(one))
        step(UpdateEvent.Install, UpdateState.Installing(one))
        step(UpdateEvent.Asked, UpdateState.Installing(one, asked = true))
        step(UpdateEvent.Stopped, UpdateState.Ready(one))
    }

    @Test
    fun nothingNewer() {
        assertEquals(UpdateState.UpToDate, after(UpdateState.Idle, UpdateEvent.Check, UpdateEvent.NoneFound))
        // The app looked by itself: nobody asked, so nothing is said.
        assertEquals(UpdateState.Idle, after(UpdateState.Idle, UpdateEvent.NoneFound))
        assertEquals(UpdateState.UpToDate, after(UpdateState.UpToDate, UpdateEvent.NoneFound))
        // A release taken back is offered no more.
        assertEquals(UpdateState.Idle, after(UpdateState.Available(one), UpdateEvent.NoneFound))
    }

    @Test
    fun aFailedCheckCanBeRepeated() {
        val failed = after(UpdateState.Checking, UpdateEvent.Broke(UpdateProblem.Offline))
        assertEquals(UpdateState.Failed(UpdateProblem.Offline), failed)
        assertNull(failed.update)
        // There is nothing to download yet.
        assertEquals(failed, after(failed, UpdateEvent.Start(one)))
        assertEquals(UpdateState.Checking, after(failed, UpdateEvent.Check))
        assertEquals(UpdateState.Limited(5), after(UpdateState.Checking, UpdateEvent.Limited(5)))
        assertEquals(UpdateState.Checking, after(UpdateState.Limited(5), UpdateEvent.Check))
    }

    @Test
    fun aCheckDoesNotDisturbADownloadOrAnInstall() {
        for (s in listOf(UpdateState.Downloading(one, 5, 100), UpdateState.Installing(one), UpdateState.Installing(one, asked = true))) {
            for (e in listOf(UpdateEvent.Check, UpdateEvent.Found(two), UpdateEvent.NoneFound, UpdateEvent.Start(two), UpdateEvent.Kept(two, true), UpdateEvent.Limited(1))) {
                assertEquals(s, after(s, e), "$e")
            }
        }
    }

    @Test
    fun aDownloadedVersionStaysReadyUntilANewerOne() {
        val ready = UpdateState.Ready(one)
        assertEquals(ready, after(ready, UpdateEvent.Found(one)))
        // Checked again by hand: its package is still here.
        assertEquals(ready, after(ready, UpdateEvent.Check, UpdateEvent.Found(one, ready = true)))
        assertEquals(UpdateState.Available(two), after(ready, UpdateEvent.Found(two)))
    }

    @Test
    fun aDownloadCanBeStoppedOrFail() {
        val going = UpdateState.Downloading(one, 5, 100)
        assertEquals(UpdateState.Available(one), after(going, UpdateEvent.Stopped))
        val failed = after(going, UpdateEvent.Broke(UpdateProblem.Download))
        assertEquals(UpdateState.Failed(UpdateProblem.Download, one), failed)
        assertEquals(UpdateState.Downloading(one, 0, 100), after(failed, UpdateEvent.Start(one)))
        assertEquals(UpdateState.Failed(UpdateProblem.Blocked, one), after(UpdateState.Installing(one), UpdateEvent.Broke(UpdateProblem.Blocked)))
        // Late news of a stopped download changes nothing.
        assertEquals(UpdateState.Available(one), after(UpdateState.Available(one), UpdateEvent.Progress(9, 100)))
        assertEquals(UpdateState.Available(one), after(UpdateState.Available(one), UpdateEvent.Finished))
        assertEquals(UpdateState.Available(one), after(UpdateState.Available(one), UpdateEvent.Broke(UpdateProblem.Download)))
    }

    @Test
    fun onlyADownloadedVersionIsInstalled() {
        for (s in listOf(UpdateState.Idle, UpdateState.Checking, UpdateState.UpToDate, UpdateState.Available(one), UpdateState.Downloading(one, 5, 100), UpdateState.Installing(one))) {
            assertEquals(s, after(s, UpdateEvent.Install))
        }
        // Android's window was closed without an answer: it can be asked again.
        assertEquals(UpdateState.Installing(one), after(UpdateState.Installing(one, asked = true), UpdateEvent.Install))
    }

    @Test
    fun whatWasKeptComesBackOnce() {
        assertEquals(UpdateState.Ready(one), after(UpdateState.Idle, UpdateEvent.Kept(one, true)))
        assertEquals(UpdateState.Available(one), after(UpdateState.Idle, UpdateEvent.Kept(one, false)))
        assertEquals(UpdateState.Checking, after(UpdateState.Checking, UpdateEvent.Kept(one, true)))
    }

    @Test
    fun aSkippedVersionIsNotOfferedAgain() {
        assertEquals(UpdateState.Idle, after(UpdateState.Available(one), UpdateEvent.Dropped))
        assertEquals(UpdateState.Idle, after(UpdateState.Ready(one), UpdateEvent.Dropped))
        assertEquals(UpdateState.Idle, after(UpdateState.Failed(UpdateProblem.OtherKey, one), UpdateEvent.Dropped))
        assertEquals(UpdateState.Installing(one), after(UpdateState.Installing(one), UpdateEvent.Dropped))
        assertEquals(UpdateState.UpToDate, after(UpdateState.UpToDate, UpdateEvent.Dropped))

        assertNull(UpdateRules.offered(one, skipped = "1.1.0"))
        assertEquals(two, UpdateRules.offered(two, skipped = "1.1.0"))
        assertEquals(one, UpdateRules.offered(one, skipped = null))
        assertNull(UpdateRules.offered(null, skipped = null))
    }

    @Test
    fun aRefusedVersionIsNotFetchedAgainByItself() {
        assertTrue(UpdateRules.fetched("1.1.0", skipped = null, refused = null))
        assertFalse(UpdateRules.fetched("1.1.0", skipped = "1.1.0", refused = null))
        assertFalse(UpdateRules.fetched("1.1.0", skipped = null, refused = "1.1.0"))
        assertTrue(UpdateRules.fetched("1.2.0", skipped = "1.1.0", refused = "1.1.0"))
        assertTrue(UpdateProblem.OtherKey.lasting)
        assertFalse(UpdateProblem.Offline.lasting)
    }

    @Test
    fun oneCheckADay() {
        val day = UpdateRules.DAY_MS
        assertTrue(UpdateRules.due(0, 5))
        assertFalse(UpdateRules.due(1000, 1000 + day - 1))
        assertTrue(UpdateRules.due(1000, 1000 + day))
        // The clock was set back.
        assertTrue(UpdateRules.due(1000 + day, 1000))
    }
}

class UpdatePackageTest {
    private val app = PackageFacts("io.example", 600, "0.6.0", setOf("key"))

    private fun new(f: PackageFacts.() -> PackageFacts) = UpdatePackage.compare(app, app.copy(versionCode = 700, versionName = "0.7.0").f())

    @Test
    fun aNewerPackageOfTheSameAppAndKeyIsTaken() {
        assertNull(new { this })
        assertEquals(UpdateProblem.OtherApp, new { copy(name = "io.other") })
        assertEquals(UpdateProblem.OtherKey, new { copy(signers = setOf("other")) })
        assertEquals(UpdateProblem.OtherKey, new { copy(signers = setOf("key", "other")) })
        assertEquals(UpdateProblem.Damaged, new { copy(signers = emptySet()) })
        assertEquals(UpdateProblem.Damaged, UpdatePackage.compare(app, null))
    }

    @Test
    fun aKeyThatWasChangedProperlyIsTaken() {
        assertNull(new { copy(signers = setOf("new"), earlierSigners = setOf("key", "new")) })
        assertEquals(UpdateProblem.OtherKey, new { copy(signers = setOf("new"), earlierSigners = setOf("old", "new")) })
    }

    @Test
    fun onlyANewerOneIsTaken() {
        assertEquals(UpdateProblem.NotNewer, new { copy(versionCode = 500) })
        assertEquals(UpdateProblem.NotNewer, new { copy(versionCode = 600, versionName = "0.6.0") })
        // Test builds have the version code of the release they lead up to.
        assertEquals(UpdateProblem.NotNewer, new { copy(versionCode = 600, versionName = "0.6.0-nightly.20261223") })
        val test = app.copy(versionName = "0.6.0-nightly.20261223")
        assertNull(UpdatePackage.compare(test, app))
        assertNull(UpdatePackage.compare(test, app.copy(versionName = "0.6.0-nightly.20261224")))
        assertEquals(UpdateProblem.NotNewer, UpdatePackage.compare(test, test))
    }
}
