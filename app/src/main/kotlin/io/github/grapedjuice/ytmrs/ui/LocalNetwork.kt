package io.github.grapedjuice.ytmrs.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.player.mayUseLocalNetwork

/** Whether the app may reach other devices on the local network, and asking for it. */
class LocalNetwork(val allowed: Boolean, val ask: () -> Unit)

/**
 * The local network's permission, for a page that needs it (computers, speakers, a source at
 * home). Before Android 17 it is always allowed. [LocalNetwork.ask] shows Android's window, or
 * the app's page in Android's settings once Android no longer shows one; the page says first
 * what it is for. Follows a change made in Android's settings.
 */
@Composable
fun rememberLocalNetwork(): LocalNetwork {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(mayUseLocalNetwork(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Turned down for good, no window was shown: only Android's settings can change it now.
        if (!granted && activity(context)?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_LOCAL_NETWORK) == false) openAppSettings(context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { allowed = mayUseLocalNetwork(context) }
    }
    return remember(allowed, launcher) { LocalNetwork(allowed) { launcher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) } }
}

/** The activity [context] is in. */
internal fun activity(context: Context): ComponentActivity? {
    var c: Context? = context
    while (c is ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

/** The app's own page in Android's settings, where a permission turned down for good can be given. */
internal fun openAppSettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    } catch (_: ActivityNotFoundException) {
    }
}
