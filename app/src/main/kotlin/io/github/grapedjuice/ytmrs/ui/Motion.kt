package io.github.grapedjuice.ytmrs.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Eased at both ends, so a change does not visibly start or stop. */
val Seamless = CubicBezierEasing(0.37f, 0f, 0.63f, 1f)

/** The settle curve used for small moves (rows sliding, the play button's shape). */
val Settle = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

/** The curve colors ease on. */
val ColorEase = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

/**
 * How things move. [dm] scales movement (0: none), [fm] scales fades (Reduce motion keeps
 * fades but drops movement). Springs run slower by the same factor. [lite] asks for the
 * cheaper effects (a crossfade for the cover melt). [saver] is the phone's battery saver, whatever
 * the effects are set to.
 */
@Immutable
data class Motion(val dm: Float = 1f, val fm: Float = 1f, val reduce: Boolean = false, val lite: Boolean = false, val saver: Boolean = false) {
    fun move(ms: Int): Int = (ms * dm).roundToInt()
    fun fade(ms: Int): Int = (ms * fm).roundToInt()

    fun <T> moveTween(ms: Int, easing: Easing = Settle, delay: Int = 0): FiniteAnimationSpec<T> =
        if (dm == 0f) snap() else tween(move(ms), move(delay), easing)

    fun <T> fadeTween(ms: Int, easing: Easing = Seamless, delay: Int = 0): FiniteAnimationSpec<T> =
        if (fm == 0f) snap() else tween(fade(ms), fade(delay), easing)

    /** A spring of stiffness [k] and damping ratio [z], slowed with [dm]; none when movement is off. */
    fun <T> spring(k: Float, z: Float, threshold: T? = null): FiniteAnimationSpec<T> =
        if (dm == 0f) snap() else springSpec(k / (dm * dm), z, threshold)

    /** No movement at all: things jump to where they end. */
    val still: Boolean get() = dm == 0f
}

private fun <T> springSpec(k: Float, z: Float, threshold: T?): SpringSpec<T> =
    if (threshold != null) spring(dampingRatio = z, stiffness = k, visibilityThreshold = threshold) else spring(dampingRatio = z, stiffness = k)

val LocalMotion = staticCompositionLocalOf { Motion() }

/** How rich the effects are: Auto goes Lite in battery saver and on low-memory phones. */
enum class Effects { Auto, Full, Lite }

/** What Settings shows and changes: the speed scale (1 normal, 0.5 twice as fast, 0 off), Reduce motion, effects. */
data class MotionSettings(val scale: Float = 1f, val reduce: Boolean = false, val effects: Effects = Effects.Auto)

/**
 * The motion settings: a duration multiplier (1 normal, 0.5 twice as fast, 0 off), Reduce
 * motion and Effects. The system's "remove animations" switch counts as Reduce motion.
 */
class MotionPrefs(context: Context) {
    private val context = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { this.context.getSharedPreferences("motion", Context.MODE_PRIVATE) }
    private val _motion = MutableStateFlow(Motion())
    val motion: StateFlow<Motion> = _motion.asStateFlow()
    private val _settings = MutableStateFlow(MotionSettings())
    val settings: StateFlow<MotionSettings> = _settings.asStateFlow()

    init {
        scope.launch {
            _settings.value = MotionSettings(
                scale = prefs.getFloat(SCALE, 1f).coerceIn(0f, 8f),
                reduce = prefs.getBoolean(REDUCE, false),
                effects = Effects.entries.getOrNull(prefs.getInt(EFFECTS, 0)) ?: Effects.Auto,
            )
            publish()
        }
        // Battery saver on or off changes what Auto picks.
        val power = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: android.content.Intent?) = publish()
        }
        androidx.core.content.ContextCompat.registerReceiver(this.context, power, android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun setScale(value: Float) {
        _settings.value = _settings.value.copy(scale = value.coerceIn(0f, 8f))
        publish()
        scope.launch { prefs.edit { putFloat(SCALE, _settings.value.scale) } }
    }

    fun setReduceMotion(on: Boolean) {
        _settings.value = _settings.value.copy(reduce = on)
        publish()
        scope.launch { prefs.edit { putBoolean(REDUCE, on) } }
    }

    fun setEffects(e: Effects) {
        _settings.value = _settings.value.copy(effects = e)
        publish()
        scope.launch { prefs.edit { putInt(EFFECTS, e.ordinal) } }
    }

    /** Whether Auto would pick Lite right now (battery saver, or a low-memory phone). */
    fun autoIsLite(): Boolean {
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        return pm?.isPowerSaveMode == true || am?.isLowRamDevice == true
    }

    private fun publish() {
        val s = _settings.value
        val system = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val rm = s.reduce || system
        val lite = when (s.effects) {
            Effects.Full -> false
            Effects.Lite -> true
            Effects.Auto -> autoIsLite()
        }
        val scale = s.scale
        _motion.value = Motion(dm = if (rm) 0f else scale, fm = if (scale == 0f) 0f else if (rm) 1f else scale, reduce = rm, lite = lite, saver = context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true)
    }

    private companion object {
        const val SCALE = "durationScale"
        const val REDUCE = "reduceMotion"
        const val EFFECTS = "effects"
    }
}

/**
 * How the blocks of a [Cascade] come in: each takes [ms] and rises [rise], [apart] after the one
 * before (at most [most] are staggered; later ones come in with the last of them). The first
 * starts after [wait].
 */
class Entrance internal constructor(
    internal val ms: Int = 320,
    internal val apart: Int = 35,
    internal val most: Int = 14,
    internal val rise: Dp = 12.dp,
    internal val wait: Int = 0,
    internal val easing: Easing = Settle,
) {
    companion object {
        /** A list's rows. */
        val Rows = Entrance()

        /** What a [Skeleton] stood for: its gray goes first, then the page rises in. */
        val Page = Entrance(ms = 520, apart = 60, most = 6, rise = 20.dp, wait = 120, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
    }
}

/**
 * A list's entrance: each block fades in and rises, one after the other, as [by] says. One clock
 * drives every block, so it costs a frame per step while it runs and nothing after. Reduce motion
 * keeps the fade and drops the rise.
 */
@androidx.compose.runtime.Stable
class Cascade internal constructor(done: Boolean, internal val by: Entrance = Entrance.Rows) {
    internal val clock = androidx.compose.animation.core.Animatable(if (done) Float.MAX_VALUE else 0f)
    internal var rise = true

    /** New content arrived and its cascade is about to start: keep the blocks hidden until it does. */
    @Volatile internal var armed = false

    internal suspend fun run(motion: Motion) {
        clock.snapTo(0f)
        armed = false
        if (motion.fm == 0f) {
            clock.snapTo(Float.MAX_VALUE)
            return
        }
        rise = !motion.still
        val total = (by.wait + by.most * by.apart + by.ms).toFloat()
        clock.animateTo(total, tween(motion.fade(total.toInt()), easing = androidx.compose.animation.core.LinearEasing))
        clock.snapTo(Float.MAX_VALUE)
    }

    /** Everything in place, at once. */
    internal suspend fun settle() {
        armed = false
        clock.snapTo(Float.MAX_VALUE)
    }

    /** How far block [index] is in, 0 to 1, eased. */
    internal fun shown(index: Int): Float {
        val c = clock.value
        if (armed) return 0f
        if (c == Float.MAX_VALUE) return 1f
        val t = ((c - by.wait - minOf(index, by.most) * by.apart) / by.ms).coerceIn(0f, 1f)
        return by.easing.transform(t)
    }
}

/**
 * A cascade that plays once each time [key] (the content shown) changes to something new,
 * and not again when the same content comes back (a tab switch or Back).
 */
@androidx.compose.runtime.Composable
fun rememberCascade(key: Any?, by: Entrance = Entrance.Rows): Cascade {
    val motion = androidx.compose.runtime.rememberUpdatedState(LocalMotion.current)
    var played by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    // By content: an equal copy of what already played (a feed sent again) does not play it again.
    // Worked out only when the key is a new object (data classes compare themselves first).
    val id = androidx.compose.runtime.remember(key) { key?.hashCode() ?: 0 }
    val cascade = androidx.compose.runtime.remember { Cascade(done = key == null || played == id, by = by) }
    if (key != null && played != id) cascade.armed = true
    androidx.compose.runtime.LaunchedEffect(id) {
        if (key == null || played == id) {
            // Also when an entrance was cut short (its content went away): nothing stays half shown.
            cascade.settle()
            return@LaunchedEffect
        }
        played = id
        cascade.run(motion.value)
    }
    return cascade
}

/** Block [index] of [cascade]'s list: fades in and rises as its turn comes. */
fun androidx.compose.ui.Modifier.cascade(cascade: Cascade, index: Int): androidx.compose.ui.Modifier =
    this.then(
        androidx.compose.ui.Modifier.graphicsLayer {
            val s = cascade.shown(index)
            alpha = s
            translationY = if (cascade.rise) (1f - s) * cascade.by.rise.toPx() else 0f
        },
    )
