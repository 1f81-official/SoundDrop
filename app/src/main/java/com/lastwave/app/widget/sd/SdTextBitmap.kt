package com.lastwave.app.widget.sd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import androidx.annotation.FontRes
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.lastwave.app.R
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the widgets' text-like images.
 *
 * - [line]: one line of text in a font that widget layouts cannot load themselves (Google Sans
 *   Flex with variation axes), drawn here in the app's own process.
 * - [wordmark] / [brandLine]: the SoundDrop wordmark (vector, recoloured per widget), alone or
 *   next to the logo.
 *
 * Results are cached by size in bytes, so memory stays bounded however many widgets there are.
 */
internal object SdTextBitmap {
    /** Width / height of sd_wordmark.xml (1616 x 304 viewport). */
    private const val WORDMARK_ASPECT = 1616f / 304f
    /** Empty margin left of the logo graphic inside its box (20.5 of 108 viewport units). */
    private const val LOGO_LEFT_INSET = 0.19f
    /** Box kept around uppercase text when trimming, in ems. */
    private const val CAP_HEIGHT_EM = 0.70f
    private const val CAPS_DESCENT_EM = 0.19f
    private const val CACHE_BYTES = 384 * 1024

    private val typefaces = HashMap<Int, Typeface>()

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun clearCache() = cache.evictAll()

    private fun fontFor(context: Context, @FontRes fontRes: Int): Typeface =
        synchronized(typefaces) {
            typefaces.getOrPut(fontRes) {
                runCatching { ResourcesCompat.getFont(context, fontRes) }.getOrNull() ?: Typeface.DEFAULT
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
        trimToCaps: Boolean = false,
        textScaleX: Float = 1f,
    ): Bitmap {
        val key = "$text|$fontRes|${sizePx.toInt()}|${minSizePx.toInt()}|$maxWidthPx|$color|$variation|$letterSpacingEm|$trimToCaps|$textScaleX"
        synchronized(cache) { cache.get(key)?.let { return it } }

        val limit = max(1, maxWidthPx)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = fontFor(context, fontRes)
            textSize = sizePx
            letterSpacing = letterSpacingEm
            this.textScaleX = textScaleX
            if (variation != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                fontVariationSettings = variation
            }
        }
        var size = sizePx
        while (size > minSizePx && paint.measureText(text) > limit) {
            size = max(minSizePx, size - 0.5f)
            paint.textSize = size
        }
        val shown = if (paint.measureText(text) > limit) {
            TextUtils.ellipsize(text, paint, limit.toFloat(), TextUtils.TruncateAt.END).toString()
        } else text

        val metrics = paint.fontMetrics
        var ascent = metrics.ascent
        var descent = metrics.descent
        if (trimToCaps) {
            // Keep only cap height plus a small descent, growing just enough for accents or tails.
            val bounds = Rect()
            paint.getTextBounds(shown, 0, shown.length, bounds)
            ascent = min(-CAP_HEIGHT_EM * size, bounds.top.toFloat())
            descent = max(CAPS_DESCENT_EM * size, bounds.bottom.toFloat())
        }
        val width = max(1, ceil(paint.measureText(shown)).toInt())
        val height = max(1, ceil(descent - ascent).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(shown, 0f, -ascent, paint)
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }

    /**
     * [text] as an alpha-only mask (1 byte per pixel, a quarter of a normal bitmap). The view colours
     * it with a tint or colour filter, so one mask serves every colour and theme.
     */
    fun mask(context: Context, text: String, @FontRes fontRes: Int, sizePx: Float): Bitmap {
        val key = "mask|$text|$fontRes|${sizePx.toInt()}"
        synchronized(cache) { cache.get(key)?.let { return it } }

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = fontFor(context, fontRes)
            textSize = sizePx
        }
        val metrics = paint.fontMetrics
        val width = max(1, ceil(paint.measureText(text)).toInt())
        val height = max(1, ceil(metrics.descent - metrics.ascent).toInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ALPHA_8)
        Canvas(bitmap).drawText(text, 0f, -metrics.ascent, paint)
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }

    /** The SoundDrop wordmark, [heightPx] tall, in [color]. */
    fun wordmark(context: Context, heightPx: Int, color: Int): Bitmap {
        val height = max(1, heightPx)
        val key = "wm|$height|$color"
        synchronized(cache) { cache.get(key)?.let { return it } }

        val width = max(1, (height * WORDMARK_ASPECT).roundToInt())
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        ContextCompat.getDrawable(context, R.drawable.ic_sounddrop_wordmark)?.mutate()?.let { drawable ->
            drawable.setTint(color)
            drawable.setBounds(0, 0, width, height)
            drawable.draw(Canvas(bitmap))
        }
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }

    /**
     * SoundDrop logo followed by the wordmark, like the app's top bar. [logoPx] is the logo's box
     * (the mark fills roughly two thirds of it); [wordmarkHeightPx] is the wordmark's height.
     */
    fun brandLine(
        context: Context,
        logoPx: Int,
        wordmarkHeightPx: Int,
        wordmarkColor: Int,
        logoTint: Int?,
        trimLogoInset: Boolean = false,
    ): Bitmap {
        val key = "brand|$logoPx|$wordmarkHeightPx|$wordmarkColor|$logoTint|$trimLogoInset"
        synchronized(cache) { cache.get(key)?.let { return it } }

        val word = wordmark(context, wordmarkHeightPx, wordmarkColor)
        val gap = (logoPx * 0.02f).roundToInt()
        // With [trimLogoInset] the logo's empty left margin is cut off, so the visible mark starts
        // exactly at the left edge and lines up with whatever text sits below it.
        val trim = if (trimLogoInset) (logoPx * LOGO_LEFT_INSET).roundToInt() else 0
        val width = max(1, logoPx - trim + gap + word.width)
        val height = max(1, max(logoPx, word.height))
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        ContextCompat.getDrawable(context, R.drawable.ic_launcher_logo)?.mutate()?.let { logo ->
            if (logoTint != null) logo.setTint(logoTint)
            val top = (height - logoPx) / 2
            logo.setBounds(-trim, top, logoPx - trim, top + logoPx)
            logo.draw(canvas)
        }
        canvas.drawBitmap(word, (logoPx - trim + gap).toFloat(), (height - word.height) / 2f, null)
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }
}
