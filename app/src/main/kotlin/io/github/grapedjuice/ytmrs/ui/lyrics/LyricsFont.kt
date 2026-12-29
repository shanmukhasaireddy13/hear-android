package io.github.grapedjuice.ytmrs.ui.lyrics

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.grapedjuice.ytmrs.R

/**
 * The type of the lyrics in every look: Inter, as the desktop has it, so that they are as heavy on one phone as on the next.
 * It has Latin, Greek and Cyrillic; every other letter comes from the phone's own fonts.
 * Its Bold is the SemiBold, so that the three weights to choose from differ.
 */
internal val LyricsFont by lazy {
    FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_semibold, FontWeight.Bold), Font(R.font.inter_extrabold, FontWeight.ExtraBold),
    )
}
