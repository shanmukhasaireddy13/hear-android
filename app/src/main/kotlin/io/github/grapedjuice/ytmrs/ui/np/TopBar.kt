package io.github.grapedjuice.ytmrs.ui.np

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.QueueView
import io.github.grapedjuice.ytmrs.player.Sleep
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.playerGlass
import io.github.grapedjuice.ytmrs.ui.minTouchTarget
import io.github.grapedjuice.ytmrs.ui.openPlayOn
import io.github.grapedjuice.ytmrs.ui.tight

@Composable
internal fun TopBar(state: PlayerState, ui: Ui, queue: QueueView) {
    val source by ui.player.source.collectAsState()
    val jam by ui.player.jam.state.collectAsState()
    // Circles of glass can be seen, so they line up with the cover; plain icons do with less room around them.
    val side = if (isGlass()) 24.dp else 6.dp
    Row(Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = side), verticalAlignment = Alignment.CenterVertically) {
        PlayerIcon(Icons.ChevronDown, stringResource(R.string.close_now_playing), 44.dp, 24.dp) { ui.closeNowPlaying() }
        val computer = state.computer
        if (computer != null) Column(
            // The player shown is a computer's: says whose, and opens "Play on".
            Modifier.weight(1f).clip(Ytm.corners.thumb(8)).clickable { ui.openPlayOn() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(R.string.playing_on).uppercase(LocalConfiguration.current.locales[0]), color = PDim,
                letterSpacing = 0.09.em, maxLines = 1, style = tight(10.5.sp, FontWeight.SemiBold),
            )
            Text(
                if (computer.connected) computer.name else stringResource(R.string.link_reconnecting, computer.name),
                color = if (computer.connected) PText else PDim, style = tight(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } else if (jam.active) Column(
            // In a jam: says so (a guest follows the host), and opens the Jam sheet.
            Modifier.weight(1f).clip(Ytm.corners.thumb(8)).clickable { ui.openJam() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(R.string.jam_in_a_jam).uppercase(LocalConfiguration.current.locales[0]), color = PDim,
                letterSpacing = 0.09.em, maxLines = 1, style = tight(10.5.sp, FontWeight.SemiBold),
            )
            Text(
                if (jam.guest) stringResource(R.string.jam_follow_host) else stringResource(R.string.jam_listening_count, jam.members.size),
                color = PText, style = tight(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        } else Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            val s = source
            val label = when (s?.kind) {
                SourceKind.Playlist -> R.string.playing_from_playlist
                SourceKind.Album -> R.string.playing_from_album
                SourceKind.Radio -> R.string.playing_from_radio
                SourceKind.Artist -> R.string.playing_from_artist
                SourceKind.Songs -> R.string.playing_from
                null -> R.string.now_playing
            }
            Text(
                stringResource(label).uppercase(LocalConfiguration.current.locales[0]), color = PDim, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.09.em, maxLines = 1, style = tight(10.5.sp, FontWeight.SemiBold),
            )
            if (s != null && state.mediaId != null) {
                // The album, playlist or artist it plays from opens its page.
                val route = s.browseId?.let { id ->
                    when (s.kind) {
                        SourceKind.Album -> Route.Album(id, s.name)
                        SourceKind.Playlist -> Route.Playlist(id, s.name)
                        SourceKind.Artist -> Route.Artist(id, s.name)
                        else -> null
                    }
                }
                // Taps land in a 48 box around the name; the press shows on the name only.
                val press = remember { MutableInteractionSource() }
                Text(
                    s.name, color = PText, style = tight(14.sp, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .then(if (route != null) Modifier.minTouchTarget().clickable(press, indication = null) { ui.go(route) }.wrapContentSize() else Modifier)
                        .clip(Ytm.corners.thumb(8)).indication(press, LocalIndication.current)
                        .padding(horizontal = 4.dp),
                )
            }
        }
        val current = queue.current
        val sleep by ui.player.sleep.collectAsState()
        val ownSound by YtmServices.get(LocalContext.current).soundMemory.own.collectAsState()
        val on = running(sleep != Sleep.Off, jam.active, ownSound, empty = current == null, away = computer != null).map { stringResource(it.words) }
        PlayerIcon(Icons.MoreH, stringResource(R.string.more_options), 44.dp, 24.dp, enabled = current != null, dot = on.joinToString(", ").ifEmpty { null }) {
            current?.let { ui.openMenu(it.item.toTrack(), player = true) }
        }
    }
}

/** A round icon button in Now Playing's white. A [dot] on it says something is on (in words, for screen readers). */
@Composable
private fun PlayerIcon(
    icon: ImageVector,
    description: String,
    size: Dp,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    tint: Color = PText,
    enabled: Boolean = true,
    dot: String? = null,
    onClick: () -> Unit,
) {
    // Drawn [size] wide; taps land in a 48 box around it, and the press shows on the drawn circle.
    val press = remember { MutableInteractionSource() }
    Box(
        modifier.size(size).minTouchTarget()
            .clickable(press, indication = null, enabled = enabled, onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                if (dot != null) stateDescription = dot
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(size).then(if (isGlass()) Modifier.playerGlass(CircleShape, press) else Modifier.clip(CircleShape).indication(press, LocalIndication.current)),
            contentAlignment = Alignment.Center,
        ) {
            Box {
                Icon(icon, contentDescription = null, tint = if (enabled) tint else tint.copy(alpha = 0.4f), modifier = Modifier.size(iconSize))
                // Up and out from the icon, so that it is a badge also where the accent is as white as the icon.
                if (dot != null) Box(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-3).dp).size(7.dp).clip(CircleShape).background(Ytm.accentText))
            }
        }
    }
}
