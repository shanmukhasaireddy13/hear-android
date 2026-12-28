package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.view.KeyEvent
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.YtmServices

/**
 * The volume keys while Now Playing shows a computer's player: they turn that computer up and
 * down. A screen passes its key events here first; false means the key is the phone's as ever.
 */
internal class VolumeKeys(private val context: Context) {
    /** The key went down for the computer, so its coming up is not the phone's either. */
    private var held = false

    fun down(keyCode: Int): Boolean {
        if (!volume(keyCode)) return false
        val link = YtmServices.get(context).link
        val percent = link.volumeStep(up = keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        val name = link.now.value.chosen?.computer?.name
        held = percent != null
        if (percent != null && name != null) AppModel.get(context).notices.tryEmit(Notice(R.string.link_volume, name, percent))
        return held
    }

    fun up(keyCode: Int): Boolean = volume(keyCode) && held

    private fun volume(keyCode: Int) = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
}
