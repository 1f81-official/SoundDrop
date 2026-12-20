package com.lastwave.app.widget.sd

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.lastwave.app.R
import kotlin.math.max

/**
 * Small tinted icons and the play/pause tile for the Chroma / Mono Player, drawn at whatever size
 * the widget needs. Doing it here (instead of sizing views in the layout) keeps the proportions
 * right on every Android version and on any widget size.
 */
internal object SdMediaIcons {
    private const val CACHE_BYTES = 256 * 1024
    /** Corner radius of the tile while playing, as a fraction of its side (12 / 38 in the design). */
    private const val TILE_CORNER = 0.32f
    /** Glyph size inside the tile, as a fraction of its side (20 / 38 in the design). */
    private const val TILE_GLYPH = 0.53f

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun clearCache() = cache.evictAll()

    /** A square [sizePx] bitmap with the vector [res] tinted [color] and a small inset. */
    fun icon(context: Context, @DrawableRes res: Int, sizePx: Int, color: Int): Bitmap {
        val size = max(1, sizePx)
        val key = "icon|$res|$size|$color"
        synchronized(cache) { cache.get(key)?.let { return it } }

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        ContextCompat.getDrawable(context, res)?.mutate()?.let { drawable ->
            val inset = (size * 0.16f).toInt()
            drawable.setTint(color)
            drawable.setBounds(inset, 0 + inset, size - inset, size - inset)
            drawable.draw(Canvas(bitmap))
        }
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }

    /**
     * The play/pause tile: a rounded square while playing, a circle otherwise, with the glyph on top.
     * [gapPx] transparent pixels are kept on the left so the tile sits that far from the text.
     */
    fun playTile(context: Context, sizePx: Int, gapPx: Int, playing: Boolean, fill: Int, onFill: Int): Bitmap {
        val size = max(1, sizePx)
        val gap = max(0, gapPx)
        val key = "tile|$size|$gap|$playing|$fill|$onFill"
        synchronized(cache) { cache.get(key)?.let { return it } }

        val bitmap = Bitmap.createBitmap(size + gap, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill }
        if (playing) {
            val radius = size * TILE_CORNER
            canvas.drawRoundRect(RectF(gap.toFloat(), 0f, (gap + size).toFloat(), size.toFloat()), radius, radius, paint)
        } else {
            canvas.drawCircle(gap + size / 2f, size / 2f, size / 2f, paint)
        }

        val glyph = (size * TILE_GLYPH).toInt()
        val left = gap + (size - glyph) / 2
        val top = (size - glyph) / 2
        ContextCompat.getDrawable(context, if (playing) R.drawable.ic_widget_pause else R.drawable.ic_widget_play)
            ?.mutate()?.let { drawable ->
                drawable.setTint(onFill)
                drawable.setBounds(left, top, left + glyph, top + glyph)
                drawable.draw(canvas)
            }
        synchronized(cache) { cache.put(key, bitmap) }
        return bitmap
    }
}
