package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.view.KeyEvent
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.YtmServices

/** The toast that counts the volume is one, however often a key is pressed. */
private const val VOLUME_TOPIC = "volume"

/**
 * The volume keys while Now Playing shows a computer's player: they turn that computer up and
 * down. A screen passes its key events here first; false means the key is the phone's as ever.
 */
internal class VolumeKeys(
    /** Turns the computer a step up or down: its volume in percent then, null when there is none to turn. */
    private val step: (up: Boolean) -> Int?,
    /** The computer's name. */
    private val computer: () -> String?,
    private val say: (Notice) -> Unit,
) {
    constructor(context: Context) : this(
        step = { up -> YtmServices.get(context).link.volumeStep(up = up) },
        computer = { YtmServices.get(context).link.now.value.chosen?.computer?.name },
        say = { AppModel.get(context).notices.tryEmit(it) },
    )

    /** The key went down for the computer, so its coming up is not the phone's either. */
    private var held = false

    fun down(keyCode: Int): Boolean {
        if (!volume(keyCode)) return false
        val percent = step(keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        val name = computer()
        held = percent != null
        if (percent != null && name != null) say(Notice(R.string.link_volume, name, percent, topic = VOLUME_TOPIC))
        return held
    }

    fun up(keyCode: Int): Boolean = volume(keyCode) && held

    private fun volume(keyCode: Int) = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
}
