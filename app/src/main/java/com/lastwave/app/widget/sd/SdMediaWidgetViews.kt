package com.lastwave.app.widget.sd

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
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
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Builds the Chroma / Mono Player widgets with the same RemoteViews technique as the other widgets:
 * one layout, bitmaps for what RemoteViews cannot draw (card surface, brand, tile, icons,
 * custom-font text) and a size map on Android 12+. [SdMediaMode] changes the layer over the cover
 * and the colours. SoundDrop only: with nothing playing the widget invites you to play music.
 *
 * Two payloads:
 *  - [build]: the heavy one (cover, text, tile, ...). Sent only when the track, play state, seek
 *    target of the artwork, colours or size change.
 *  - [buildTick]: the light one (progress level + chronometer anchor, a few dozen bytes). Sent while
 *    playing and the screen is on. It carries no bitmap at all.
 *
 * Responsive: every element is sized from one factor [scaleFor] derived from the widget's size
 * (1.0 at a 4x2 widget), so a bigger widget gets proportionally bigger padding, logo, text, tile
 * and icons rather than the same small content floating in a large card.
 */
internal object SdMediaWidgetViews {
    /** The 4x2 widget the design is drawn for, in dp. */
    private const val BASE_WIDTH_DP = 300f
    private const val BASE_HEIGHT_DP = 120f
    private const val MIN_SCALE = 0.85f
    private const val MAX_SCALE = 1.8f
    /** Text grows more slowly than the rest, so long titles still fit on a narrow, tall widget. */
    private const val MAX_TEXT_SCALE = 1.6f
    /** ImageView level range; the progress drawable's played part scales over this range. */
    private const val LEVEL_MAX = 10_000

    // Design sizes in dp at scale 1.
    private const val CORNER_DP = 24f
    private const val PADDING_DP = 10f
    /** Less than the top padding, so the progress row sits lower. */
    private const val BOTTOM_PADDING_DP = 5f
    private const val LOGO_DP = 16f
    private const val WORDMARK_DP = 9.5f
    private const val TILE_DP = 38f
    private const val TILE_GAP_DP = 8f
    private const val ICON_DP = 32f
    private const val LIKE_DP = 20f
    private const val TIME_SP = 12f
    private const val TITLE_SP = 17f
    private const val ARTIST_SP = 12f

    private const val MAX_SURFACE_SIDE_PX = 720f
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()

    fun isNight(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    /** Progress as the drawable's level (0..10000). */
    fun progressLevel(fraction: Float): Int = (fraction.coerceIn(0f, 1f) * LEVEL_MAX).roundToInt()

    /**
     * The light payload for a progress tick. The chronometer is re-anchored to the player's real
     * position (elapsedRealtime minus position), so any drift a launcher introduced snaps back.
     */
    fun buildTick(context: Context, model: SdMediaModel): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.sd_widget_media_player)
        views.setInt(R.id.sd_progress, "setImageLevel", progressLevel(model.fraction))
        val position = max(0L, model.positionMs)
        views.setChronometer(R.id.sd_position, SystemClock.elapsedRealtime() - position, null, model.isPlaying)
        return views
    }

    /** One factor for the whole widget: the geometric mean of how much wider and taller it is than 4x2. */
    private fun scaleFor(size: SizeF): Float =
        sqrt((size.width / BASE_WIDTH_DP) * (size.height / BASE_HEIGHT_DP)).coerceIn(MIN_SCALE, MAX_SCALE)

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
            dimension(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, BASE_WIDTH_DP),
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

        val k = scaleFor(size)
        val kt = min(k, MAX_TEXT_SCALE)
        /** dp at scale 1 -> pixels for this widget. */
        fun px(dp: Float) = max(1, (dp * k * density).roundToInt())
        fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value * kt, metrics)

        // Card surface: the cover with smooth rounded corners, capped for RemoteViews memory.
        val surfaceScale = minOf(1f, MAX_SURFACE_SIDE_PX / max(size.width * density, size.height * density))
        views.setImageViewBitmap(
            R.id.sd_bg,
            SdMediaGraphics.surface(
                art = art,
                widthPx = max(1, (size.width * density * surfaceScale).roundToInt()),
                heightPx = max(1, (size.height * density * surfaceScale).roundToInt()),
                radiusPx = CORNER_DP * density * surfaceScale,
            ),
        )

        // Layer over the cover.
        //  Mono   : theme-aware black layer from resources (strong in dark theme, light in light theme).
        //  Chroma : black over a dark cover, white over a light cover.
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

        val pad = px(PADDING_DP)
        val bottomPad = px(BOTTOM_PADDING_DP)
        views.setViewPadding(R.id.sd_content, pad, pad, pad, bottomPad)
        // The progress row is taller than the brand row: push the middle row down by the difference
        // so the titles and the play tile sit on the card's centre line.
        val middleTop = if (model.usable) max(0, px(ICON_DP) + bottomPad - px(LOGO_DP) - pad) else 0
        views.setViewPadding(R.id.sd_middle, 0, middleTop, 0, 0)

        // Brand: the SoundDrop logo plus the wordmark, drawn as one image.
        views.setImageViewBitmap(
            R.id.sd_brand,
            SdTextBitmap.brandLine(
                context = context,
                logoPx = px(LOGO_DP),
                wordmarkHeightPx = px(WORDMARK_DP),
                wordmarkColor = style.foreground,
                logoTint = style.logo,
                trimLogoInset = true,
            ),
        )

        // Play/pause tile and the skip icons, sized with the widget.
        views.setImageViewBitmap(
            R.id.sd_play,
            SdMediaIcons.playTile(context, px(TILE_DP), px(TILE_GAP_DP), playing, style.fill, style.onFill),
        )
        views.setImageViewBitmap(
            R.id.sd_prev, SdMediaIcons.icon(context, R.drawable.ic_widget_skip_previous, px(ICON_DP), style.foreground),
        )
        views.setImageViewBitmap(
            R.id.sd_next, SdMediaIcons.icon(context, R.drawable.ic_widget_skip_next, px(ICON_DP), style.foreground),
        )

        // Like button: only while the player runs, filled and accented once the track is liked.
        if (model.usable && model.controllable) {
            views.setViewVisibility(R.id.sd_like, View.VISIBLE)
            views.setViewPadding(R.id.sd_like, pad, pad, pad, pad)
            val heart = if (model.isLiked) R.drawable.ic_wave_widget_favorite_filled else R.drawable.ic_wave_widget_favorite
            val heartColor = if (model.isLiked) style.fill else style.foreground
            views.setImageViewBitmap(R.id.sd_like, SdMediaIcons.icon(context, heart, px(LIKE_DP), heartColor))
            val like = Intent(context, SdMediaWidgetProvider::class.java).setAction(SdMediaWidgetProvider.ACTION_SD_LIKE)
            views.setOnClickPendingIntent(
                R.id.sd_like,
                PendingIntent.getBroadcast(
                    context, 0, like, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            views.setViewVisibility(R.id.sd_like, View.GONE)
        }

        views.setTextColor(R.id.sd_position, style.secondary)
        views.setTextColor(R.id.sd_duration, style.secondary)
        views.setTextViewTextSize(R.id.sd_position, TypedValue.COMPLEX_UNIT_SP, TIME_SP * kt)
        views.setTextViewTextSize(R.id.sd_duration, TypedValue.COMPLEX_UNIT_SP, TIME_SP * kt)

        // Tapping anywhere opens SoundDrop; the buttons control the player when it is running.
        val open = WidgetActions.openAppPending(context)
        views.setOnClickPendingIntent(R.id.sd_root, open)
        views.setOnClickPendingIntent(R.id.sd_brand, open)

        val title: String
        val artist: String
        if (model.usable) {
            title = model.title.ifBlank { context.getString(R.string.sd_widget_unknown_track) }
            artist = model.artist.ifBlank { context.getString(R.string.sd_widget_unknown_artist) }
        } else {
            title = context.getString(R.string.sd_widget_idle_title)
            artist = context.getString(R.string.sd_widget_idle_subtitle, context.getString(R.string.app_name))
        }
        val textWidthPx = (max(80f, size.width - 2f * PADDING_DP * k - (TILE_DP + TILE_GAP_DP) * k) * density).roundToInt()
        views.setImageViewBitmap(
            R.id.sd_title,
            SdTextBitmap.line(
                context, title, R.font.space_grotesk_semibold, sp(TITLE_SP), sp(11f), textWidthPx,
                style.foreground, trimToCaps = true,
            ),
        )
        views.setImageViewBitmap(
            R.id.sd_artist,
            SdTextBitmap.line(
                context, artist, R.font.space_mono_400_normal, sp(ARTIST_SP), sp(10f), textWidthPx,
                style.secondary, trimToCaps = true,
            ),
        )
        views.setContentDescription(R.id.sd_title, title)
        views.setContentDescription(R.id.sd_artist, artist)

        if (!model.usable) {
            // Nothing playing: no progress row, the whole widget just opens SoundDrop.
            views.setViewVisibility(R.id.sd_bottom, View.GONE)
            views.setOnClickPendingIntent(R.id.sd_play, open)
            return views
        }

        // Position and duration. The chronometer runs by itself between ticks.
        views.setViewVisibility(R.id.sd_bottom, View.VISIBLE)
        val position = max(0L, model.positionMs)
        views.setChronometer(R.id.sd_position, SystemClock.elapsedRealtime() - position, null, playing)
        views.setTextViewText(R.id.sd_duration, formatTime(context, model.durationMs))

        // Progress line: a drawable tinted with the style colour and driven by its level, so it
        // costs no bitmap here and only an integer on every tick.
        views.setInt(R.id.sd_progress, "setColorFilter", style.bar.fill)
        views.setInt(R.id.sd_progress, "setImageLevel", progressLevel(model.fraction))

        // Without a running player there is nothing to control, so the buttons open the app.
        views.setOnClickPendingIntent(
            R.id.sd_play,
            if (model.controllable) WidgetActions.togglePending(context, SdMediaWidgetProvider::class.java) else open,
        )
        views.setOnClickPendingIntent(
            R.id.sd_prev,
            if (model.controllable) WidgetActions.prevPending(context, SdMediaWidgetProvider::class.java) else open,
        )
        views.setOnClickPendingIntent(
            R.id.sd_next,
            if (model.controllable) WidgetActions.nextPending(context, SdMediaWidgetProvider::class.java) else open,
        )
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
