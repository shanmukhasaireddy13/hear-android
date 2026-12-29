/*
 * Copyright (C) 2026 InterTune
 *
 * SPDX-License-Identifier: GPL-3.0
 *
 * From InterTune (https://github.com/ItzSkyeYT/InterTune), changed for Aeri in December 2026.
 */

package io.github.grapedjuice.ytmrs.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.ui.glass.isGlass
import io.github.grapedjuice.ytmrs.ui.material.materialTonal
import io.github.grapedjuice.ytmrs.ui.np.PText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** The lines picked on the Lyrics screen to copy or share; while there are any, a tap picks instead of playing. */
class Picking {
    var lines by mutableStateOf<List<Int>>(emptyList())
    val on: Boolean get() = lines.isNotEmpty()

    /** Picks line [i], or puts it back. [texts] is what each line says: one that says nothing isn't picked. [onFull] when there is no room for one more. */
    fun toggle(i: Int, texts: List<String>, onFull: () -> Unit) {
        when (val p = LyricsShare.toggle(lines, i, texts)) {
            is LyricsShare.Pick.Picked -> lines = p.lines
            LyricsShare.Pick.Full -> onFull()
            LyricsShare.Pick.Empty -> {}
        }
    }

    fun clear() {
        lines = emptyList()
    }
}

/** Puts [text] on the clipboard. */
internal fun Ui.copyLyrics(text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData(string(R.string.lyrics), arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN), ClipData.Item(text)))
    // From Android 13 on, the system itself shows what was copied.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(string(R.string.lyrics_copied))
}

/** In place of the bar under the lyrics while lines are picked: how many, and what to do with them. */
@Composable
internal fun PickBar(ui: Ui, picking: Picking, track: Track, shown: List<String>, modifier: Modifier = Modifier) {
    BackHandler(onBack = picking::clear)
    // The colors on screen now, and the blurred cover where it is behind them: the picture keeps them while it is open, whatever plays next.
    val look = Ytm.theme.to
    val art = LocalCoverArt.current.player
    // In Material You it is a bar of its own, as the one for picked songs is.
    val material = LocalSpec.current.style == LookStyle.Material
    // A circle of glass is as large as the others, and its edge as far in as that of the last button.
    val glass = isGlass()
    val box = if (material) Modifier.padding(horizontal = 12.dp).clip(Ytm.corners.bar(24)).tokenBackground(Ytm.theme) { it.miniBg }.padding(start = 4.dp, end = 10.dp) else Modifier.padding(start = if (glass) 16.dp else 10.dp, end = 16.dp)
    Row(modifier.fillMaxWidth().then(box).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
        val cancel = stringResource(R.string.lyrics_pick_cancel)
        if (material) IconButton(Icons.Close, cancel, picking::clear, iconSize = 22.dp) else LyricsIcon(Icons.Close, cancel, if (glass) 40.dp else 44.dp) { picking.clear() }
        Spacer(Modifier.width(4.dp))
        Text(
            stringResource(R.string.lyrics_picked, picking.lines.size, LyricsShare.MOST_LINES), color = if (material) Ytm.text else PText, style = tight(14.5.sp, FontWeight.Bold),
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        PickButton(Icons.Copy, stringResource(R.string.lyrics_copy)) {
            ui.copyLyrics(LyricsShare.pickedLines(shown, picking.lines).joinToString("\n"))
            picking.clear()
        }
        Spacer(Modifier.width(8.dp))
        PickButton(Icons.Share, stringResource(R.string.share)) {
            val lines = LyricsShare.pickedLines(shown, picking.lines)
            val weight = LyricsLook.WEIGHTS[ui.lyrics.options.value.weight]
            ui.openSheet { LyricsCardSheet(ui, track, lines, look, art, weight, onShared = picking::clear) }
        }
    }
}

@Composable
private fun PickButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    if (LocalSpec.current.style == LookStyle.Material) {
        // Drawn 40 tall, taps land in 48; the press shows on the drawn button.
        val press = remember { MutableInteractionSource() }
        Box(Modifier.minTouchTarget().clickable(press, indication = null, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
            Row(Modifier.heightIn(min = 40.dp).materialTonal(Ytm.corners.button(20), press).padding(start = 12.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = Ytm.chipSelFg, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(label, color = Ytm.chipSelFg, style = tight(14.sp, FontWeight.Medium))
            }
        }
        return
    }
    Row(
        Modifier.heightIn(min = 48.dp).playerPill(onClick).padding(start = 14.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = PText, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = PText, style = tight(14.sp, FontWeight.Bold))
    }
}

/** The picture as it will be sent, seen before it goes, with Share under it. */
@Composable
private fun LyricsCardSheet(ui: Ui, track: Track, lines: List<String>, look: Tokens, art: BlurredCover?, weight: Int, onShared: () -> Unit) {
    val context = LocalContext.current
    val title = track.title
    val artists = track.artists.joinToString(", ") { it.name }
    val card by produceState<Bitmap?>(null, lines, track.id) {
        value = withContext(Dispatchers.Default) { LyricsCard.draw(context, lines, title, artists, LyricsCard.cover(context, track), look, art, weight) }
    }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.padding(bottom = sheetBottom())) {
        SheetTitle(stringResource(R.string.lyrics_share_picture))
        val tall = (LocalConfiguration.current.screenHeightDp * 0.52f).dp
        Box(Modifier.fillMaxWidth().height(tall).padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
            val picture = card
            if (picture == null) {
                BusyRing(Ytm.dim, 26.dp)
            } else {
                Image(
                    picture.asImageBitmap(), contentDescription = lines.joinToString("\n"), contentScale = ContentScale.Fit,
                    modifier = Modifier.heightIn(max = tall).clip(Ytm.corners.card(18)),
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            SheetButton(stringResource(R.string.cancel), filled = false, enabled = true) { ui.closeSheet() }
            SheetButton(stringResource(R.string.share), filled = true, enabled = card != null && !busy) {
                val picture = card ?: return@SheetButton
                busy = true
                ui.scope.launch {
                    val sent = try {
                        val file = withContext(Dispatchers.IO) {
                            ShareFiles.make(context, LyricsShare.fileName(title, "png")).also { f ->
                                f.outputStream().use { if (!picture.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("not saved") }
                            }
                        }
                        ShareFiles.send(context, file, "image/png", title)
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        false
                    } catch (_: ActivityNotFoundException) {
                        false
                    }
                    busy = false
                    if (sent) {
                        ui.closeSheet()
                        onShared()
                    } else {
                        ui.toast(ui.string(R.string.lyrics_share_failed))
                    }
                }
            }
        }
    }
}
