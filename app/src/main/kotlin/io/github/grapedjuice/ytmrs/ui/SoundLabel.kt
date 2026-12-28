package io.github.grapedjuice.ytmrs.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.SoundOrigin
import io.github.grapedjuice.ytmrs.player.YtmServices

/** In the info of the song that plays: what its audio is ("FLAC · 24-bit · 96 kHz") and where it comes from. Nothing for any other song. */
@Composable
internal fun SoundLabel(track: Track) {
    val now by YtmServices.get(LocalContext.current).sound.collectAsState()
    val sound = now?.takeIf { it.videoId == track.id } ?: return
    val quality = listOfNotNull(
        sound.codec,
        sound.bitDepth?.let { stringResource(R.string.sound_bits, it) },
        sound.kbps?.let { stringResource(R.string.sound_kbps, it) },
        sound.khz?.let { stringResource(R.string.sound_khz, it) },
    ).joinToString(" · ")
    val origin = when (val o = sound.origin) {
        is SoundOrigin.YouTube -> stringResource(if (o.premium) R.string.sound_premium else R.string.sound_stream)
        SoundOrigin.Downloaded -> stringResource(R.string.sound_downloaded)
        is SoundOrigin.Source -> if (o.name.isBlank()) null else stringResource(R.string.sound_from, o.name)
    }
    if (quality.isEmpty() && origin == null) return
    InfoLabel(stringResource(R.string.sound_label))
    if (quality.isNotEmpty()) Text(quality, color = Ytm.text, fontSize = 14.5.sp)
    if (origin != null) Text(origin, color = Ytm.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 1.dp))
}
