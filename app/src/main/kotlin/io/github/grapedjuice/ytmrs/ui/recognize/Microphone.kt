/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.ui.recognize

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder.AudioSource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.innertube.recognize.EarsLost
import io.github.grapedjuice.ytmrs.innertube.recognize.SAMPLE_RATE
import io.github.grapedjuice.ytmrs.ui.activity
import io.github.grapedjuice.ytmrs.ui.openAppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Whether the app may use the microphone, and asking for it. */
internal class MicrophoneAccess(val allowed: Boolean, val ask: () -> Unit)

internal fun mayUseMicrophone(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/**
 * The microphone's permission: [MicrophoneAccess.ask] shows Android's window, or the app's page
 * in Android's settings once Android no longer shows one. Follows a change made there.
 */
@Composable
internal fun rememberMicrophoneAccess(): MicrophoneAccess {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(mayUseMicrophone(context)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Turned down for good, no window was shown: only Android's settings can change it now.
        if (!granted && activity(context)?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false) openAppSettings(context)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { allowed = mayUseMicrophone(context) }
    }
    return remember(allowed, launcher) { MicrophoneAccess(allowed) { launcher.launch(Manifest.permission.RECORD_AUDIO) } }
}

/** The phone's microphone, as the fingerprint needs it: [SAMPLE_RATE] samples a second, one channel. */
internal class Microphone(private val context: Context) {
    /**
     * What it hears, in pieces of 40 ms, for as long as someone listens: it is opened then and let
     * go right after. Nothing is written anywhere. Ends in [EarsLost] when it can't be used.
     */
    fun sound(): Flow<ShortArray> = flow {
        val mic = open() ?: throw EarsLost()
        try {
            try {
                mic.startRecording()
            } catch (e: IllegalStateException) {
                throw EarsLost(e)
            }
            while (true) {
                val piece = ShortArray(PIECE)
                val n = mic.read(piece, 0, piece.size)
                // An error, or it was taken away.
                if (n <= 0) throw EarsLost()
                emit(if (n == piece.size) piece else piece.copyOf(n))
            }
        } finally {
            runCatching { mic.stop() }
            mic.release()
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Opened at the fingerprint's own rate, which every phone can do. The sound as it comes where
     * the phone offers that: the usual one is cleaned up for voices, which takes away music.
     */
    @SuppressLint("MissingPermission")
    private fun open(): AudioRecord? {
        if (!mayUseMicrophone(context)) return null
        val least = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return null
        val raw = context.getSystemService(AudioManager::class.java)?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        for (source in listOfNotNull(AudioSource.UNPROCESSED.takeIf { raw }, AudioSource.MIC, AudioSource.DEFAULT)) {
            val mic = try {
                AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, least * 4)
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (mic.state == AudioRecord.STATE_INITIALIZED) return mic
            mic.release()
        }
        return null
    }

    private companion object {
        const val PIECE = SAMPLE_RATE / 25
    }
}
