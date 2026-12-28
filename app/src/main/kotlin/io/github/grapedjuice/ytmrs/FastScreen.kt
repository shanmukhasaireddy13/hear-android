package io.github.grapedjuice.ytmrs

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** A way the screen can run (an [android.view.Display.Mode], as plain values so the choice can be tested). */
internal data class ScreenMode(val id: Int, val width: Int, val height: Int, val rate: Float)

/** No mode asked for: the phone decides. */
internal const val ANY_MODE = 0

/**
 * The mode to ask for: the fastest of [modes] at the resolution the screen has now, in mode [now].
 * [ANY_MODE] in battery saver ([saver]), when the screen has one speed only, and when it is not
 * known which mode it is in.
 */
internal fun fastestMode(modes: List<ScreenMode>, now: Int, saver: Boolean): Int {
    if (saver) return ANY_MODE
    val current = modes.firstOrNull { it.id == now } ?: return ANY_MODE
    val same = modes.filter { it.width == current.width && it.height == current.height }
    val fastest = same.maxBy { it.rate }
    // Rates less than 1 apart (59.94 and 60) are the same speed.
    if (fastest.rate - same.minOf { it.rate } < 1f) return ANY_MODE
    return if (fastest.rate - current.rate < 1f) current.id else fastest.id
}

/**
 * Asks for the screen's fastest speed while [activity] is in view. Many phones hold an app that asks
 * for nothing at 60 frames a second, on a screen that can do 120. Asking draws nothing by itself, so
 * the phone can still slow down a screen on which nothing moves.
 */
internal class FastScreen(private val activity: ComponentActivity) : DefaultLifecycleObserver {
    private val displays = activity.getSystemService(DisplayManager::class.java)
    private val power = activity.getSystemService(PowerManager::class.java)

    /** Another resolution, another screen (a foldable) or the phone's own speed setting: choose again. */
    private val changes = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) = ask()
    }

    private val saver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = ask()
    }

    override fun onStart(owner: LifecycleOwner) {
        displays?.registerDisplayListener(changes, null)
        ContextCompat.registerReceiver(activity, saver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        ask()
    }

    override fun onResume(owner: LifecycleOwner) = ask()

    override fun onStop(owner: LifecycleOwner) {
        displays?.unregisterDisplayListener(changes)
        activity.unregisterReceiver(saver)
    }

    /** Writes to the window only when what it asks for changes. */
    private fun ask() {
        val saving = power?.isPowerSaveMode == true
        val window = activity.window ?: return
        val mode = mode(saving)
        val attributes = window.attributes
        if (attributes.preferredDisplayModeId != mode) {
            attributes.preferredDisplayModeId = mode
            window.attributes = attributes
        }
        // Android 15 and later draw a large thing that changes at a "normal" speed, 60 on many phones,
        // whatever mode the screen is in. That is the player opening and a page sliding in here.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && window.isFrameRatePowerSavingsBalanced != saving) {
            window.isFrameRatePowerSavingsBalanced = saving
        }
    }

    private fun mode(saving: Boolean): Int = try {
        val display = ContextCompat.getDisplayOrDefault(activity)
        fastestMode(display.supportedModes.map { ScreenMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }, display.mode.modeId, saving)
    } catch (_: RuntimeException) {
        // Some virtual screens have no modes to read.
        ANY_MODE
    }
}
