package io.github.grapedjuice.ytmrs.ui

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.LyricsActivity
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.LyricsSync
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.player.PlayerController
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.glass.GlassOver
import io.github.grapedjuice.ytmrs.ui.glass.glassSource
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.glass.rememberGlassLayer
import io.github.grapedjuice.ytmrs.ui.np.NowPlayingBackdrop
import io.github.grapedjuice.ytmrs.ui.np.PDim
import io.github.grapedjuice.ytmrs.ui.np.PText

/** Opens the lyrics in full screen, with the phone on its side. */
internal fun openLyricsSideways(context: Context) {
    val fade = ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out)
    context.startActivity(Intent(context, LyricsActivity::class.java), fade.toBundle())
}

/**
 * The lyrics with the phone on its side: the cover, the song's name and the player's buttons on
 * the left, the lines beside them. The buttons and the way out go after a while without a touch,
 * as on the Lyrics screen, and the cover and the names glide to the middle. [onClose] turns the phone upright again.
 */
@Composable
internal fun LyricsLandscape(model: AppModel, player: PlayerController, state: PlayerState, onClose: () -> Unit) {
    val ui = rememberUi(model, player)
    // The seek bar and the lookup of lyrics go by the Lyrics screen being up, and here it is.
    LaunchedEffect(ui) {
        ui.np.snapTo(1f)
        ui.lyr.snapTo(1f)
    }
    val queue by player.queue.collectAsState()
    val song = rememberSongLyrics(ui, queue)
    val options = song?.shown ?: LyricsOptions()
    val lyrics = song?.lyrics
    val sync = lyrics?.let { LyricsTiming.shownSync(it, options.wordSync) } ?: LyricsSync.None
    val clock = lyricsClock(state, state.isPlaying && sync != LyricsSync.None, ui.player::positionMs)
    val follow = remember(song?.track?.id, lyrics?.provider) { Follow() }
    KeepScreenOn(options.keepScreenOn)
    // The activity stays as the phone's settings change, and each change gives it white icons again: they are set anew after it.
    key(LocalConfiguration.current) { SystemBarIcons(Ytm.light) }
    var touches by remember { mutableIntStateOf(0) }
    HidingBars(ui.lyricsBars, stay = !options.hideControls || !state.isPlaying || sync == LyricsSync.None, touches = touches)
    CompositionLocalProvider(LocalUi provides ui) {
        Box(Modifier.fillMaxSize().tapsBringBack({ ui.lyricsBars.targetValue < 0.5f }) { touches++ }) {
            // What the buttons show in the look that has them of glass: the background alone.
            val under = rememberGlassLayer()
            NowPlayingBackdrop(Ytm.theme, moving = state.isPlaying, modifier = Modifier.glassSource(under))
            Row(
                // Clear of the camera, whichever side it is on now.
                Modifier.align(Alignment.Center).windowInsetsPadding(WindowInsets.displayCutout).widthIn(max = 1100.dp).fillMaxSize().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val side = Modifier.weight(1f).fillMaxHeight()
                GlassOver(under) {
                    CoverSide(ui, state, queue.current?.item?.toTrack(), side)
                    LyricsPane(
                        song, sync, options, clock, state.isPlaying, state.jumps, sheetOpen = false,
                        follow = follow, seekTo = player::seekTo, modifier = side, margin = 0.dp,
                    )
                }
            }
            Box(
                Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.displayCutout).padding(start = 12.dp, top = 10.dp)
                    .graphicsLayer { alpha = ui.lyricsBars.value },
            ) {
                // As large as the other circles of glass.
                GlassOver(under) { LyricsIcon(LyricsIcons.Shrink, stringResource(R.string.lyrics_upright), if (isGlass()) 40.dp else 44.dp, onClick = onClose) }
            }
            LookVeil(Ytm.theme)
        }
    }
}

/** The names and the buttons under the cover, with large text too. */
private val UNDER_COVER = 132.dp

/**
 * The cover as large as the height lets it be, with the song's names and the player's buttons under it.
 * While the buttons are hidden the cover and the names are in the middle without them: half the buttons'
 * height further down.
 */
@Composable
private fun CoverSide(ui: Ui, state: PlayerState, track: Track?, modifier: Modifier) {
    val motion = LocalMotion.current
    // Off as the buttons start to go and back as they start to come. With no movement it is one jump, made while they can't be seen.
    val alone by remember(ui, motion.still) { derivedStateOf { if (motion.still) ui.lyricsBars.value == 0f else ui.lyricsBars.targetValue < 0.5f } }
    // Springs that don't bounce, so one that is turned round half way keeps its speed: slow down, quick up.
    val down = animateFloatAsState(if (alone) 1f else 0f, motion.spring(if (alone) 50f else 220f, 1f, 0.002f), label = "coverDown")
    var buttons by remember { mutableIntStateOf(0) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val edge = if (maxHeight < 440.dp) 12.dp else 28.dp
        val side = minOf(maxWidth, maxHeight - UNDER_COVER - edge * 2).coerceAtLeast(80.dp)
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.graphicsLayer { translationY = buttons / 2f * down.value }, horizontalAlignment = Alignment.CenterHorizontally) {
                Cover(track?.thumbs.orEmpty(), side, Modifier.size(side), Ytm.corners.cover(10))
                Spacer(Modifier.height(12.dp))
                Text(state.title.orEmpty(), color = PText, style = tight(16.sp, FontWeight.ExtraBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(state.artist.orEmpty(), color = PDim, style = tight(13.sp, FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.onSizeChanged { buttons = it.height }.graphicsLayer { alpha = ui.lyricsBars.value }) { LyricsBottomBar(ui, state) }
        }
    }
}
