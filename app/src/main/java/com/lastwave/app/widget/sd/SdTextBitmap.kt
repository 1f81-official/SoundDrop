package com.lastwave.app.widget.sd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.FontRes
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.lastwave.app.R
import kotlin.math.ceil
import kotlin.math.max

/**
 * Draws single lines of text into bitmaps.
 *
 * Why: Android inflates app-widget layouts in a restricted context that does not load custom
 * font resources, so `android:fontFamily="@font/..."` silently falls back to the system font in
 * a widget. Drawing the text here (in the app's own process, where the fonts load fine) and
 * showing it in an ImageView is the only way to get the real typefaces onto a widget.
 */
internal object SdTextBitmap {
    private val typefaces = HashMap<Int, Typeface>()

    private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 32
    }

    private fun typeface(context: Context, @FontRes fontRes: Int): Typeface =
        synchronized(typefaces) {
            typefaces.getOrPut(fontRes) {
                runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull() ?: Typeface.DEFAULT
            }
        }

    private fun paintFor(
        context: Context,
        @FontRes fontRes: Int,
        sizePx: Float,
        color: Int,
        variation: String?,
        letterSpacingEm: Float,
    ): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        typeface = typeface(context, fontRes)
        textSize = sizePx
        letterSpacing = letterSpacingEm
        if (variation != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            fontVariationSettings = variation
        }
    }

    /**
     * One line of [text]. The size shrinks from [sizePx] toward [minSizePx] until it fits
     * [maxWidthPx]; whatever still does not fit is ellipsized.
     */
    fun line(
        context: Context,
        text: String,
        @FontRes fontRes: Int,
        sizePx: Float,
        minSizePx: Float,
        maxWidthPx: Int,
        color: Int,
        variation: String? = null,
        letterSpacingEm: Float = 0f,
    ): Bitmap {
        val key = "$text|$fontRes|${sizePx.toInt()}|${minSizePx.toInt()}|$maxWidthPx|$color|$variation|$letterSpacingEm"
        synchronized(cache) { cache[key]?.let { return it } }

        val limit = max(1, maxWidthPx)
        val paint = paintFor(context, fontRes, sizePx, color, variation, letterSpacingEm)
        var size = sizePx
        while (size > minSizePx && paint.measureText(text) > limit) {
            size = max(minSizePx, size - 0.5f)
            paint.textSize = size
        }
        val shown = if (paint.measureText(text) > limit) {
            TextUtils.ellipsize(text, paint, limit.toFloat(), TextUtils.TruncateAt.END).toString()
        } else text

        val metrics = paint.fontMetrics
        val width = max(1, ceil(paint.measureText(shown)).toInt())
        val height = max(1, ceil(metrics.descent - metrics.ascent).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(shown, 0f, -metrics.ascent, paint)
        synchronized(cache) { cache[key] = bitmap }
        return bitmap
    }

    /**
     * SoundDrop logo followed by the "SoundDrop" wordmark, the way the app's top bar shows them.
     * [logoPx] is the logo's box (the mark itself fills roughly two thirds of it).
     */
    fun brandLine(
        context: Context,
        word: String,
        @FontRes fontRes: Int,
        sizePx: Float,
        logoPx: Int,
        color: Int,
        variation: String?,
        letterSpacingEm: Float,
        logoTint: Int?,
    ): Bitmap {
        val key = "brand|$word|$fontRes|${sizePx.toInt()}|$logoPx|$color|$logoTint|$variation"
        synchronized(cache) { cache[key]?.let { return it } }

        val paint = paintFor(context, fontRes, sizePx, color, variation, letterSpacingEm)
        val metrics = paint.fontMetrics
        val textHeight = ceil(metrics.descent - metrics.ascent).toInt()
        val textWidth = ceil(paint.measureText(word)).toInt()
        val gap = (logoPx * 0.04f).toInt()
        val width = max(1, logoPx + gap + textWidth)
        val height = max(1, max(logoPx, textHeight))
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        ContextCompat.getDrawable(context, R.drawable.ic_launcher_logo)?.mutate()?.let { logo ->
            if (logoTint != null) logo.setTint(logoTint)
            val top = (height - logoPx) / 2
            logo.setBounds(0, top, logoPx, top + logoPx)
            logo.draw(canvas)
        }
        val baseline = (height - textHeight) / 2f - metrics.ascent
        canvas.drawText(word, (logoPx + gap).toFloat(), baseline, paint)
        synchronized(cache) { cache[key] = bitmap }
        return bitmap
    }
}
