package com.lastwave.app.widget.sd

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Build
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import com.lastwave.app.R
import com.lastwave.app.widget.WidgetActions
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Which theme a Dot Matrix / Dot Deck widget uses. */
internal enum class SdNothingMode {
    /** Always dark (#1B1B1D pill, white text). */
    DARK,

    /** Always light (white pill, #1B1B1D text). */
    LIGHT,

    /** Follows the device theme through theme-aware resources; nothing is overridden. */
    SYSTEM,
}

/**
 * Builds the Dot Matrix widgets and, with [deck] set, the Dot Deck widgets (the same widget plus a
 * row with previous, next and a striped progress capsule). Same RemoteViews technique as the other
 * widgets: one layout, bitmaps for what RemoteViews cannot draw (circular cover, logo + wordmark,
 * Ndot / NType text) and a size map on Android 12+.
 *
 * Title and artist are drawn twice, in the light-theme and dark-theme ink; the layout's theme-aware
 * alpha shows the right one, so System mode needs no re-render when the theme flips.
 *
 * Proportions: the pill and the button share one row height. On a taller or wider widget the row
 * grows with it but never beyond a fraction of the width, so the button never squeezes the pill.
 *
 * Deck payloads: [build] is the heavy one (sent when something visible changes); [buildDeckTick] is
 * the light one (progress level + elapsed-time mask) sent while playing.
 */
internal object SdNothingWidgetViews {
    private const val ROW_BASE_DP = 66f
    private const val BASE_WIDTH_DP = 300f
    private const val BASE_HEIGHT_DP = 70f
    private const val DECK_BASE_HEIGHT_DP = 150f
    private const val ROW_MAX_WIDTH_FRACTION = 0.28f
    private const val DECK_ROW_MAX_WIDTH_FRACTION = 0.28f
    /** Control row height as a share of the widget height, and its cap as a share of the width. */
    private const val DECK_BOTTOM_HEIGHT_FRACTION = 0.42f
    private const val DECK_BOTTOM_WIDTH_FRACTION = 0.22f
    private const val DECK_BOTTOM_FALLBACK_DP = 56f
    private const val DECK_GAP_DP = 6f
    /** Below this height (two grid rows) the Deck's pill stays the size of its control row. */
    private const val DECK_TALL_MIN_HEIGHT_DP = 220f
    /** The KWGT cuts title and artist at 20 characters before adding the ellipsis. */
    private const val MAX_CHARS = 20
    private const val DARK_SURFACE = 0xFF1B1B1D.toInt()
    private const val LIGHT_SURFACE = 0xFFFFFFFF.toInt()
    private const val INK = 0xFF1B1B1D.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    /** SoundDrop brand accent, used for the logo, the wordmark and the played progress. */
    private const val ACCENT = 0xFF866DFF.toInt()
    private const val STRIPE_OFF_ON_WHITE = 0xFFD2D2D6.toInt()
    private const val STRIPE_OFF_ON_DARK = 0xFF555559.toInt()
    private const val SECONDARY_ALPHA = 0x80
    /** Wordmark height and logo box beside it, before scaling. */
    private const val WORDMARK_DP = 10f
    private const val LOGO_DP = 17f
    private const val TITLE_SP = 13f
    private const val ARTIST_SP = 10f
    /** Stretches the artist's letters for a wider, lower, more technical look. */
    private const val ARTIST_WIDTH_SCALE = 1.2f
    /** Deck times are drawn at one fixed size so a tick matches the full update exactly. */
    private const val DECK_TIME_SP = 11f
    /** The stripes in sd_deck_stripes and where they sit in its 100-wide viewport. */
    private const val DECK_BARS = 26
    private const val FIRST_BAR_X = 0.8f
    private const val BAR_PITCH = 3.848f
    private const val BAR_WIDTH = 2.2f
    /** A bar that takes longer than this fills in halves, or in quarters past the second limit. */
    private const val HALF_STEP_ABOVE_MS = 5_000L
    private const val QUARTER_STEP_ABOVE_MS = 30_000L

    /** How many progress steps a track of this length is shown in. */
    private fun deckSteps(durationMs: Long): Int {
        val barMs = durationMs / DECK_BARS
        val parts = when {
            barMs > QUARTER_STEP_ABOVE_MS -> 4
            barMs > HALF_STEP_ABOVE_MS -> 2
            else -> 1
        }
        return DECK_BARS * parts
    }

    /** The stripes' level, moved on only when a whole step (bar, half or quarter) has played. */
    fun deckLevel(model: SdMediaModel): Int {
        if (model.durationMs <= 0L) return SdMediaWidgetViews.progressLevel(model.fraction)
        val steps = deckSteps(model.durationMs)
        val parts = steps / DECK_BARS
        val done = if (model.positionMs >= 0L) {
            (model.positionMs * steps / model.durationMs).toInt()
        } else {
            (model.fraction * steps).toInt()
        }
        if (done <= 0) return 0
        val bar = (done - 1) / parts
        val filled = done - bar * parts
        val x = FIRST_BAR_X + bar * BAR_PITCH + BAR_WIDTH * filled / parts
        return SdMediaWidgetViews.progressLevel(x / 100f)
    }

    /** Playing time left until the next step, or null when the position is unknown. */
    fun msUntilNextStep(model: SdMediaModel): Long? {
        if (model.durationMs <= 0L || model.positionMs < 0L) return null
        val steps = deckSteps(model.durationMs).toLong()
        val next = model.positionMs * steps / model.durationMs + 1L
        val atMs = (next * model.durationMs + steps - 1L) / steps
        return atMs - model.positionMs
    }

    fun build(
        context: Context,
        appWidgetId: Int,
        model: SdMediaModel,
        mode: SdNothingMode,
        grayscale: Boolean = true,
        deck: Boolean = false,
    ): RemoteViews {
        val art = if (model.usable) SdMediaArtResolver.resolve(model.artPath) else SdMediaArtResolver.none()
        val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(appWidgetId)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                ?.filter { it.width.isFinite() && it.height.isFinite() && it.width > 0f && it.height > 0f }
                ?.distinct()
                ?.take(4)
                .orEmpty()
            if (sizes.isNotEmpty()) {
                return RemoteViews(sizes.associateWith { buildSize(context, model, art, mode, grayscale, deck, it) })
            }
        }

        fun dimension(key: String, fallback: Float): Float =
            options.getInt(key).takeIf { it > 0 }?.toFloat() ?: fallback
        val baseHeight = if (deck) DECK_BASE_HEIGHT_DP else BASE_HEIGHT_DP
        val portrait = SizeF(
            dimension(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, BASE_WIDTH_DP),
            dimension(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, baseHeight),
        )
        val landscape = SizeF(
            dimension(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, portrait.width),
            dimension(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, portrait.height),
        )
        return RemoteViews(
            buildSize(context, model, art, mode, grayscale, deck, landscape),
            buildSize(context, model, art, mode, grayscale, deck, portrait),
        )
    }

    /** The light payload for a Deck progress tick: the stripes' level and the elapsed time, no big bitmap. */
    fun buildDeckTick(context: Context, model: SdMediaModel): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.sd_widget_deck_player)
        views.setInt(R.id.sd_d_on, "setImageLevel", deckLevel(model))
        views.setImageViewBitmap(R.id.sd_d_time_now, timeMask(context, model.positionMs))
        return views
    }

    private fun timeMask(context: Context, ms: Long) = SdTextBitmap.mask(
        context,
        clock(ms),
        R.font.ndot57_regular,
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, DECK_TIME_SP, context.resources.displayMetrics),
    )

    private fun buildSize(
        context: Context,
        model: SdMediaModel,
        art: SdMediaArt,
        mode: SdNothingMode,
        grayscale: Boolean,
        deck: Boolean,
        size: SizeF,
    ): RemoteViews {
        val views = RemoteViews(
            context.packageName,
            if (deck) R.layout.sd_widget_deck_player else R.layout.sd_widget_nothing_player,
        )
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        val playing = model.usable && model.isPlaying
        val canSizeRows = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val showControls = deck && model.usable
        fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, metrics)

        // Row geometry (dp). Before Android 12 the layout cannot be resized per widget, so the pill
        // fills what is left and the buttons keep their default size.
        val bottomDp = when {
            !showControls -> 0f
            canSizeRows -> max(40f, min((size.height - 4f) * DECK_BOTTOM_HEIGHT_FRACTION, size.width * DECK_BOTTOM_WIDTH_FRACTION))
            else -> DECK_BOTTOM_FALLBACK_DP
        }
        val availableDp = size.height - 4f - if (showControls) bottomDp + DECK_GAP_DP else 0f
        val maxFraction = if (deck) DECK_ROW_MAX_WIDTH_FRACTION else ROW_MAX_WIDTH_FRACTION
        val rowCapDp = if (deck && canSizeRows && size.height < DECK_TALL_MIN_HEIGHT_DP) {
            min((size.height - 4f) * DECK_BOTTOM_HEIGHT_FRACTION, size.width * DECK_BOTTOM_WIDTH_FRACTION)
        } else {
            size.width * maxFraction
        }
        val rowDp = max(40f, min(availableDp, rowCapDp))
        if (showControls && canSizeRows) {
            // Keep the two rows together and centred when the pill does not need all its space.
            val spare = (max(0f, availableDp - rowDp) / 2f * density).roundToInt()
            views.setViewPadding(R.id.sd_d_root, 0, spare, 0, spare)
        }
        val pillHeightDp = if (canSizeRows) rowDp else max(40f, availableDp)
        val buttonDp = if (canSizeRows) rowDp else ROW_BASE_DP
        if (canSizeRows) {
            views.setViewLayoutHeight(R.id.sd_n_pill, rowDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutHeight(R.id.sd_n_button, rowDp, TypedValue.COMPLEX_UNIT_DIP)
            views.setViewLayoutWidth(R.id.sd_n_button, rowDp, TypedValue.COMPLEX_UNIT_DIP)
        }
        val scale = (pillHeightDp / ROW_BASE_DP).coerceIn(0.8f, 1.9f)
        val coverDp = max(24f, pillHeightDp - 12f)
        val pillWidthDp = size.width - 4f - 6f - buttonDp
        val textWidthPx = (max(40f, pillWidthDp - 6f - coverDp - 12f - 14f) * density).roundToInt()

        // DARK / LIGHT: fixed colours over the theme defaults. SYSTEM overrides nothing.
        val surface = when (mode) {
            SdNothingMode.DARK -> DARK_SURFACE
            SdNothingMode.LIGHT -> LIGHT_SURFACE
            SdNothingMode.SYSTEM -> null
        }
        if (surface != null) views.setInt(R.id.sd_n_pill_bg, "setColorFilter", surface)
        // Ink for the light theme ("day") and the dark theme ("night").
        val dayInk = if (mode == SdNothingMode.DARK) WHITE else INK
        val nightInk = if (mode == SdNothingMode.LIGHT) INK else WHITE

        // Tapping anywhere opens SoundDrop; the buttons control the player when it is running.
        val open = WidgetActions.openAppPending(context)
        val title: String
        val artist: String
        if (model.usable) {
            title = model.title.ifBlank { context.getString(R.string.sd_widget_unknown_track) }
            artist = model.artist.ifBlank { context.getString(R.string.sd_widget_unknown_artist) }
        } else {
            title = context.getString(R.string.sd_widget_idle_title)
            artist = context.getString(R.string.sd_widget_idle_subtitle, context.getString(R.string.app_name))
        }
        val control = model.usable && model.controllable
        val buttonTap = if (control) WidgetActions.togglePending(context, SdMediaWidgetProvider::class.java) else open

        // SoundDrop logo + wordmark in the brand accent, starting flush with the text below.
        views.setImageViewBitmap(
            R.id.sd_n_brand,
            SdTextBitmap.brandLine(
                context = context,
                logoPx = (LOGO_DP * scale * density).roundToInt(),
                wordmarkHeightPx = (WORDMARK_DP * scale * density).roundToInt(),
                wordmarkColor = ACCENT,
                logoTint = ACCENT,
                trimLogoInset = true,
            ),
        )

        // Title in Ndot 57 and artist in Space Grotesk, in the track's own capitalisation. Both are drawn here
        // because widget layouts cannot load these fonts.
        val titleText = label(title)
        val artistText = label(artist)
        fun titleImage(color: Int) = SdTextBitmap.line(
            context, titleText, R.font.ndot57_regular, sp(TITLE_SP * scale), sp(8f * scale), textWidthPx, color,
        )
        fun artistImage(color: Int) = SdTextBitmap.line(
            context, artistText, R.font.space_grotesk_regular, sp(ARTIST_SP * scale), sp(8f * scale), textWidthPx, color,
            textScaleX = ARTIST_WIDTH_SCALE, trimToCaps = true,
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

        // Cover: circle matching the pill height (grayscale unless this is a Colour widget).
        val coverPx = (coverDp * density).roundToInt().coerceIn(48, 320)
        views.setImageViewBitmap(R.id.sd_n_cover, SdNothingGraphics.cover(art, coverPx, grayscale))

        // Dot-matrix play/pause: a solid disc with filled dots (white on dark, ink on light).
        views.setImageViewResource(R.id.sd_n_button_icon, if (playing) R.drawable.sd_dot_pause else R.drawable.sd_dot_play)
        if (surface != null) {
            views.setInt(R.id.sd_n_button_bg, "setColorFilter", surface)
            views.setInt(R.id.sd_n_button_icon, "setColorFilter", dayInk)
        }

        views.setOnClickPendingIntent(R.id.sd_n_root, open)
        views.setOnClickPendingIntent(R.id.sd_n_pill, open)
        views.setOnClickPendingIntent(R.id.sd_n_button, buttonTap)

        if (deck) bindDeck(context, views, model, mode, bottomDp, canSizeRows, open, control)
        return views
    }

    /** The control row of the Deck widgets: previous, next and the striped progress capsule. */
    private fun bindDeck(
        context: Context,
        views: RemoteViews,
        model: SdMediaModel,
        mode: SdNothingMode,
        bottomDp: Float,
        canSizeRows: Boolean,
        open: android.app.PendingIntent,
        control: Boolean,
    ) {
        // Nothing playing: the widget is just the top row, and tapping it opens SoundDrop.
        views.setViewVisibility(R.id.sd_d_bottom, if (model.usable) View.VISIBLE else View.GONE)
        if (!model.usable) return

        if (canSizeRows) {
            for (id in intArrayOf(R.id.sd_d_prev, R.id.sd_d_next)) {
                views.setViewLayoutWidth(id, bottomDp, TypedValue.COMPLEX_UNIT_DIP)
                views.setViewLayoutHeight(id, bottomDp, TypedValue.COMPLEX_UNIT_DIP)
            }
            views.setViewLayoutHeight(R.id.sd_d_capsule, bottomDp, TypedValue.COMPLEX_UNIT_DIP)
        }

        // The capsule is the opposite of the pill: white on a dark pill, dark on a white pill.
        // Auto / Colour take these colours from theme resources, so only the fixed ones override.
        if (mode != SdNothingMode.SYSTEM) {
            val dark = mode == SdNothingMode.DARK
            val surface = if (dark) DARK_SURFACE else LIGHT_SURFACE
            views.setInt(R.id.sd_d_prev_bg, "setColorFilter", surface)
            views.setInt(R.id.sd_d_next_bg, "setColorFilter", surface)
            views.setInt(R.id.sd_d_capsule_bg, "setColorFilter", if (dark) LIGHT_SURFACE else DARK_SURFACE)
            views.setInt(R.id.sd_d_off, "setColorFilter", if (dark) STRIPE_OFF_ON_WHITE else STRIPE_OFF_ON_DARK)
            views.setInt(R.id.sd_d_time_total, "setColorFilter", if (dark) INK else WHITE)
        }

        // Elapsed time is a tick-updated mask tinted with the accent; the total never changes.
        views.setImageViewBitmap(
            R.id.sd_d_time_total,
            timeMask(context, if (model.durationMs > 0L) model.durationMs else -1L),
        )
        views.setImageViewBitmap(R.id.sd_d_time_now, timeMask(context, model.positionMs))
        views.setInt(R.id.sd_d_on, "setImageLevel", deckLevel(model))

        // Without a running player there is nothing to control, so the buttons open the app.
        views.setOnClickPendingIntent(
            R.id.sd_d_prev,
            if (control) WidgetActions.prevPending(context, SdMediaWidgetProvider::class.java) else open,
        )
        views.setOnClickPendingIntent(
            R.id.sd_d_next,
            if (control) WidgetActions.nextPending(context, SdMediaWidgetProvider::class.java) else open,
        )
        views.setOnClickPendingIntent(R.id.sd_d_capsule, open)
    }

    /** m:ss for a track position, "--:--" when unknown. */
    private fun clock(ms: Long): String {
        if (ms < 0L) return "--:--"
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

    /** Cut to [MAX_CHARS] characters plus an ellipsis, like the KWGT; capitals stay as written. */
    private fun label(text: String): String {
        val trimmed = text.trim()
        val cut = if (trimmed.length > MAX_CHARS) trimmed.take(MAX_CHARS) + "..." else trimmed
        return cut
    }
}
