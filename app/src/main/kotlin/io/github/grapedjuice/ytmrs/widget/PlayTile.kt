package io.github.grapedjuice.ytmrs.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.grapedjuice.ytmrs.MainActivity
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayingNow
import io.github.grapedjuice.ytmrs.player.PlayingNowStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import io.github.grapedjuice.ytmrs.player.R as PlayerR

/**
 * The Quick Settings tile: lit while music plays, a tap pauses it or goes on with the last
 * queue. It only looks at what plays while the panel is open.
 */
class PlayTile : TileService() {
    private var watching: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        watching?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        watching = scope
        val store = PlayingNowStore.get(this)
        scope.launch {
            store.read()
            store.now.collect { show(it) }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
        super.onStopListening()
    }

    override fun onDestroy() {
        watching?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        // Nothing to go on with yet: the app opens instead.
        if (PlayingNowStore.get(this).now.value == null) unlockAndRun { openApp() } else sendBroadcast(WidgetCommands.intent(this, WidgetCommand.Toggle))
    }

    private fun show(now: PlayingNow?) {
        val tile = qsTile ?: return
        val playing = now?.playing == true
        tile.state = if (playing) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.icon = Icon.createWithResource(this, PlayerR.drawable.ic_playback_wave)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.label = getString(R.string.app_name)
            tile.subtitle = now?.title ?: getString(R.string.widget_nothing)
        } else {
            tile.label = now?.title ?: getString(R.string.app_name)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tile.stateDescription = getString(if (playing) R.string.tile_playing else R.string.tile_paused)
        tile.updateTile()
    }

    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated") // The new one is used where there is one.
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
