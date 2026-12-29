package io.github.grapedjuice.ytmrs.ui

import io.github.grapedjuice.ytmrs.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToastsTest {
    private val toasts = Toasts()
    private val now get() = toasts.now!!

    @Test
    fun aRunningValueStaysInOnePopup() {
        toasts.running("40%", "volume")
        val first = now
        toasts.running("45%", "volume")
        assertEquals("45%", now.text)
        assertEquals(first.popup, now.popup)
        assertNotEquals(first.id, now.id)
    }

    @Test
    fun anOlderIdDoesNotDismissANewerValue() {
        toasts.running("40%", "volume")
        val first = now.id
        toasts.running("45%", "volume")
        toasts.dismiss(first)
        assertEquals("45%", now.text)
        toasts.dismiss(now.id)
        assertNull(toasts.now)
    }

    @Test
    fun ordinaryMessagesAreEachTheirOwnPopup() {
        toasts.toast("Saved")
        val first = now
        toasts.toast("Saved")
        assertNotEquals(first.popup, now.popup)
        assertEquals(now.id, now.popup)
    }

    @Test
    fun anotherMessageOrTopicTakesOverAsANewPopup() {
        toasts.running("40%", "volume")
        val volume = now.popup
        toasts.toast("Saved")
        assertNotEquals(volume, now.popup)
        val saved = now.popup
        toasts.running("40%", "volume")
        assertNotEquals(saved, now.popup)
        val again = now.popup
        toasts.running("2x", "speed")
        assertNotEquals(again, now.popup)
    }

    @Test
    fun aRunningValueDoesNotTakeAwayAButton() {
        toasts.toast("Removed", {})
        toasts.running("40%", "volume")
        assertEquals("Removed", now.text)
        toasts.toast("Signed out", R.string.sign_in) {}
        toasts.running("40%", "volume")
        assertEquals("Signed out", now.text)
        toasts.dismiss(now.id)
        toasts.running("40%", "volume")
        assertEquals("40%", now.text)
    }

    @Test
    fun aNoticeIsRunningOnlyWithATopic() {
        toasts.say(Notice(R.string.link_volume, "Desk", 40, topic = "volume"), "40%")
        val first = now.popup
        toasts.say(Notice(R.string.link_volume, "Desk", 45, topic = "volume"), "45%")
        assertEquals(first, now.popup)
        var undone = false
        toasts.say(Notice("Removed") { undone = true }, "Removed")
        assertNotEquals(first, now.popup)
        now.act!!()
        assertEquals(true, undone)
    }
}
