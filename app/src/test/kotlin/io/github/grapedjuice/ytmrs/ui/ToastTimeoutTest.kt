package io.github.grapedjuice.ytmrs.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ToastTimeoutTest {
    @Test
    fun plainToastKeepsTheRecommendedTime() {
        assertEquals(TOAST_MS, toastTimeoutMs(TOAST_MS, hasAction = false, a11yOn = false))
        assertEquals(TOAST_MS, toastTimeoutMs(TOAST_MS, hasAction = false, a11yOn = true))
    }

    @Test
    fun undoWithoutAccessibilityKeepsTheRecommendedTime() {
        assertEquals(TOAST_MS, toastTimeoutMs(TOAST_MS, hasAction = true, a11yOn = false))
    }

    @Test
    fun undoWithAccessibilityStaysAtLeastTenSeconds() {
        assertEquals(TOAST_ACTION_A11Y_MS, toastTimeoutMs(TOAST_MS, hasAction = true, a11yOn = true))
    }

    @Test
    fun aLongerUserSettingWins() {
        assertEquals(60_000L, toastTimeoutMs(60_000L, hasAction = true, a11yOn = true))
        assertEquals(30_000L, toastTimeoutMs(30_000L, hasAction = false, a11yOn = false))
    }
}
