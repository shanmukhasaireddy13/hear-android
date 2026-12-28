package io.github.grapedjuice.ytmrs.ui.recognize

import android.content.Context
import io.github.grapedjuice.ytmrs.innertube.recognize.Phase
import io.github.grapedjuice.ytmrs.innertube.recognize.Recognizer
import io.github.grapedjuice.ytmrs.innertube.recognize.SAMPLE_RATE
import io.github.grapedjuice.ytmrs.innertube.recognize.Shazam
import io.github.grapedjuice.ytmrs.innertube.recognize.SoundMeter
import io.github.grapedjuice.ytmrs.innertube.recognize.Trouble
import io.github.grapedjuice.ytmrs.innertube.songHeard
import io.github.grapedjuice.ytmrs.player.JsonFile
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Recognizing the song around the phone: the listen under way, and the songs found before. The
 * sound itself is never kept, only what it turned out to be. Everything here is called on the
 * main thread.
 */
class RecognizeModel(context: Context, services: YtmServices, private val scope: CoroutineScope) {
    private val microphone = Microphone(context)
    private val shazam = Shazam(services.http)
    private val recognizer = Recognizer(
        identify = { shazam.identify(it) },
        find = { heard -> withContext(Dispatchers.IO) { services.api.songHeard(heard.title, heard.artist) } },
    )
    private var job: Job? = null

    private val _phase = MutableStateFlow<Phase>(Phase.Idle)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _bars = MutableStateFlow(FloatArray(SoundMeter.BARS))

    /** What the microphone hears right now, low to high, each 0 to 1. */
    val bars: StateFlow<FloatArray> = _bars.asStateFlow()

    /** Read and written only on [disk], one thing at a time. */
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val file = JsonFile { File(context.filesDir, "recognized.json") }
    private val _found = MutableStateFlow<List<Recognized>>(emptyList())

    /** The songs found before, the last one first. */
    val found: StateFlow<List<Recognized>> = _found.asStateFlow()

    /** Its sheet is up. */
    internal var shown = false

    init {
        scope.launch {
            val saved = withContext(disk) { RecognizedSongs.decode(file.read()) }
            if (_found.value.isEmpty()) _found.value = saved
        }
    }

    /** Listens from now on, past the first [skipMs] (the app's own song, on its way out). */
    fun start(skipMs: Int = 0) {
        job?.cancel()
        // Shazam asked to be left alone: no use in listening yet.
        if (shazam.restMs() > 0) {
            _phase.value = Phase.Failed(Trouble.Resting)
            return
        }
        _bars.value = FloatArray(SoundMeter.BARS)
        job = scope.launch {
            val end = recognizer.listen(microphone.sound(), SAMPLE_RATE / 1000 * skipMs, onPhase = { _phase.value = it }, onBars = ::show)
            _phase.value = end
            when (end) {
                is Phase.Found -> keep(RecognizedSongs.add(_found.value, Recognized(end.heard.title, end.heard.artist, end.track)))
                is Phase.Unsure -> keep(RecognizedSongs.add(_found.value, Recognized(end.heard.title, end.heard.artist)))
                else -> {}
            }
        }
    }

    /** Ends a listen under way: the microphone goes off, and nothing more is asked. A result stays. */
    fun stop() {
        if (job?.isActive != true) return
        job?.cancel()
        _phase.value = Phase.Idle
    }

    /** The sheet is gone: so is the listen, and what came of it. */
    fun close() {
        job?.cancel()
        _phase.value = Phase.Idle
    }

    /** Seconds until Shazam may be asked again; 0 when it may be now. */
    fun restSeconds(): Int = ((shazam.restMs() + 999) / 1000).toInt()

    fun forget(song: Recognized) = keep(_found.value - song)

    fun clear() = keep(emptyList())

    private fun keep(list: List<Recognized>) {
        _found.value = list
        scope.launch(disk) { file.write(RecognizedSongs.encode(list)) }
    }

    /** Up at once, down slowly: a bar that dropped with every beat would only flicker. */
    private fun show(heard: FloatArray) {
        val before = _bars.value
        _bars.value = FloatArray(heard.size) { maxOf(heard[it], before[it] - FALL) }
    }

    private companion object {
        /** How far a bar falls with each piece of sound, 25 of them a second. */
        const val FALL = 0.07f
    }
}
