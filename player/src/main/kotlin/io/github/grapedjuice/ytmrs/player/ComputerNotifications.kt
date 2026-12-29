package io.github.grapedjuice.ytmrs.player

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * Makes the notifications as [inner] does, except for a card once its cover has loaded, where
 * the service has its [own] say about the foreground: Media3 would put it up by its own idea of
 * that, which lets go of a paused computer. [redraw] has the service put it up instead.
 */
@OptIn(UnstableApi::class)
internal class ComputerNotifications(
    private val inner: MediaNotification.Provider,
    private val own: (MediaSession) -> Boolean,
    private val redraw: () -> Unit,
) : MediaNotification.Provider {
    override fun createNotification(
        mediaSession: MediaSession,
        mediaButtonPreferences: ImmutableList<CommandButton>,
        actionFactory: MediaNotification.ActionFactory,
        onNotificationChangedCallback: MediaNotification.Provider.Callback,
    ): MediaNotification = inner.createNotification(
        mediaSession,
        mediaButtonPreferences,
        actionFactory,
        if (own(mediaSession)) MediaNotification.Provider.Callback { redraw() } else onNotificationChangedCallback,
    )

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle): Boolean = inner.handleCustomCommand(session, action, extras)

    override fun getNotificationChannelInfo(): MediaNotification.Provider.NotificationChannelInfo = inner.notificationChannelInfo
}
