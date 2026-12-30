package io.github.grapedjuice.ytmrs.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.BackdropKind
import io.github.grapedjuice.ytmrs.ui.LocalLook
import io.github.grapedjuice.ytmrs.ui.LocalSpec
import io.github.grapedjuice.ytmrs.ui.LookBackground
import io.github.grapedjuice.ytmrs.ui.LookPrefs
import io.github.grapedjuice.ytmrs.ui.Rounding
import io.github.grapedjuice.ytmrs.ui.TextSize
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.canFlow

/** Settings › Theme: what goes on top of any look: corners, text size, the background and how covers show. */
@Composable
internal fun AppearanceGroups(model: AppModel) {
    val prefs = model.look
    val look = LocalLook.current
    Column {
        Group(stringResource(R.string.grp_shapes)) {
            Opt(stringResource(R.string.corner_size), stringResource(R.string.corner_size_detail)) {
                Segmented(
                    listOf(R.string.corners_square, R.string.corners_small, R.string.corners_standard, R.string.corners_round).map { stringResource(it) },
                    look.rounding.ordinal,
                ) { prefs.setRounding(Rounding.entries[it]) }
            }
            Divider()
            Opt(stringResource(R.string.text_size), stringResource(R.string.text_size_detail)) {
                Segmented(listOf(R.string.text_small, R.string.text_standard, R.string.text_large).map { stringResource(it) }, look.text.ordinal) {
                    prefs.setText(TextSize.entries[it])
                }
            }
        }
        Group(stringResource(R.string.grp_background)) {
            for (b in LookBackground.entries) {
                Radio(stringResource(b.title()), if (b == LookBackground.Theme) stringResource(b.detail(), stringResource(look.style.title)) else stringResource(b.detail()), look.background == b, enabled = true) {
                    prefs.setBackground(b)
                }
            }
            Divider()
            // What there is to move: the blurred cover, unless the look keeps it still.
            val spec = LocalSpec.current
            val flows = (spec.pages == BackdropKind.Cover && spec.pagesCover.warp > 0f) || (spec.player == BackdropKind.Cover && spec.playerCover.warp > 0f)
            val moves = flows && canFlow
            val detail = if (moves) R.string.theme_motion_detail else if (flows) R.string.theme_motion_old else R.string.theme_motion_none
            Toggle(stringResource(R.string.theme_motion), stringResource(detail), look.moves && moves, enabled = moves) { prefs.setMoves(it) }
        }
        CoversGroup(prefs)
    }
}

/** How covers show: dimmed, hidden or moving. */
@Composable
internal fun CoversGroup(prefs: LookPrefs) {
    val look = LocalLook.current
    Group(stringResource(R.string.grp_covers)) {
        // On a light page a bright cover is what dark text needs.
        val light = Ytm.light
        Toggle(stringResource(R.string.dim_bright), stringResource(if (light) R.string.dim_bright_light else R.string.dim_bright_detail), look.dimBright && !light, enabled = !light) { prefs.setDimBright(it) }
        Divider()
        Toggle(stringResource(R.string.hide_covers), stringResource(R.string.hide_covers_detail), look.hideCovers) { prefs.setHideCovers(it) }
        Divider()
        val shown = !look.hideCovers
        val moving = look.animatedCovers && shown
        Toggle(stringResource(R.string.animated_covers), stringResource(if (shown) R.string.animated_covers_detail else R.string.animated_covers_hidden), moving, enabled = shown) { prefs.setAnimatedCovers(it) }
        if (moving) {
            Divider()
            Toggle(stringResource(R.string.clips_on_wifi), stringResource(R.string.clips_on_wifi_detail), look.clipsOnWifi) { prefs.setClipsOnWifi(it) }
        }
    }
}

private fun LookBackground.title(): Int = when (this) {
    LookBackground.Theme -> R.string.background_theme
    LookBackground.Fade -> R.string.background_fade
    LookBackground.Cover -> R.string.background_cover
    LookBackground.Plain -> R.string.background_plain
    LookBackground.Drifting -> R.string.background_lights
}

private fun LookBackground.detail(): Int = when (this) {
    LookBackground.Theme -> R.string.background_theme_detail
    LookBackground.Fade -> R.string.background_fade_detail
    LookBackground.Cover -> R.string.background_cover_detail
    LookBackground.Plain -> R.string.background_plain_detail
    LookBackground.Drifting -> R.string.background_lights_detail
}
