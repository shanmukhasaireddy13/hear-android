package io.github.grapedjuice.ytmrs.player

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Whether the app may reach other devices on the local network. From Android 17 on the person is
 * asked about that (the app's `rememberLocalNetwork` does it); before, it always may. Look here
 * before searching the network: without it the system can put up a window of its own.
 */
fun mayUseLocalNetwork(context: Context): Boolean =
    Build.VERSION.SDK_INT < LOCAL_NETWORK_ASKED ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** Android 17. */
private const val LOCAL_NETWORK_ASKED = 37
