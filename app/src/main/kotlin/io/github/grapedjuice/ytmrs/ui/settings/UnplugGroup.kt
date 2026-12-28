package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel

/** Settings › Playback: what the music does when headphones come and go. */
@Composable
internal fun UnplugGroup(model: AppModel) {
    val prefs = model.services.playingPrefs
    val pause by prefs.pauseUnplugged.collectAsState()
    val resume by prefs.resumePlugged.collectAsState()
    Group(stringResource(R.string.grp_unplug)) {
        Toggle(stringResource(R.string.pause_unplugged), stringResource(R.string.pause_unplugged_detail), pause) { prefs.setPauseUnplugged(it) }
        Divider()
        Toggle(stringResource(R.string.resume_plugged), stringResource(R.string.resume_plugged_detail), resume) { prefs.setResumePlugged(it) }
    }
}
