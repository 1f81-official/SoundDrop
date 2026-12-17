package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.lastwave.app.R
import com.lastwave.app.widget.WidgetActions
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Builds the SoundDrop Media widgets with the same RemoteViews technique as the other widgets:
 * one layout, bitmaps for what RemoteViews cannot draw (card surface, waveform, custom-font text)
 * and a size map on Android 12+. [SdMediaMode] changes the layer over the cover and the colours.
 */
internal object SdMediaWidgetViews {
    private const val CORNER_DP = 24f
    private const val PADDING_DP = 10f
    private const val TILE_DP = 38f
    private const val TILE_MARGIN_DP = 8f
    /** Padding (2 x 10) + position label 40 + prev 32 + next 32 + duration 40 + margins 4. */
    private const val BAR_CHROME_DP = 168f
    private const val BAR_HEIGHT_DP = 36f
    private const val MAX_SURFACE_SIDE_PX = 720f
    private const val WAVE_PERIOD_MS = 30_000L
    private const val TWO_PI = 6.2831855f
    private const val BRAND_SP = 17f
    private const val TITLE_SP = 17f
    private const val ARTIST_SP = 14f
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()

    private const val BRAND_VARIATION = "'wght' 700, 'wdth' 100, 'ROND' 100, 'opsz' 32"
    private const val TITLE_VARIATION = "'wght' 600, 'opsz' 18"
    private const val ARTIST_VARIATION = "'wght' 400, 'opsz' 14"

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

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
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val style = SdMediaStyle.of(mode, art, isNight(context))
        val playing = model.usable && model.isPlaying
        fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, metrics)

        // Card surface: the cover with smooth rounded corners, capped for RemoteViews memory.
        val scale = minOf(1f, MAX_SURFACE_SIDE_PX / max(size.width * density, size.height * density))
        views.setImageViewBitmap(
            R.id.sd_bg,
            SdMediaGraphics.surface(
                art = art,
                widthPx = max(1, (size.width * density * scale).roundToInt()),
                heightPx = max(1, (size.height * density * scale).roundToInt()),
                radiusPx = CORNER_DP * density * scale,
            ),
        )

        // Layer over the cover.
        //  Normal : theme-aware black layer from resources (strong in dark theme, light in light theme).
        //  Dynamic: black over a dark cover, white over a light cover.
        when (mode) {
            SdMediaMode.NORMAL -> views.setImageViewResource(R.id.sd_overlay, R.drawable.sd_widget_overlay_normal)
            SdMediaMode.DYNAMIC -> {
                views.setImageViewResource(R.id.sd_overlay, R.drawable.sd_widget_overlay_solid)
                views.setInt(R.id.sd_overlay, "setColorFilter", if (art.isLight) WHITE else BLACK)
                views.setInt(
                    R.id.sd_overlay,
                    "setImageAlpha",
                    if (art.isLight) SdMediaStyle.DYNAMIC_LIGHT_LAYER_ALPHA else SdMediaStyle.DYNAMIC_DARK_LAYER_ALPHA,
                )
            }
        }

        // Brand: the same logo + name as the app's top bar.
        val appName = context.getString(R.string.app_name)
        val textWidthPx = (max(80f, size.width - 2 * PADDING_DP - TILE_DP - TILE_MARGIN_DP) * density).roundToInt()
        views.setImageViewResource(R.id.sd_logo, R.drawable.ic_launcher_logo)
        views.setInt(R.id.sd_logo, "setColorFilter", style.logo)
        views.setImageViewBitmap(
            R.id.sd_brand_name,
            SdTextBitmap.line(
                context, appName, R.font.google_sans_flex, sp(BRAND_SP), sp(BRAND_SP), textWidthPx,
                style.foreground, BRAND_VARIATION, -0.02f,
            ),
        )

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

        views.setTextColor(R.id.sd_position, style.secondary)
        views.setTextColor(R.id.sd_duration, style.secondary)
        views.setInt(R.id.sd_prev, "setColorFilter", style.foreground)
        views.setInt(R.id.sd_next, "setColorFilter", style.foreground)

        val open = WidgetActions.openAppPending(context)
        views.setOnClickPendingIntent(R.id.sd_brand, open)

        val title: String
        val artist: String
        if (model.usable) {
            title = model.title.ifBlank { context.getString(R.string.sd_widget_unknown_track) }
            artist = model.artist.ifBlank { context.getString(R.string.sd_widget_unknown_artist) }
        } else if (model.hasAccess) {
            title = context.getString(R.string.sd_widget_nothing_playing)
            artist = context.getString(R.string.sd_widget_tap_to_open)
        } else {
            title = context.getString(R.string.sd_widget_allow_access)
            artist = context.getString(R.string.sd_widget_allow_access_sub)
        }
        views.setImageViewBitmap(
            R.id.sd_title,
            SdTextBitmap.line(
                context, title, R.font.google_sans_flex, sp(TITLE_SP), sp(11f), textWidthPx,
                style.foreground, TITLE_VARIATION,
            ),
        )
        views.setImageViewBitmap(
            R.id.sd_artist,
            SdTextBitmap.line(
                context, artist, R.font.google_sans_flex, sp(ARTIST_SP), sp(10f), textWidthPx,
                style.secondary, ARTIST_VARIATION,
            ),
        )
        views.setContentDescription(R.id.sd_title, title)
        views.setContentDescription(R.id.sd_artist, artist)

        if (!model.usable) {
            views.setViewVisibility(R.id.sd_bottom, View.GONE)
            val tap = if (model.hasAccess) open else WidgetActions.openAccessPending(context)
            views.setOnClickPendingIntent(R.id.sd_root, tap)
            views.setOnClickPendingIntent(R.id.sd_play, tap)
            return views
        }

        // Live position without a timer: a Chronometer re-based on the playback position.
        views.setViewVisibility(R.id.sd_bottom, View.VISIBLE)
        val position = max(0L, model.positionMs)
        views.setChronometer(R.id.sd_position, SystemClock.elapsedRealtime() - position, null, playing)
        views.setTextViewText(R.id.sd_duration, formatTime(context, model.durationMs))

        // Waveform progress bar, drawn like the app's WaveformSlider.
        val barWidthDp = max(60f, size.width - BAR_CHROME_DP)
        val phase = (System.currentTimeMillis() % WAVE_PERIOD_MS).toFloat() / WAVE_PERIOD_MS * TWO_PI
        views.setImageViewBitmap(
            R.id.sd_progress,
            SdMediaGraphics.waveform(
                widthPx = (barWidthDp * density).roundToInt(),
                heightPx = (BAR_HEIGHT_DP * density).roundToInt(),
                fraction = model.fraction,
                playing = playing,
                phase = phase,
                density = density,
                colors = style.wave,
            ),
        )

        views.setOnClickPendingIntent(R.id.sd_root, open)
        views.setOnClickPendingIntent(R.id.sd_play, WidgetActions.togglePending(context, SdMediaWidgetProvider::class.java))
        views.setOnClickPendingIntent(R.id.sd_prev, WidgetActions.prevPending(context, SdMediaWidgetProvider::class.java))
        views.setOnClickPendingIntent(R.id.sd_next, WidgetActions.nextPending(context, SdMediaWidgetProvider::class.java))
        return views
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
