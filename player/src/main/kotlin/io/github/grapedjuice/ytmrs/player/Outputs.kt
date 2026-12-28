package io.github.grapedjuice.ytmrs.player

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Where the music comes out, as the equalizer tells them apart: the phone's speaker, anything on
 * a wire, or one Bluetooth device ([name], its own). [key] is what its equalizer is kept by.
 */
data class Output(val key: String, val name: String? = null) {
    companion object {
        val Speaker = Output("speaker")
        val Wired = Output("wired")

        fun bluetooth(name: String) = Output("bt:$name", name)

        /** The output of an audio device of [type], or null for one that is none of these (a call's link, a TV). */
        @SuppressLint("InlinedApi")
        fun of(type: Int, name: String): Output? = when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> Speaker
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_LINE_ANALOG,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> Wired
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEARING_AID -> name.trim().takeIf { it.isNotEmpty() }?.let(::bluetooth)
            else -> null
        }

        /** The one of the connected [outputs] that music goes to, when the system does not say: Bluetooth before a wire before the speaker. */
        fun likely(outputs: List<Output>): Output? =
            outputs.firstOrNull { it != Speaker && it != Wired } ?: outputs.firstOrNull { it == Wired } ?: outputs.firstOrNull()
    }
}

/** An output with an equalizer of its own. */
data class OutputEq(val output: Output, val eq: EqSound)

/** The outputs with an equalizer of their own, as they are saved. */
internal object OutputEqs {
    fun encode(list: List<OutputEq>): String = JsonArray(
        list.map { o ->
            buildJsonObject {
                put("key", o.output.key)
                o.output.name?.let { put("name", it) }
                put("eq", o.eq.json())
            }
        },
    ).toString()

    /** One that does not read costs only itself. */
    fun decode(text: String?): List<OutputEq> {
        val v = text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
        return v.items.mapNotNull { e ->
            val key = e["key"].str?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            OutputEq(Output(key, e["name"].str), eqSoundOf(e["eq"]) ?: return@mapNotNull null)
        }.distinctBy { it.output.key }
    }
}

/**
 * Follows where the music comes out while somebody wants to know ([follow] to [unfollow]) and
 * says so with [onOutput]. Needs no permission. Main thread only.
 */
class OutputWatch(context: Context, private val onOutput: (Output?) -> Unit) {
    private val app = context.applicationContext
    private val audio = app.getSystemService(AudioManager::class.java)
    private val router = app.getSystemService(MediaRouter::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val music = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private var followers = 0
    private val again = Runnable { look() }

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = changed()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = changed()
    }

    /** Another output picked by hand while both stay connected. */
    private val routes = object : MediaRouter.SimpleCallback() {
        override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = changed()
        override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) = changed()
    }

    fun follow() {
        if (followers++ == 0) {
            audio?.registerAudioDeviceCallback(devices, main)
            router?.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, routes)
        }
        look()
    }

    fun unfollow() {
        if (--followers > 0) return
        followers = 0
        main.removeCallbacks(again)
        audio?.unregisterAudioDeviceCallback(devices)
        router?.removeCallback(routes)
    }

    /** Now, and once more when the sound has moved there. */
    private fun changed() {
        look()
        main.removeCallbacks(again)
        main.postDelayed(again, SETTLE_MS)
    }

    fun look() = onOutput(now())

    private fun now(): Output? {
        val audio = audio ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val there = audio.getAudioDevicesForAttributes(music)
            if (there.isNotEmpty()) return Output.likely(there.mapNotNull { it.output() })
        }
        return Output.likely(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).mapNotNull { it.output() })
    }

    private fun AudioDeviceInfo.output(): Output? = Output.of(type, productName?.toString().orEmpty())

    private companion object {
        const val SETTLE_MS = 1_000L
    }
}
