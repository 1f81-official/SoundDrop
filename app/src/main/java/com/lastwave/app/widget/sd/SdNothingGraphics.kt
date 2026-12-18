package com.lastwave.app.widget.sd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.util.LruCache
import kotlin.math.max
import kotlin.math.min

/**
 * Canvas drawing for the Nothing Media widget. RemoteViews cannot crop to a circle or turn an
 * image black-and-white, so the cover is prepared here (like the KWGT's circle + BW filter).
 */
internal object SdNothingGraphics {
    private const val PLACEHOLDER_COLOR = 0xFF3A3A3C.toInt()
    private const val CACHE_BYTES = 1024 * 1024

    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    /** Square-cropped, grayscale, anti-aliased circle. A plain grey disc when there is no cover. */
    fun cover(art: SdMediaArt, diameterPx: Int): Bitmap = synchronized(cache) {
        val key = "${art.key}|$diameterPx"
        cache.get(key) ?: drawCover(art, diameterPx).also { cache.put(key, it) }
    }

    private fun drawCover(art: SdMediaArt, diameterPx: Int): Bitmap {
        val size = max(1, diameterPx)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val half = size / 2f

        // The disc defines the shape; the cover is drawn SRC_ATOP so the edge stays smooth.
        canvas.drawCircle(half, half, half, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = PLACEHOLDER_COLOR })

        val cover = art.bitmap?.takeIf { !it.isRecycled }
        if (cover != null) {
            val side = min(cover.width, cover.height)
            val left = (cover.width - side) / 2
            val top = (cover.height - side) / 2
            val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
            }
            canvas.drawBitmap(cover, Rect(left, top, left + side, top + side), Rect(0, 0, size, size), paint)
        }
        return out
    }
}
