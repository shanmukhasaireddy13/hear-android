package io.github.grapedjuice.ytmrs.player

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The headphones the equalizer was last set for, who measured them, and the bands it was set to. */
data class HeadphonePick(val name: String, val by: String, val gains: List<Float>) {
    internal fun encode(): String = listOf(name, by, gains.joinToString(",")).joinToString("\t")

    internal companion object {
        fun decode(text: String?): HeadphonePick? {
            val parts = text?.split('\t')?.takeIf { it.size == 3 } ?: return null
            return HeadphonePick(parts[0], parts[1], EqMath.parseGains(parts[2]) ?: return null)
        }
    }
}

/**
 * The effects' settings, besides the equalizer's and the speed's ([PlaybackPrefs]): the reverb,
 * and what is done with the two sides. Read from disk once, off the main thread; until then
 * everything is off.
 */
class SoundPrefs(context: Context, eq: EqParams) {
    private val app = context.applicationContext
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + disk)
    private val prefs by lazy { app.getSharedPreferences("sound", Context.MODE_PRIVATE) }

    /** What the players' sound chains read. */
    val params = SoundParams(eq)

    private val _reverb = MutableStateFlow(0)

    /** The reverb, 0 to 100 (not saved: off each time the app starts, like the speed). Part of "Speed and effects": heard while that is on. */
    val reverb: StateFlow<Int> = _reverb.asStateFlow()
    private val _room = MutableStateFlow(RoomSize.Room)

    /** The room the reverb sounds like (saved). */
    val room: StateFlow<RoomSize> = _room.asStateFlow()
    private val _crossfeed = MutableStateFlow(Crossfeed.Off)
    val crossfeed: StateFlow<Crossfeed> = _crossfeed.asStateFlow()
    private val _mono = MutableStateFlow(false)
    val mono: StateFlow<Boolean> = _mono.asStateFlow()
    private val _balance = MutableStateFlow(0)

    /** -100 (all left) to 100 (all right). */
    val balance: StateFlow<Int> = _balance.asStateFlow()
    private val _night = MutableStateFlow(false)

    /** Night: the loud parts turned down, and less bass. */
    val night: StateFlow<Boolean> = _night.asStateFlow()
    private val _sleepFade = MutableStateFlow(true)

    /** The sleep timer turns the music down slowly before it pauses. */
    val sleepFade: StateFlow<Boolean> = _sleepFade.asStateFlow()
    private val _sleepFinish = MutableStateFlow(false)

    /** When the sleep timer's minutes run out, the song goes on to its end. */
    val sleepFinish: StateFlow<Boolean> = _sleepFinish.asStateFlow()
    private val _headphones = MutableStateFlow<HeadphonePick?>(null)

    /** The headphones last picked for the equalizer; its bands may have moved since. */
    val headphones: StateFlow<HeadphonePick?> = _headphones.asStateFlow()

    private val _presets = MutableStateFlow<List<EqPreset>>(emptyList())

    /** Equalizer presets of one's own. */
    val presets: StateFlow<List<EqPreset>> = _presets.asStateFlow()

    /** The outputs with an equalizer of their own as they were saved, for [SoundMemory], which looks after them. */
    internal var outputs: List<OutputEq> = emptyList()
        private set

    /** Completes once the saved settings are read. Above the block that reads them, which can be done before the constructor is. */
    internal val loaded = CompletableDeferred<Unit>()

    init {
        scope.launch {
            _room.value = RoomSize.fromKey(prefs.getString(ROOM, null))
            _crossfeed.value = Crossfeed.fromKey(prefs.getString(CROSSFEED, null))
            _mono.value = prefs.getBoolean(MONO, false)
            _balance.value = prefs.getInt(BALANCE, 0).coerceIn(-100, 100)
            _night.value = prefs.getBoolean(NIGHT, false)
            params.night.on = _night.value
            _sleepFade.value = prefs.getBoolean(SLEEP_FADE, true)
            _sleepFinish.value = prefs.getBoolean(SLEEP_FINISH, false)
            _headphones.value = HeadphonePick.decode(prefs.getString(HEADPHONES, null))
            _presets.value = EqPresets.decode(prefs.getString(PRESETS, null))
            outputs = OutputEqs.decode(prefs.getString(OUTPUTS, null))
            applyStereo()
            loaded.complete(Unit)
        }
    }

    /** Whether the room is saved as it is changed: not while a sound other than the usual one is in ([SoundMemory]). */
    internal var saving = true

    /** Puts another sound's reverb in: heard and shown, not saved. */
    internal fun put(tempo: TempoSound) {
        _reverb.value = tempo.reverb
        _room.value = tempo.room
    }

    /** Saves the usual room, whatever is in. */
    internal fun saveUsual(room: RoomSize) {
        scope.launch { prefs.edit { putString(ROOM, room.key) } }
    }

    private fun applyStereo() = params.stereo.set(_crossfeed.value, _mono.value, _balance.value)

    fun setReverb(amount: Int) {
        _reverb.value = amount.coerceIn(0, 100)
    }

    fun setRoom(room: RoomSize) {
        _room.value = room
        if (saving) scope.launch { prefs.edit { putString(ROOM, room.key) } }
    }

    fun setCrossfeed(crossfeed: Crossfeed) {
        _crossfeed.value = crossfeed
        applyStereo()
        scope.launch { prefs.edit { putString(CROSSFEED, crossfeed.key) } }
    }

    fun setMono(on: Boolean) {
        _mono.value = on
        applyStereo()
        scope.launch { prefs.edit { putBoolean(MONO, on) } }
    }

    fun setBalance(balance: Int) {
        _balance.value = balance.coerceIn(-100, 100)
        applyStereo()
        scope.launch { prefs.edit { putInt(BALANCE, _balance.value) } }
    }

    fun setNight(on: Boolean) {
        _night.value = on
        params.night.on = on
        scope.launch { prefs.edit { putBoolean(NIGHT, on) } }
    }

    fun setSleepFade(on: Boolean) {
        _sleepFade.value = on
        scope.launch { prefs.edit { putBoolean(SLEEP_FADE, on) } }
    }

    fun setSleepFinish(on: Boolean) {
        _sleepFinish.value = on
        scope.launch { prefs.edit { putBoolean(SLEEP_FINISH, on) } }
    }

    fun setHeadphones(pick: HeadphonePick) {
        _headphones.value = pick
        scope.launch { prefs.edit { putString(HEADPHONES, pick.encode()) } }
    }

    fun setPresets(list: List<EqPreset>) {
        _presets.value = list
        scope.launch { prefs.edit { putString(PRESETS, EqPresets.encode(list)) } }
    }

    internal fun saveOutputs(list: List<OutputEq>) {
        scope.launch { prefs.edit { putString(OUTPUTS, OutputEqs.encode(list)) } }
    }

    private companion object {
        const val ROOM = "reverb_room"
        const val CROSSFEED = "crossfeed"
        const val MONO = "mono"
        const val BALANCE = "balance"
        const val NIGHT = "night"
        const val SLEEP_FADE = "sleep_fade"
        const val SLEEP_FINISH = "sleep_finish"
        const val HEADPHONES = "headphones"
        const val PRESETS = "eq_presets"
        const val OUTPUTS = "eq_outputs"
    }
}
