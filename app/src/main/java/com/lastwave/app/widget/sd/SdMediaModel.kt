package com.lastwave.app.widget.sd

import android.content.Context
import android.media.MediaMetadata
import android.media.session.PlaybackState
import android.os.SystemClock
import com.lastwave.app.playback.ACTION_LIKE
import com.lastwave.app.widget.WidgetSnapshot

/**
 * Everything the SoundDrop widgets need for one render.
 *
 * SoundDrop only: the saved snapshot is written solely by SoundDrop's own player, and position and
 * duration come from SoundDrop's own media session. Nothing here looks at other media apps.
 */
internal data class SdMediaModel(
    /** SoundDrop has a track loaded. When false the widgets show the "play music" prompt. */
    val usable: Boolean,
    val title: String,
    val artist: String,
    val artPath: String?,
    val isPlaying: Boolean,
    /** SoundDrop's player is running, so play/pause/skip can be sent to it. */
    val controllable: Boolean,
    /** Current position in ms, or -1 when unknown. */
    val positionMs: Long,
    /** Track length in ms, or 0 when unknown. */
    val durationMs: Long,
    /** Progress 0..1. */
    val fraction: Float,
    /** The track is in Liked Songs, as reported by SoundDrop's notification like button. */
    val isLiked: Boolean = false,
) {
    companion object {
        fun read(context: Context): SdMediaModel {
            val snapshot = WidgetSnapshot.read(context)
            val ours = snapshot.sourcePackage.isBlank() || snapshot.sourcePackage == context.packageName
            if (!snapshot.hasSession || !ours) {
                return SdMediaModel(
                    usable = false, title = "", artist = "", artPath = null, isPlaying = false,
                    controllable = false, positionMs = -1L, durationMs = 0L, fraction = 0f,
                )
            }

            val controller = SdOwnPlayer.controller(context)
            var durationMs = 0L
            var positionMs = -1L
            var liked = false
            if (controller != null) {
                runCatching {
                    liked = controller.playbackState?.customActions.orEmpty()
                        .any { it.action == ACTION_LIKE && it.name.startsWith("Unlike") }
                }
                runCatching {
                    val duration = controller.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
                    val state = controller.playbackState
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
            }

            val fraction = if (durationMs > 0L && positionMs >= 0L) {
                (positionMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
            } else {
                snapshot.progress.coerceIn(0f, 1f)
            }

            return SdMediaModel(
                usable = true,
                title = snapshot.title,
                artist = snapshot.artist,
                artPath = snapshot.artPath,
                isPlaying = snapshot.isPlaying,
                controllable = controller != null,
                positionMs = positionMs,
                durationMs = durationMs,
                fraction = fraction,
                isLiked = liked,
            )
        }
    }
}
