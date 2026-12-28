package io.github.grapedjuice.ytmrs.widget

/**
 * What a widget of a size shows: the strip (one row of cells) or the card (two and more), and
 * which buttons there is room for besides Play, and on the card whether the album's line fits. Both kinds can be resized into each other, so
 * the size decides and not the kind that was picked.
 */
internal data class WidgetLook(val card: Boolean, val like: Boolean, val next: Boolean, val album: Boolean = card) {
    companion object {
        /** The card needs this much height for a cover worth looking at over its buttons. */
        const val CARD_HEIGHT = 116

        /** What of the card's height its edges and buttons take, and the gap under the title. */
        private const val CARD_REST = 80

        /** The title, and the artist's or album's line, at the phone's standard font size. */
        private const val TITLE = 16
        private const val LINE = 14

        /** Four buttons of 48 side by side, and the card's edges. */
        const val LIKE_WIDTH = 212

        /** The strip's cover, Play and Next, with a title still worth reading between them. */
        const val NEXT_WIDTH = 220

        /** The look for a widget [width] by [height] dp with text [font] times its size; a height or width of 0 is one the launcher did not say. */
        fun of(width: Int, height: Int, cardByDefault: Boolean, font: Float = 1f): WidgetLook {
            val card = if (height <= 0) cardByDefault else height >= CARD_HEIGHT && height >= CARD_REST + (TITLE + LINE) * font
            return WidgetLook(
                card = card,
                like = card && (width <= 0 || width >= LIKE_WIDTH),
                next = card || width <= 0 || width >= NEXT_WIDTH,
                album = card && (height <= 0 || height >= CARD_REST + (TITLE + 2 * LINE) * font),
            )
        }
    }
}
