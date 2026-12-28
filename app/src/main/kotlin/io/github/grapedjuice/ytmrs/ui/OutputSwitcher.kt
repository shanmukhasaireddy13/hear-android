package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter2
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/**
 * Opens the system's output switcher (where the sound plays): the system dialog on
 * Android 14 and later, the System UI dialog on 12 and 13, the Settings panel on 10 and 11,
 * and Bluetooth settings before that or when none of them is there.
 */
fun openOutputSwitcher(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        if (MediaRouter2.getInstance(context).showSystemOutputSwitcher()) return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val intent = Intent("com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG")
            .setPackage("com.android.systemui")
            .putExtra("package_name", context.packageName)
        context.sendBroadcast(intent)
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val panel = Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
            .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (start(context, panel)) return
    }
    start(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun start(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private val headsetTypes = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_USB_HEADSET,
)

/**
 * The name of the headphones or speaker that sound most likely goes to, or null for the
 * phone itself. Follows devices connecting and disconnecting.
 */
@Composable
fun rememberOutputName(): String? {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    var name by remember { mutableStateOf<String?>(null) }
    DisposableEffect(audio) {
        fun refresh() {
            val outs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val best = outs.firstOrNull { it.type in headsetTypes || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) }
            name = best?.productName?.toString()?.takeIf { it.isNotBlank() }
        }
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refresh()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refresh()
        }
        refresh()
        audio.registerAudioDeviceCallback(callback, null)
        onDispose { audio.unregisterAudioDeviceCallback(callback) }
    }
    return name
}
