package io.github.grapedjuice.ytmrs.player

import android.media.AudioDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OutputsTest {
    private val bass = EqSound(true, listOf(6f, 5f) + List(8) { 0f })
    private val treble = EqSound(true, List(8) { 0f } + listOf(5f, 6f))
    private val vocal = EqSound(true, List(10) { if (it in 4..6) 3f else 0f })
    private val buds = Output.bluetooth("Buds")

    @Test
    fun eachBluetoothDeviceIsItsOwnAndEveryWireTheSame() {
        assertEquals(Output.Speaker, Output.of(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "Phone"))
        for (t in listOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)) {
            assertEquals(Output.Wired, Output.of(t, "Anything"))
        }
        assertEquals(buds, Output.of(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, " Buds "))
        assertEquals(buds, Output.of(AudioDeviceInfo.TYPE_BLE_HEADSET, "Buds"))
        assertEquals(Output("bt:Car", "Car"), Output.of(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Car"))
        // The link for calls, the earpiece, and a device without a name are none.
        assertNull(Output.of(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, "Buds"))
        assertNull(Output.of(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, "Phone"))
        assertNull(Output.of(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, " "))
    }

    @Test
    fun musicGoesToBluetoothBeforeAWireBeforeTheSpeaker() {
        assertEquals(buds, Output.likely(listOf(Output.Speaker, Output.Wired, buds)))
        assertEquals(Output.Wired, Output.likely(listOf(Output.Speaker, Output.Wired)))
        assertEquals(Output.Speaker, Output.likely(listOf(Output.Speaker)))
        assertNull(Output.likely(emptyList()))
    }

    @Test
    fun anOutputsEqualizerComesAndGoesWithIt() {
        val l = SoundLayers()
        l.at(Output.Speaker)
        l.change(SoundSet(bass))
        l.at(buds)
        assertEquals(bass, l.live.eq, "nothing is kept for it: the usual one")
        l.keepForOutput()
        l.change(SoundSet(treble, TempoSound(speed = 1.2f)))
        assertEquals(bass, l.usual.eq, "the change was for the headphones")
        assertEquals(1.2f, l.usual.tempo.speed, "the speed is everywhere the same")
        l.at(Output.Speaker)
        assertEquals(SoundSet(bass, TempoSound(speed = 1.2f)), l.live)
        l.at(buds)
        assertEquals(treble, l.live.eq)
        // Somewhere that is not told apart: the usual one.
        l.at(null)
        assertEquals(bass, l.live.eq)
    }

    @Test
    fun aSongsOwnEqualizerGoesBeforeTheOutputs() {
        val l = SoundLayers()
        l.outputs = listOf(OutputEq(buds, treble))
        l.at(buds)
        l.play("a")
        l.change(SoundSet(vocal))
        l.remember("Song a", "Someone", tempoInUse = true)
        assertEquals(vocal, l.live.eq)
        assertEquals(treble, l.outputs.single().eq, "what it was changed to was for the song")
        l.at(Output.Speaker)
        assertEquals(vocal, l.live.eq)
        l.play("b")
        assertEquals(EqSound(), l.live.eq)
        l.at(buds)
        assertEquals(treble, l.live.eq)
    }

    /** The headphones come out during a song that is then remembered: the speaker's own equalizer is not touched. */
    @Test
    fun rememberingASongAfterTheOutputChangedPutsTheRightOneBack() {
        val l = SoundLayers()
        l.outputs = listOf(OutputEq(buds, treble), OutputEq(Output.Speaker, bass))
        l.at(buds)
        l.play("a")
        l.at(Output.Speaker)
        l.change(l.live.copy(eq = vocal))
        l.remember("Song a", "Someone", tempoInUse = true)
        assertEquals(listOf(treble, bass), l.outputs.map { it.eq })
        l.play("b")
        assertEquals(bass, l.live.eq)
    }

    @Test
    fun aForgottenOutputGoesBackToTheUsualOneAndCanBePutBack() {
        val l = SoundLayers()
        l.change(SoundSet(bass))
        l.outputs = listOf(OutputEq(Output.Speaker, vocal), OutputEq(buds, treble))
        val before = l.outputs
        l.at(buds)
        val gone = l.forgetOutput(buds.key)
        assertEquals(bass, l.live.eq)
        l.putBackOutput(gone!!)
        assertEquals(treble, l.live.eq)
        assertEquals(before.toSet(), l.outputs.toSet())
        assertNull(l.forgetOutput("bt:Nobody"))
    }

    @Test
    fun whatIsSavedReadsBack() {
        val list = listOf(OutputEq(Output.Speaker, bass), OutputEq(Output.bluetooth("Someone's \"Buds\""), treble))
        assertEquals(list, OutputEqs.decode(OutputEqs.encode(list)))
        assertEquals(emptyList(), OutputEqs.decode(null))
        assertEquals(emptyList(), OutputEqs.decode("not it"))
        assertEquals(listOf(Output.Speaker), OutputEqs.decode("""[{"key":"bt:X"}, 5, ${OutputEqs.encode(list.take(1)).drop(1)}""").map { it.output })
    }
}
