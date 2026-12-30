package com.lastwave.app.widget.sd

import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import com.lastwave.app.playback.ACTION_LIKE
import com.lastwave.app.widget.ActiveMediaSessionHolder
import com.lastwave.app.widget.WidgetSnapshot
import com.lastwave.app.widget.WidgetUpdater

/**
 * Access to SoundDrop's OWN player only. The SoundDrop widgets never read or control another
 * app's media session, so they cannot be driven by Spotify, YouTube and the like.
 */
internal object SdOwnPlayer {
    private var cachedToken: MediaSession.Token? = null
    private var cachedController: MediaController? = null

    /** The controller for SoundDrop's own session, or null when the player service is not running. */
    @Synchronized
    fun controller(context: Context): MediaController? {
        val token = ActiveMediaSessionHolder.ownToken ?: return null
        cachedController?.let { if (token == cachedToken) return it }
        val created = runCatching { MediaController(context.applicationContext ?: context, token) }.getOrNull()
        cachedToken = token
        cachedController = created
        return created
    }

    suspend fun toggle(context: Context) {
        val controller = controller(context) ?: return
        val snapshot = WidgetSnapshot.read(context)
        val state = runCatching { controller.playbackState?.state }.getOrNull()
        val playing = when (state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> true
            PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED, PlaybackState.STATE_NONE -> false
            else -> snapshot.isPlaying
        }
        val ok = runCatching {
            if (playing) controller.transportControls.pause() else controller.transportControls.play()
        }.isSuccess
        // Flip the saved state straight away so the button responds instantly; the player service
        // publishes the confirmed state a moment later.
        if (ok) WidgetUpdater.setPlaying(context, !playing)
    }

    /** Toggles Liked Songs through the same session command as the notification's like button. */
    fun like(context: Context) {
        val controller = controller(context) ?: return
        runCatching { controller.transportControls.sendCustomAction(ACTION_LIKE, null) }
    }

    fun skip(context: Context, next: Boolean) {
        val controller = controller(context) ?: return
        runCatching {
            if (next) controller.transportControls.skipToNext() else controller.transportControls.skipToPrevious()
        }
    }
}
