package io.github.grapedjuice.ytmrs.ui.settings

import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlaybackPrefs
import io.github.grapedjuice.ytmrs.player.Quality
import io.github.grapedjuice.ytmrs.player.QualityRules
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalMotion
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.openAppSettings
import io.github.grapedjuice.ytmrs.ui.tight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What there is a tip about; the first one that fits is shown. */
internal enum class Tip(@StringRes val title: Int, @StringRes val words: Int, @StringRes val button: Int) {
    /** Android's battery limits stop the music. */
    Battery(R.string.tip_battery, R.string.tip_battery_words, R.string.tip_battery_button),

    /** Music streams at more than Data saver on mobile data. */
    Data(R.string.tip_data, R.string.tip_data_words, R.string.tip_data_button),
}

/**
 * How things are on the phone: Aeri may do little in the background ([restricted]), was stopped
 * there lately ([stopped]), is left out of the battery limits ([exempt]), and is on mobile data
 * that counts ([mobileData]).
 */
internal data class TipFacts(val restricted: Boolean, val stopped: Boolean, val exempt: Boolean, val mobileData: Boolean)

internal object TipRules {
    /** The tip that fits, without the [closed] ones; [quality] is what streams on mobile data. */
    fun pick(facts: TipFacts, quality: Quality, closed: Set<String>): Tip? = Tip.entries.firstOrNull { tip ->
        tip.name !in closed && when (tip) {
            Tip.Battery -> facts.restricted || (facts.stopped && !facts.exempt)
            Tip.Data -> facts.mobileData && quality != Quality.Saver
        }
    }

    /**
     * Whether the end of the app at [at], for a [reason] of the system's, was a stop in the middle
     * of playing or downloading in the background, and not before [since]. A crash, a stop by the
     * listener and too little memory are other matters.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    fun stopped(reason: Int, importance: Int, at: Long, since: Long): Boolean =
        at > since && importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE && when (reason) {
            ApplicationExitInfo.REASON_OTHER, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> true
            else -> false
        }
}

/** The tip at the top of Settings: what it goes by, and which ones were closed. A closed one never comes back. */
@Stable
internal class SettingsTips(context: Context, private val playback: PlaybackPrefs, private val scope: CoroutineScope) {
    private val context = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { this.context.getSharedPreferences("settings_tips", Context.MODE_PRIVATE) }

    /** Null until they are read. */
    private var closed by mutableStateOf<Set<String>?>(null)
    private var facts by mutableStateOf<TipFacts?>(null)

    /** Sees how things are now. */
    suspend fun look() {
        playback.loaded.await()
        val (shut, now) = withContext(disk) { prefs.getStringSet(CLOSED, null).orEmpty().toSet() to read() }
        if (closed == null) closed = shut
        facts = now
    }

    /** The tip to show, when music streams at [quality] on mobile data. */
    fun fitting(quality: Quality): Tip? = TipRules.pick(facts ?: return null, quality, closed ?: return null)

    fun close(tip: Tip) {
        val all = closed.orEmpty() + tip.name
        closed = all
        scope.launch(disk) { prefs.edit { putStringSet(CLOSED, all) } }
    }

    private fun read(): TipFacts {
        val activity = context.getSystemService(ActivityManager::class.java)
        val exempt = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        val network = context.getSystemService(ConnectivityManager::class.java)
        val cellular = network?.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val counts = network?.isActiveNetworkMetered == true
        return TipFacts(
            restricted = Build.VERSION.SDK_INT >= 28 && activity?.isBackgroundRestricted == true,
            stopped = Build.VERSION.SDK_INT >= 30 && !exempt && activity != null && wasStopped(activity),
            exempt = exempt,
            mobileData = cellular && counts,
        )
    }

    /** An update stops the app, too: only what came after the last one counts. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun wasStopped(activity: ActivityManager): Boolean {
        val updated = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val since = maxOf(updated, System.currentTimeMillis() - LATELY_MS)
        return activity.getHistoricalProcessExitReasons(null, 0, 8).any { TipRules.stopped(it.reason, it.importance, it.timestamp, since) }
    }

    private companion object {
        const val CLOSED = "closed"

        /** A week. */
        const val LATELY_MS = 7 * 24 * 3_600_000L
    }
}

private val Tip.icon: ImageVector
    get() = when (this) {
        Tip.Battery -> Icons.Zap
        Tip.Data -> Icons.Gauge
    }

/** One tip, only when it fits right now: what is the matter, a button that sees to it, and a cross that closes it for good. */
@Composable
internal fun TipCard(model: AppModel) {
    val tips = model.settingsTips
    val ui = LocalUi.current
    val context = LocalContext.current
    val motion = LocalMotion.current
    val owner = LocalLifecycleOwner.current
    // Again on the way back from Android's settings.
    LaunchedEffect(tips, owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { tips.look() } }
    val playback = model.services.playbackPrefs
    val quality by playback.quality.collectAsState()
    val mobile by playback.mobileQuality.collectAsState()
    val tip = tips.fitting(QualityRules.streaming(quality, mobile, metered = true))
    // What closes is still drawn.
    var last by remember { mutableStateOf(tip) }
    SideEffect { if (tip != null) last = tip }
    val open by animateFloatAsState(if (tip != null) 1f else 0f, motion.moveTween(280), label = "tip")
    if (tip == null && open == 0f) return
    val shown = tip ?: last ?: return
    Row(
        Modifier.clipToBounds()
            .layout { measurable, c ->
                val p = measurable.measure(c)
                layout(p.width, (p.height * open).roundToInt()) { p.place(0, 0) }
            }
            .graphicsLayer { alpha = open }
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp).fillMaxWidth().clip(Ytm.corners.panel(24)).background(Ytm.surface2)
            .padding(start = 14.dp, end = 4.dp, top = 14.dp, bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(44.dp).clip(Ytm.corners.thumb(14)).background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
            Icon(shown.icon, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(shown.title), color = Ytm.text, style = tight(15.sp, FontWeight.Bold))
            Text(stringResource(shown.words), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em, modifier = Modifier.padding(top = 2.dp))
            TipButton(stringResource(shown.button)) {
                when (shown) {
                    Tip.Battery -> openAppSettings(context)
                    Tip.Data -> {
                        playback.setMobileQuality(Quality.Saver)
                        ui.toast(ui.string(R.string.tip_data_done))
                    }
                }
            }
        }
        IconButton(Icons.Close, stringResource(R.string.tip_close), { tips.close(shown) }, size = 40.dp, iconSize = 18.dp)
    }
}

/** The tip's button, 34 tall; taps land in 48. */
@Composable
private fun TipButton(label: String, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.padding(top = 10.dp).minTouchTarget().clickable(interactionSource = press, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 34.dp).clip(Ytm.corners.button(17)).background(Ytm.accent).indication(press, LocalIndication.current).padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = Ytm.onAccent, style = tight(13.sp, FontWeight.Bold))
        }
    }
}
