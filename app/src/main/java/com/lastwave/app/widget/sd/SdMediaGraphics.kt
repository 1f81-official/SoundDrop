package com.lastwave.app.widget.sd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import kotlin.math.max

/** Colours of the progress line. Only [fill] is used: the line drawable is tinted with it. */
internal class SdBarColors(
    /** Played line, glow and dot. */
    val fill: Int,
    /** Unplayed line (the drawable carries it at 30 % alpha of [fill]). */
    val track: Int,
)

/**
 * Canvas drawing for the Chroma / Mono players. RemoteViews cannot clip or round an image, so
 * the card surface is composed here. (The progress line is a plain drawable, not drawn here.)
 */
internal object SdMediaGraphics {
    private const val BASE_COLOR = 0xFF2B2830.toInt()
    /** Enough for a few widget sizes at once, never more. */
    private const val SURFACE_CACHE_BYTES = 4 * 1024 * 1024

    private val surfaceCache = object : LruCache<String, Bitmap>(SURFACE_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

    fun clearCache() = surfaceCache.evictAll()

    /** Cover (centre-cropped) on a dark base with smooth rounded corners. No tint, no dim. */
    fun surface(art: SdMediaArt, widthPx: Int, heightPx: Int, radiusPx: Float): Bitmap =
        synchronized(surfaceCache) {
            val key = "${art.key}|$widthPx|$heightPx|${radiusPx.toInt()}"
            surfaceCache.get(key) ?: drawSurface(art, widthPx, heightPx, radiusPx).also { surfaceCache.put(key, it) }
        }

    private fun drawSurface(art: SdMediaArt, widthPx: Int, heightPx: Int, radiusPx: Float): Bitmap {
        val width = max(1, widthPx)
        val height = max(1, heightPx)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())

        // The rounded base defines the shape; the cover is SRC_ATOP so corners stay smooth.
        canvas.drawRoundRect(rect, radiusPx, radiusPx, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BASE_COLOR })
        art.bitmap?.takeIf { !it.isRecycled }?.let { cover ->
            val scale = max(width.toFloat() / cover.width, height.toFloat() / cover.height)
            val srcW = (width / scale).toInt().coerceIn(1, cover.width)
            val srcH = (height / scale).toInt().coerceIn(1, cover.height)
            val left = (cover.width - srcW) / 2
            val top = (cover.height - srcH) / 2
            canvas.drawBitmap(
                cover,
                Rect(left, top, left + srcW, top + srcH),
                rect,
                Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) },
            )
        }
        return out
    }
}
