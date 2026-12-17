package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import android.util.SizeF
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import com.lastwave.app.R
import com.lastwave.app.widget.WidgetActions
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Which of the three Nothing Media widgets a placed widget is. */
internal enum class SdNothingMode {
    /** Always dark (#1B1B1D pill, white text). */
    DARK,

    /** Always light (white pill, #1B1B1D text). */
    LIGHT,

    /** Follows the device theme through theme-aware resources; nothing is overridden. */
    SYSTEM,
}

/**
 * Builds the Nothing Media widgets with the same RemoteViews technique as the other widgets:
 * one layout, bitmaps for what RemoteViews cannot draw (circular grayscale cover and all
 * custom-font text) and a size map on Android 12+.
 *
 * Title and artist are drawn twice, in the light-theme and dark-theme ink; the layout's theme
 * aware alpha shows the right one, so System mode needs no re-render when the theme flips.
 */
internal object SdNothingWidgetViews {
    private const val BASE_HEIGHT_DP = 70f
    private const val BASE_WIDTH_DP = 300f
    /** The KWGT cuts title and artist at 20 characters before adding the ellipsis. */
    private const val MAX_CHARS = 20
    private const val DARK_SURFACE = 0xFF1B1B1D.toInt()
    private const val LIGHT_SURFACE = 0xFFFFFFFF.toInt()
    private const val INK = 0xFF1B1B1D.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    /** SoundDrop brand accent. */
    private const val ACCENT = 0xFF866DFF.toInt()
    private const val SECONDARY_ALPHA = 0x80
    private const val BRAND_SP = 11f
    private const val TITLE_SP = 13f
    private const val ARTIST_SP = 11f
    private const val BRAND_VARIATION = "'wght' 700, 'wdth' 100, 'ROND' 100, 'opsz' 32"

    fun build(context: Context, appWidgetId: Int, model: SdMediaModel, mode: SdNothingMode): RemoteViews {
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
            dimension(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, BASE_HEIGHT_DP),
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
        mode: SdNothingMode,
        size: SizeF,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.sd_widget_nothing_player)
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val playing = model.usable && model.isPlaying
        fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, metrics)

        // DARK / LIGHT: fixed colours over the theme defaults. SYSTEM overrides nothing.
        val surface = when (mode) {
            SdNothingMode.DARK -> DARK_SURFACE
            SdNothingMode.LIGHT -> LIGHT_SURFACE
            SdNothingMode.SYSTEM -> null
        }
        if (surface != null) {
            views.setInt(R.id.sd_n_pill_bg, "setColorFilter", surface)
        }

        // Ink for the light theme ("day") and the dark theme ("night").
        val dayInk = if (mode == SdNothingMode.DARK) WHITE else INK
        val nightInk = if (mode == SdNothingMode.LIGHT) INK else WHITE

        // Layout maths, in dp: text column = pill minus cover, paddings and gaps.
        val scale = min(size.height / BASE_HEIGHT_DP, size.width / BASE_WIDTH_DP).coerceIn(0.8f, 1.8f)
        val buttonDp = max(40f, size.height - 4f)
        val pillDp = size.width - 4f - 6f - buttonDp
        val coverDp = max(24f, size.height - 4f - 12f)
        val textWidthPx = (max(40f, pillDp - 6f - coverDp - 12f - 14f) * density).roundToInt()

        val appName = context.getString(R.string.app_name)
        val open = WidgetActions.openAppPending(context)
        val title: String
        val artist: String
        val buttonTap = if (model.usable) {
            title = model.title.ifBlank { context.getString(R.string.sd_widget_unknown_track) }
            artist = model.artist.ifBlank { context.getString(R.string.sd_widget_unknown_artist) }
            WidgetActions.togglePending(context, SdMediaWidgetProvider::class.java)
        } else if (model.hasAccess) {
            title = context.getString(R.string.sd_widget_nothing_playing)
            artist = context.getString(R.string.sd_widget_tap_to_open)
            open
        } else {
            title = context.getString(R.string.sd_widget_allow_access)
            artist = context.getString(R.string.sd_widget_allow_access_sub)
            WidgetActions.openAccessPending(context)
        }
        val pillTap = if (model.usable || model.hasAccess) open else WidgetActions.openAccessPending(context)

        // SoundDrop logo + wordmark in the brand accent, in place of the source app's name.
        views.setImageViewBitmap(
            R.id.sd_n_brand,
            SdTextBitmap.brandLine(
                context = context,
                word = appName,
                fontRes = R.font.google_sans_flex,
                sizePx = sp(BRAND_SP * scale),
                logoPx = (22f * scale * density).roundToInt(),
                color = ACCENT,
                variation = BRAND_VARIATION,
                letterSpacingEm = -0.02f,
                logoTint = ACCENT,
            ),
        )

        // Title in Ndot 57, artist in NType 82 Regular, both uppercase like the KWGT.
        val titleText = label(title)
        val artistText = label(artist)
        fun titleImage(color: Int) = SdTextBitmap.line(
            context, titleText, R.font.ndot57_regular, sp(TITLE_SP * scale), sp(8f), textWidthPx, color,
        )
        fun artistImage(color: Int) = SdTextBitmap.line(
            context, artistText, R.font.ntype82_regular, sp(ARTIST_SP * scale), sp(8f), textWidthPx, color,
        )
        views.setImageViewBitmap(R.id.sd_n_title_day, titleImage(dayInk))
        views.setImageViewBitmap(R.id.sd_n_title_night, titleImage(nightInk))
        views.setImageViewBitmap(
            R.id.sd_n_artist_day, artistImage(ColorUtils.setAlphaComponent(dayInk, SECONDARY_ALPHA)),
        )
        views.setImageViewBitmap(
            R.id.sd_n_artist_night, artistImage(ColorUtils.setAlphaComponent(nightInk, SECONDARY_ALPHA)),
        )
        views.setContentDescription(R.id.sd_n_title_day, title)
        views.setContentDescription(R.id.sd_n_artist_day, artist)

        // Cover: grayscale circle sized from the widget height.
        val coverPx = (size.height * 0.8f * density).roundToInt().coerceIn(48, 240)
        views.setImageViewBitmap(R.id.sd_n_cover, SdNothingGraphics.cover(art, coverPx))

        // Dot-matrix play/pause cut-out button.
        views.setImageViewResource(
            R.id.sd_n_button_icon,
            if (playing) R.drawable.sd_nothing_button_pause else R.drawable.sd_nothing_button_play,
        )
        if (surface != null) views.setInt(R.id.sd_n_button_icon, "setColorFilter", surface)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            views.setViewLayoutWidth(R.id.sd_n_button, buttonDp, TypedValue.COMPLEX_UNIT_DIP)
        }

        views.setOnClickPendingIntent(R.id.sd_n_root, pillTap)
        views.setOnClickPendingIntent(R.id.sd_n_pill, pillTap)
        views.setOnClickPendingIntent(R.id.sd_n_button, buttonTap)
        return views
    }

    /** Uppercase, cut to [MAX_CHARS] characters plus an ellipsis, exactly like the KWGT. */
    private fun label(text: String): String {
        val trimmed = text.trim()
        val cut = if (trimmed.length > MAX_CHARS) trimmed.take(MAX_CHARS) + "..." else trimmed
        return cut.uppercase()
    }
}
