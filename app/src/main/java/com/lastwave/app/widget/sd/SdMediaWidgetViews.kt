package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.lastwave.app.R
import com.lastwave.app.widget.WidgetActions
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Builds the SoundDrop Media widgets with the same RemoteViews technique as the other widgets:
 * one layout, bitmaps for what RemoteViews cannot draw, and a size map on Android 12+.
 * [SdMediaMode] only changes colours (see [SdMediaStyle]); the layout is shared.
 */
internal object SdMediaWidgetViews {
    private const val CORNER_DP = 24f
    /** Horizontal space around the progress bar (padding, time labels, prev/next buttons). */
    private const val BAR_CHROME_DP = 172f
    private const val BAR_HEIGHT_DP = 24f
    private const val MAX_SURFACE_SIDE_PX = 720f

    fun build(context: Context, appWidgetId: Int, model: SdMediaModel, mode: SdMediaMode): RemoteViews {
        val art = if (model.usable) SdMediaArtResolver.resolve(model.artPath) else SdMediaArtResolver.none()
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                ?.filter { it.width.isFinite() && it.height.isFinite() && it.width > 0f && it.height > 0f }
                ?.distinct()
                ?.take(4)
                .orEmpty()
            if (sizes.isNotEmpty()) {
                return RemoteViews(sizes.associateWith { buildSize(context, model, art, mode, it) })
            }
        }

        fun dimension(key: String, fallback: Float): Float =
            options.getInt(key).takeIf { it > 0 }?.toFloat() ?: fallback
        val portrait = SizeF(
            dimension(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 300f),
            dimension(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 150f),
        )
        val landscape = SizeF(
            dimension(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, portrait.width),
            dimension(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, portrait.height),
        )
        return RemoteViews(
            buildSize(context, model, art, mode, landscape),
            buildSize(context, model, art, mode, portrait),
        )
    }

    private fun buildSize(
        context: Context,
        model: SdMediaModel,
        art: SdMediaArt,
        mode: SdMediaMode,
        size: SizeF,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.sd_widget_media_player)
        val density = context.resources.displayMetrics.density
        val style = SdMediaStyle.of(mode, art)
        val playing = model.usable && model.isPlaying

        // Card surface: cover + dim + radial tint + rounded corners, capped for RemoteViews memory.
        val scale = minOf(1f, MAX_SURFACE_SIDE_PX / max(size.width * density, size.height * density))
        val surface = SdMediaGraphics.surface(
            art = art,
            widthPx = max(1, (size.width * density * scale).roundToInt()),
            heightPx = max(1, (size.height * density * scale).roundToInt()),
            radiusPx = CORNER_DP * density * scale,
        )
        views.setImageViewBitmap(R.id.sd_bg, surface)

        // Brand: the same logo + name as the app's top bar, coloured per mode.
        views.setImageViewResource(R.id.sd_logo, R.drawable.ic_launcher_logo)
        views.setInt(R.id.sd_logo, "setColorFilter", style.logo)
        views.setTextViewText(R.id.sd_brand_name, context.getString(R.string.app_name))
        views.setTextColor(R.id.sd_brand_name, style.foreground)

        // Play/pause tile: rounded square while playing, circle otherwise (as in the KWGT).
        views.setImageViewResource(
            R.id.sd_play_bg,
            if (playing) R.drawable.sd_widget_shape_tile_square else R.drawable.sd_widget_shape_circle,
        )
        views.setInt(R.id.sd_play_bg, "setColorFilter", style.fill)
        views.setImageViewResource(
            R.id.sd_play_icon,
            if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play,
        )
        views.setInt(R.id.sd_play_icon, "setColorFilter", style.onFill)

        views.setTextColor(R.id.sd_title, style.foreground)
        views.setTextColor(R.id.sd_artist, style.secondary)
        views.setTextColor(R.id.sd_position, style.secondary)
        views.setTextColor(R.id.sd_duration, style.secondary)
        views.setInt(R.id.sd_prev, "setColorFilter", style.foreground)
        views.setInt(R.id.sd_next, "setColorFilter", style.foreground)

        val open = WidgetActions.openAppPending(context)
        views.setOnClickPendingIntent(R.id.sd_brand, open)

        if (!model.usable) {
            bindIdle(context, views, model)
            return views
        }

        views.setTextViewText(R.id.sd_title, model.title.ifBlank { context.getString(R.string.sd_widget_unknown_track) })
        views.setTextViewText(R.id.sd_artist, model.artist.ifBlank { context.getString(R.string.sd_widget_unknown_artist) })

        // Live position without a timer: a Chronometer re-based on the playback position.
        views.setViewVisibility(R.id.sd_bottom, View.VISIBLE)
        val position = max(0L, model.positionMs)
        views.setChronometer(R.id.sd_position, SystemClock.elapsedRealtime() - position, null, playing)
        views.setTextViewText(R.id.sd_duration, formatTime(context, model.durationMs))

        val barWidthDp = max(60f, size.width - BAR_CHROME_DP)
        views.setImageViewBitmap(
            R.id.sd_progress,
            SdMediaGraphics.progress(
                widthPx = (barWidthDp * density).roundToInt(),
                heightPx = (BAR_HEIGHT_DP * density).roundToInt(),
                fraction = model.fraction,
                playing = playing,
                density = density,
                playedColor = style.foreground,
                trackColor = style.track,
            ),
        )

        views.setOnClickPendingIntent(R.id.sd_root, open)
        views.setOnClickPendingIntent(R.id.sd_play, WidgetActions.togglePending(context, SdMediaWidgetProvider::class.java))
        views.setOnClickPendingIntent(R.id.sd_prev, WidgetActions.prevPending(context, SdMediaWidgetProvider::class.java))
        views.setOnClickPendingIntent(R.id.sd_next, WidgetActions.nextPending(context, SdMediaWidgetProvider::class.java))
        return views
    }

    /** Nothing playing, or notification access missing (same two states as the classic widget). */
    private fun bindIdle(context: Context, views: RemoteViews, model: SdMediaModel) {
        views.setViewVisibility(R.id.sd_bottom, View.GONE)
        val tap = if (model.hasAccess) {
            views.setTextViewText(R.id.sd_title, context.getString(R.string.sd_widget_nothing_playing))
            views.setTextViewText(R.id.sd_artist, context.getString(R.string.sd_widget_tap_to_open))
            WidgetActions.openAppPending(context)
        } else {
            views.setTextViewText(R.id.sd_title, context.getString(R.string.sd_widget_allow_access))
            views.setTextViewText(R.id.sd_artist, context.getString(R.string.sd_widget_allow_access_sub))
            WidgetActions.openAccessPending(context)
        }
        views.setOnClickPendingIntent(R.id.sd_root, tap)
        views.setOnClickPendingIntent(R.id.sd_brand, tap)
        views.setOnClickPendingIntent(R.id.sd_play, tap)
    }

    private fun formatTime(context: Context, ms: Long): String {
        if (ms <= 0L) return context.getString(R.string.sd_widget_no_time)
        val total = ms / 1000L
        val hours = total / 3600L
        val minutes = (total % 3600L) / 60L
        val seconds = total % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
