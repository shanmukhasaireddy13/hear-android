package io.github.grapedjuice.ytmrs.ui

/** Settings > Filters and language > Copy as YouTube links: what a shared link points at. Pure, so it is tested. */
object ShareLinks {
    private const val MUSIC = "https://music.youtube.com/"
    private const val PLAIN = "https://www.youtube.com/"

    /**
     * [url] (a music.youtube.com link) as it is shared: with [plain] on, songs, playlists and
     * artists point at youtube.com. An album page has no youtube.com twin (its playlist link
     * is shared when it is known, which is already one), so it stays.
     */
    fun apply(url: String, plain: Boolean): String =
        if (plain && url.startsWith(MUSIC) && !url.startsWith(MUSIC + "browse/")) PLAIN + url.removePrefix(MUSIC) else url
}
