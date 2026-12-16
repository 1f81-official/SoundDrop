package com.lastwave.app.widget.sd

import android.content.Context
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.SystemClock
import com.lastwave.app.widget.WidgetActions
import com.lastwave.app.widget.WidgetViews

/**
 * Everything the SoundDrop Media widget needs for one render.
 *
 * Reads only existing LastWave state (no new storage): the persisted
 * [com.lastwave.app.widget.WidgetSnapshot] for title/artist/art/playing, and the live
 * MediaController (same one the classic widget uses) for position + duration.
 */
internal data class SdMediaModel(
    /** A session exists and the widget is allowed to show it. */
    val usable: Boolean,
    /** Notification-listener access granted (needed to detect other media apps). */
    val hasAccess: Boolean,
    val title: String,
    val artist: String,
    val sourceApp: String,
    val sourcePackage: String,
    val artPath: String?,
    val isPlaying: Boolean,
    /** Current position in ms, or -1 when unknown. */
    val positionMs: Long,
    /** Track length in ms, or 0 when unknown. */
    val durationMs: Long,
    /** Progress 0..1. */
    val fraction: Float,
) {
    companion object {
        fun read(context: Context): SdMediaModel {
            val resolved = WidgetViews.resolve(context)
            val snapshot = resolved.snapshot

            var durationMs = 0L
            var positionMs = -1L
            runCatching {
                val controller = WidgetActions.resolveController(context)
                val duration = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                val state = controller?.playbackState
                if (duration > 0L && state != null) {
                    durationMs = duration
                    val raw = if (state.state == PlaybackState.STATE_PLAYING) {
                        val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
                        state.position + (elapsed * state.playbackSpeed).toLong()
                    } else {
                        state.position
                    }
                    positionMs = raw.coerceIn(0L, duration)
                }
            }

            val fraction = if (durationMs > 0L && positionMs >= 0L) {
                (positionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                snapshot.progress.coerceIn(0f, 1f)
            }

            return SdMediaModel(
                usable = resolved.usableSession,
                hasAccess = resolved.hasAccess,
                title = snapshot.title,
                artist = snapshot.artist,
                sourceApp = snapshot.sourceApp,
                sourcePackage = snapshot.sourcePackage,
                artPath = snapshot.artPath,
                isPlaying = snapshot.isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                fraction = fraction,
            )
        }
    }
}
