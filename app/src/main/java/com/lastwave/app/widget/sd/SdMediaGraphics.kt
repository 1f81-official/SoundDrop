package com.lastwave.app.widget.sd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Canvas drawing for the SoundDrop Media widget. RemoteViews cannot clip, dim or tint an image
 * with a radial gradient, so the card surface is composed here (cover centre-cropped, dimmed,
 * radial accent tint, anti-aliased rounded corners) and the wavy progress bar is drawn per render.
 */
internal object SdMediaGraphics {
    private const val BASE_COLOR = 0xFF2B2830.toInt()
    private const val DIM_COLOR = 0x40000000
    private const val OVERLAY_CENTER_ALPHA = 0x66
    private const val OVERLAY_EDGE_ALPHA = 0xB8
    // Bright covers keep their brightness (no dim, soft tint) so dark text stays readable.
    private const val LIGHT_OVERLAY_CENTER_ALPHA = 0x26
    private const val LIGHT_OVERLAY_EDGE_ALPHA = 0x59

    private val surfaceCache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 6
    }

    fun surface(art: SdMediaArt, widthPx: Int, heightPx: Int, radiusPx: Float): Bitmap =
        synchronized(surfaceCache) {
            val key = "${art.key}|${art.palette.overlay}|$widthPx|$heightPx|${radiusPx.toInt()}"
            surfaceCache[key] ?: drawSurface(art, widthPx, heightPx, radiusPx).also { surfaceCache[key] = it }
        }

    private fun drawSurface(art: SdMediaArt, widthPx: Int, heightPx: Int, radiusPx: Float): Bitmap {
        val width = max(1, widthPx)
        val height = max(1, heightPx)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())

        // The rounded base defines the shape; every later layer is SRC_ATOP so corners stay smooth.
        canvas.drawRoundRect(rect, radiusPx, radiusPx, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BASE_COLOR })
        val atop = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)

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
                Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = atop },
            )
            if (!art.isLight) {
                canvas.drawRect(rect, Paint().apply { color = DIM_COLOR; xfermode = atop })
            }
        }

        val overlay = if (art.isLight) art.palette.tone(art.palette.saturation, 0.72f) else art.palette.overlay
        val centerAlpha = if (art.isLight) LIGHT_OVERLAY_CENTER_ALPHA else OVERLAY_CENTER_ALPHA
        val edgeAlpha = if (art.isLight) LIGHT_OVERLAY_EDGE_ALPHA else OVERLAY_EDGE_ALPHA
        val tint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width / 2f,
                height / 2f,
                max(width, height) * 0.8f,
                intArrayOf(
                    ColorUtils.setAlphaComponent(overlay, centerAlpha),
                    ColorUtils.setAlphaComponent(overlay, edgeAlpha),
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
            xfermode = atop
        }
        canvas.drawRect(rect, tint)
        return out
    }

    /**
     * Wavy "played" part that ends in a pill-shaped head, followed by a flat track.
     * While paused the played part is a straight line, like the KWGT line/wave switch.
     */
    fun progress(
        widthPx: Int,
        heightPx: Int,
        fraction: Float,
        playing: Boolean,
        density: Float,
        playedColor: Int,
        trackColor: Int,
    ): Bitmap {
        val width = max(1, widthPx)
        val height = max(1, heightPx)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val centerY = height / 2f
        val stroke = 2.5f * density
        val headWidth = 3f * density
        val headHeight = min(height.toFloat(), 14f * density)
        val inset = headWidth / 2f + stroke / 2f
        val travel = max(1f, width - 2f * inset)
        val headX = inset + travel * fraction.coerceIn(0f, 1f)

        // Flat unplayed track, starting just after the head.
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = trackColor
            strokeWidth = 2f * density
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        val trackStart = headX + headWidth / 2f + 3f * density
        if (trackStart < width - inset) {
            canvas.drawLine(trackStart, centerY, width - inset, centerY, track)
        }

        // Played part.
        val played = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = playedColor
            strokeWidth = stroke
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            style = Paint.Style.STROKE
        }
        val playedEnd = headX - headWidth / 2f - 3f * density
        if (playedEnd > inset) {
            if (playing) {
                val wavelength = 16f * density
                val amplitude = 3f * density
                val taper = 10f * density
                val path = Path()
                var x = inset
                path.moveTo(x, centerY)
                val step = max(1f, density)
                while (x < playedEnd) {
                    x = min(playedEnd, x + step)
                    val ease = ((playedEnd - x) / taper).coerceIn(0f, 1f)
                    val y = centerY + amplitude * ease * sin((x - inset) / wavelength * 2f * PI).toFloat()
                    path.lineTo(x, y)
                }
                canvas.drawPath(path, played)
            } else {
                canvas.drawLine(inset, centerY, playedEnd, centerY, played)
            }
        }

        // Head.
        val head = RectF(
            headX - headWidth / 2f,
            centerY - headHeight / 2f,
            headX + headWidth / 2f,
            centerY + headHeight / 2f,
        )
        canvas.drawRoundRect(head, headWidth / 2f, headWidth / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = playedColor })
        return out
    }
}
