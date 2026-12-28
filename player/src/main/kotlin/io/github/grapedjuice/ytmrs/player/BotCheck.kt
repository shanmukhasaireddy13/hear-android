package io.github.grapedjuice.ytmrs.player

/**
 * What playback does when YouTube takes the phone for a bot. Signed out, it would turn down every song after this one
 * as well, so going on would only run through the queue: it goes on to a song that plays without YouTube, and else
 * stays where it is. An account is asked for each song by itself, so with one the next may play.
 */
internal object BotCheck {
    /** Whether the next song is tried: it is [onPhone], or it may be had from a [source] that is on, may be used here and answers. In a [jam] everyone hears YouTube's, so a source is no help there. */
    fun goesOn(signedIn: Boolean, onPhone: Boolean, source: Boolean, jam: Boolean): Boolean = signedIn || onPhone || (source && !jam)
}
