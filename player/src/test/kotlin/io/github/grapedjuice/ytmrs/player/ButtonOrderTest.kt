package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.player.NotificationButton.Close
import io.github.grapedjuice.ytmrs.player.NotificationButton.Like
import io.github.grapedjuice.ytmrs.player.NotificationButton.Radio
import io.github.grapedjuice.ytmrs.player.NotificationButton.Repeat
import io.github.grapedjuice.ytmrs.player.NotificationButton.Shuffle
import kotlin.test.Test
import kotlin.test.assertEquals

class ButtonOrderTest {
    @Test
    fun startsWithLikeAndShuffleOffByDefault() {
        // Hear hides Shuffle by default, keeping Like, Repeat, Radio, and Close.
        assertEquals(listOf(Like, Repeat, Radio, Close), ButtonOrder().shown)
        assertEquals(ButtonOrder(), ButtonOrder.read(null))
    }

    @Test
    fun savedAndReadBackTheSame() {
        val order = ButtonOrder().move(4, 0).with(Repeat, false).with(Radio, false)
        assertEquals("Close,Like,-Shuffle,-Repeat,-Radio", order.save())
        assertEquals(order, ButtonOrder.read(order.save()))
        assertEquals(listOf(Close, Like), order.shown)
    }

    @Test
    fun aButtonTurnedOnAgainComesBackInItsPlace() {
        val order = ButtonOrder().with(Repeat, false).with(Repeat, true)
        assertEquals(ButtonOrder(), order)
    }

    @Test
    fun movesWithinTheListOnly() {
        assertEquals(listOf(Shuffle, Repeat, Like, Radio, Close), ButtonOrder().move(0, 2).all)
        assertEquals(ButtonOrder(), ButtonOrder().move(0, 5))
        assertEquals(ButtonOrder(), ButtonOrder().move(-1, 2))
        assertEquals(ButtonOrder(), ButtonOrder().move(3, 3))
    }

    @Test
    fun readsWhatAnotherVersionSaved() {
        // An unknown name goes, one named twice counts once, and buttons not named come last.
        assertEquals(listOf(Radio, Like, Shuffle, Repeat, Close), ButtonOrder.read("Radio,Karaoke,Like,Radio").all)
        assertEquals(ButtonOrder(off = emptySet()), ButtonOrder.read(""))
        assertEquals(emptyList(), ButtonOrder.read("-Like,-Shuffle,-Repeat,-Radio,-Close").shown)
    }
}

class RadioInPlaceTest {
    @Test
    fun keepsTheSongAndWhatThePersonAdded() {
        val queue = listOf(Origin.Context, Origin.User, Origin.Context, Origin.User, Origin.Context, Origin.Auto)
        assertEquals(listOf(0, 1, 4, 5), leftBehindByRadio(queue, 2))
        assertEquals(emptyList(), leftBehindByRadio(listOf(Origin.Context), 0))
    }

    @Test
    fun repeatGoesRoundItsThreeStates() {
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_ALL, nextRepeatMode(androidx.media3.common.Player.REPEAT_MODE_OFF))
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_ONE, nextRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ALL))
        assertEquals(androidx.media3.common.Player.REPEAT_MODE_OFF, nextRepeatMode(androidx.media3.common.Player.REPEAT_MODE_ONE))
    }
}
