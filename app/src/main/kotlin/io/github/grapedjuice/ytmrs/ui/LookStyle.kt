package io.github.grapedjuice.ytmrs.ui

import androidx.annotation.StringRes
import io.github.grapedjuice.ytmrs.R

/**
 * The three looks the app has, picked in Settings › Theme. What is drawn asks for the one in use
 * with `LocalSpec.current.style`; [id] is what is saved.
 */
enum class LookStyle(val id: String, @param:StringRes val title: Int, @param:StringRes val detail: Int) {
    /** The app's own: pure black, with the playing cover's colors. */
    Aeri("aeri", R.string.look_aeri, R.string.look_aeri_detail),

    /** Material 3 in the wallpaper's colors. */
    Material("material", R.string.look_material, R.string.look_material_detail),

    /** The app's own layout, with bars, sheets and buttons of clear glass over the cover's colors. */
    Glass("glass", R.string.look_glass, R.string.look_glass_detail);

    companion object {
        /** The one saved as [id]; [Aeri] for any other. */
        fun of(id: String?): LookStyle = entries.firstOrNull { it.id == id } ?: Aeri
    }
}
