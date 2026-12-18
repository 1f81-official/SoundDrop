package com.lastwave.app.widget.sd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.core.graphics.ColorUtils
import kotlin.math.max

/** Colours of the progress line. */
internal class SdBarColors(
    /** Played line and the dot. */
    val fill: Int,
    /** Unplayed line. */
    val track: Int,
)

/**
 * Canvas drawing for the SoundDrop Media widget. RemoteViews cannot clip or round an image, so
 * the card surface is composed here, and the progress bar is drawn as a bitmap too.
 */
internal object SdMediaGraphics {
    private const val BASE_COLOR = 0xFF2B2830.toInt()
    private const val LINE_DP = 4f
    private const val DOT_RADIUS_DP = 5.5f
    private const val GLOW_RADIUS_DP = 13f
    private const val GLOW_ALPHA = 0x8C
    /** Enough for a few widget sizes at once, never more. */
    private const val SURFACE_CACHE_BYTES = 4 * 1024 * 1024

    private val surfaceCache = object : LruCache<String, Bitmap>(SURFACE_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }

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

    /**
     * Minimal progress bar: a medium (4dp) rounded track, the played part as a line in the fill
     * colour, and a dot at the playhead with a soft glow. No waves.
     */
    fun progressBar(
        widthPx: Int,
        heightPx: Int,
        fraction: Float,
        density: Float,
        colors: SdBarColors,
    ): Bitmap {
        val w = max(1, widthPx)
        val h = max(1, heightPx)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val centerY = h / 2f
        val thickness = LINE_DP * density
        val dotRadius = DOT_RADIUS_DP * density
        val glowRadius = GLOW_RADIUS_DP * density
        // Keep the whole dot inside the bitmap at 0 % and 100 %.
        val inset = dotRadius + density
        val travel = max(1f, w - 2f * inset)
        val headX = inset + travel * fraction.coerceIn(0f, 1f)

        fun linePaint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = thickness
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }

        // Unplayed track, then the played line on top of it.
        canvas.drawLine(inset, centerY, w - inset, centerY, linePaint(colors.track))
        if (headX > inset) {
            canvas.drawLine(inset, centerY, headX, centerY, linePaint(colors.fill))
        }

        // Soft glow around the dot, then the dot itself.
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                headX, centerY, glowRadius,
                intArrayOf(
                    ColorUtils.setAlphaComponent(colors.fill, GLOW_ALPHA),
                    ColorUtils.setAlphaComponent(colors.fill, 0),
                ),
                floatArrayOf(0.25f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(headX, centerY, glowRadius, glow)
        canvas.drawCircle(headX, centerY, dotRadius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.fill })
        return out
    }
}
