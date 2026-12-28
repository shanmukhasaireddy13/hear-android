package io.github.grapedjuice.ytmrs.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.github.grapedjuice.ytmrs.player.DownloadStatus

/**
 * Whether the row of the song [id] is drawn dimmed: playback goes past it ([dimmed]), or there is
 * no network and the song isn't on the phone, neither downloaded nor kept whole from being
 * played. The song that is playing ([lit]) never is.
 */
@Composable
internal fun rowDimmed(id: String, lit: Boolean, dimmed: Boolean): Boolean {
    val offline = LocalUi.current.offline
    val online by offline.online.collectAsState()
    return rowDimmed(lit, dimmed, playable = online || lit || dimmed || onPhone(id))
}

internal fun rowDimmed(lit: Boolean, dimmed: Boolean, playable: Boolean): Boolean = !lit && (dimmed || !playable)

/** Whether the song [id] plays without a network. Only a change of this song's makes its row draw again. */
@Composable
private fun onPhone(id: String): Boolean {
    val offline = LocalUi.current.offline
    val downloads = offline.states.collectAsState()
    val played = offline.played.collectAsState()
    val here by remember(id) { derivedStateOf { id in played.value || downloads.value[id]?.status == DownloadStatus.Done } }
    return here
}
