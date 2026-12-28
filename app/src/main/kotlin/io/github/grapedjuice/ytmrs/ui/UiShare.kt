package io.github.grapedjuice.ytmrs.ui

import android.content.Intent
import androidx.core.net.toUri
import io.github.grapedjuice.ytmrs.innertube.Track

/** Copy as YouTube links is on. */
private fun Ui.plainLinks(): Boolean = io.github.grapedjuice.ytmrs.player.YtmServices.get(context).playbackPrefs.youtubeLinks.value

/** Shares a page's link (an album, a playlist, an artist). */
fun Ui.shareLink(title: String, url: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, ShareLinks.apply(url, plainLinks()))
        putExtra(Intent.EXTRA_TITLE, title)
    }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Shares [text] as it is (an equalizer preset). */
fun Ui.shareText(title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        putExtra(Intent.EXTRA_TITLE, title)
    }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

fun Ui.share(track: Track) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, ShareLinks.apply("https://music.youtube.com/watch?v=${track.id}".toUri().toString(), plainLinks()))
        putExtra(Intent.EXTRA_TITLE, track.title)
    }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
