/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.grapedjuice.ytmrs.MainActivity
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.recognize.RECOGNIZE_ACTION

/** The Quick Settings tile that opens the app listening for the song around the phone. */
class RecognizeTile : TileService() {
    /** Android's own throws when Quick Settings goes away at that very moment; it asks again once it is back. */
    override fun onBind(intent: Intent?): IBinder? = try {
        super.onBind(intent)
    } catch (_: RuntimeException) {
        null
    }

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        // A button, never lit: it opens the app and is done.
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.recognize)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_recognize)
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        unlockAndRun { openApp() }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated") // The new one is used where there is one.
    private fun openApp() {
        // The app's first screen comes to the front as it is, without the full screen lyrics that may be over it.
        val intent = Intent(this, MainActivity::class.java).setAction(RECOGNIZE_ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 2, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
