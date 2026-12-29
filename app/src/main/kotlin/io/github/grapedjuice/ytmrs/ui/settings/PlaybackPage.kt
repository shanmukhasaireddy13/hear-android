package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.SettingsPage

/** Settings › Playback. */
internal val playbackSection = SettingsSection(
    page = SettingsPage.Playback,
    group = R.string.grp_sound,
    icon = Icons.CirclePlay,
    title = R.string.set_playback,
    detail = { stringResource(R.string.set_playback_detail) },
    words = "sound skip silence fade pause autoplay queue pick up other devices resume open stop music closed swipe away recent apps shuffle unplayed album smart notification lock screen buttons like repeat radio close played songs cache space data clear non-music parts sponsorblock talking intro headphones bluetooth car unplugged plugged in between songs gapless pause crossfade when skipping fade length style linear smooth",
) { PlaybackPage(it) }

@Composable
private fun PlaybackPage(model: AppModel) {
    val prefs = model.services.playbackPrefs
    val ui = LocalUi.current
    val silence by prefs.skipSilence.collectAsState()
    val autoplay by ui.player.autoplay.collectAsState()
    val fade by prefs.fadeWhenPausing.collectAsState()
    val pickUp by prefs.pickUpQueue.collectAsState()
    val resume by prefs.resumeOnOpen.collectAsState()
    val backgroundPlay by prefs.backgroundPlay.collectAsState()
    val stopOnClose by prefs.stopWhenClosed.collectAsState()
    val skipOnDislike by prefs.skipOnDislike.collectAsState()
    val unplayed by prefs.shuffleUnplayedAlbums.collectAsState()
    val smart by prefs.smartShuffle.collectAsState()
    Column {
        Group(stringResource(R.string.grp_sound)) {
            Toggle(stringResource(R.string.skip_silence), stringResource(R.string.skip_silence_detail), silence) { prefs.setSkipSilence(it) }
            Divider()
            Toggle(stringResource(R.string.fade_when_pausing), stringResource(R.string.fade_when_pausing_detail), fade) { prefs.setFadeWhenPausing(it) }
        }
        BetweenSongsGroup(model)
        MusicOnlyGroup(model)
        UnplugGroup(model)
        Group(stringResource(R.string.grp_queue)) {
            Toggle(stringResource(R.string.autoplay), stringResource(R.string.autoplay_note), autoplay) { ui.player.setAutoplay(it) }
            Divider()
            Toggle(stringResource(R.string.pick_up_queue), stringResource(R.string.pick_up_queue_detail), pickUp) { prefs.setPickUpQueue(it) }
            Divider()
            Toggle(stringResource(R.string.resume_on_open), stringResource(R.string.resume_on_open_detail), resume) { prefs.setResumeOnOpen(it) }
            Divider()
            Toggle(stringResource(R.string.background_play), stringResource(R.string.background_play_detail), backgroundPlay) { prefs.setBackgroundPlay(it) }
            Divider()
            Toggle(stringResource(R.string.stop_when_closed), stringResource(R.string.stop_when_closed_detail), stopOnClose) { prefs.setStopWhenClosed(it) }
            Divider()
            Toggle(stringResource(R.string.skip_on_dislike), stringResource(R.string.skip_on_dislike_detail), skipOnDislike) { prefs.setSkipOnDislike(it) }
            Divider()
            Toggle(stringResource(R.string.shuffle_unplayed_albums), stringResource(R.string.shuffle_unplayed_albums_detail), unplayed) { prefs.setShuffleUnplayedAlbums(it) }
            Divider()
            Toggle(stringResource(R.string.smart_shuffle), stringResource(R.string.smart_shuffle_detail), smart) { prefs.setSmartShuffle(it) }
        }
        NotificationGroup(model)
        PlayedSongsGroup(model)
    }
}
