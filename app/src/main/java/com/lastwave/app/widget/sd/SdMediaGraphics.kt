package com.lastwave.app.widget.sd

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Colours of the widget waveform, mirroring the layers of the app's WaveformSlider. */
internal class SdWaveColors(
    /** Main wave and played track. */
    val primary: Int,
    /** Accent wave. */
    val secondary: Int,
    /** Unplayed track. */
    val inactive: Int,
)

/**
 * Canvas drawing for the SoundDrop Media widget. RemoteViews cannot clip or round an image, so
 * the card surface is composed here, and the progress bar is a port of the app's fluid
 * WaveformSlider (thick track, four wave layers, ringed thumb).
 */
internal object SdMediaGraphics {
    private const val BASE_COLOR = 0xFF2B2830.toInt()
    private const val TWO_PI = 6.2831855f
    /** The app's slider is 44dp tall; everything below is scaled from that design. */
    private const val APP_TRACK_DP = 44f

    private val surfaceCache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean =
            size > 6
    }

    /** Cover (centre-cropped) on a dark base with smooth rounded corners. No tint, no dim. */
    fun surface(art: SdMediaArt, widthPx: Int, heightPx: Int, radiusPx: Float): Bitmap =
        synchronized(surfaceCache) {
            val key = "${art.key}|$widthPx|$heightPx|${radiusPx.toInt()}"
            surfaceCache[key] ?: drawSurface(art, widthPx, heightPx, radiusPx).also { surfaceCache[key] = it }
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
     * Port of the app's WaveformSlider. [phase] (0..2π) moves the crests; [playing] raises them,
     * paused leaves the flat thick track with its thumb, exactly like the app.
     */
    fun waveform(
        widthPx: Int,
        heightPx: Int,
        fraction: Float,
        playing: Boolean,
        phase: Float,
        density: Float,
        colors: SdWaveColors,
    ): Bitmap {
        val w = max(1, widthPx).toFloat()
        val h = max(1, heightPx).toFloat()
        val out = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        val dp = density * (h / (APP_TRACK_DP * density))
        val centerY = h / 2f
        val splitX = (fraction * w).coerceIn(0f, w)
        val baseH = 9f * dp
        val topOfBase = centerY - baseH / 2f
        val thumbOuter = 10f * dp

        val waveStartX = w * 0.04f
        val waveEndX = max(waveStartX, splitX - thumbOuter * 0.75f)
        val waveSpan = waveEndX - waveStartX
        val minWaveSpan = baseH * 0.5f
        val progressGain = smoothEdge(((waveSpan - minWaveSpan) / (w * 0.28f)).coerceIn(0f, 1f))
        val ampPx = min(17f * dp, max(topOfBase, 0f)) * (if (playing) 1f else 0f) * progressGain

        val primary = colors.primary
        val secondary = colors.secondary
        val activeColors = intArrayOf(
            shiftTonal(primary, +0.20f, 0.90f, 0.95f),
            shiftTonal(primary, -0.05f, 1.15f, 0.88f),
        )
        val phantomColors = intArrayOf(
            shiftTonal(primary, -0.10f, 1.08f, 0.82f),
            shiftTonal(primary, +0.06f, 0.95f, 0.74f),
        )
        val accentColors = intArrayOf(
            shiftTonal(secondary, +0.14f, 0.95f, 0.84f),
            shiftTonal(secondary, +0.04f, 1.05f, 0.74f),
        )
        val highlightColors = intArrayOf(
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(Color.WHITE, secondary, 0.12f), (0.78f * 255).toInt()),
            ColorUtils.setAlphaComponent(ColorUtils.blendARGB(Color.WHITE, secondary, 0.20f), (0.66f * 255).toInt()),
        )
        val knobCore = shiftTonal(primary, +0.06f, 1.05f, 1f)

        // 1. Inactive thick base track.
        val baseRect = RectF(0f, topOfBase, w, topOfBase + baseH)
        canvas.drawRoundRect(
            baseRect, baseH / 2f, baseH / 2f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.inactive },
        )

        // 2. Active base track and waves, clipped to the played part.
        if (splitX > 0f) {
            val activeWidth = max(1f, splitX)
            fun gradient(vararg c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, activeWidth, 0f, c, null, Shader.TileMode.CLAMP)
            }
            canvas.save()
            canvas.clipRect(0f, 0f, splitX, h)
            canvas.drawRoundRect(baseRect, baseH / 2f, baseH / 2f, gradient(*activeColors))
            if (ampPx > 0.1f && waveSpan > 2f) {
                val sampleStep = max(1f, 1.5f * dp)
                val leftTaper = min(w * 0.16f, waveSpan * 0.48f)
                val rightTaper = min(w * 0.18f, waveSpan * 0.50f)
                fun wave(
                    amplitude: Float, wavelengthFraction: Float, speed: Int, offset: Float,
                    breathingSpeed: Int, paint: Paint,
                ) {
                    val path = buildFluidWave(
                        w, waveStartX, waveEndX, topOfBase, amplitude, leftTaper, rightTaper,
                        sampleStep, phase, wavelengthFraction, speed, offset, breathingSpeed,
                    )
                    canvas.drawPath(path, paint)
                }
                // Back to front, as in the app: phantom, main, accent, highlight.
                wave(ampPx * 0.78f, 0.31f, 23, 1.8f, 5, gradient(*phantomColors))
                wave(ampPx, 0.35f, 25, 0.1f, 7, gradient(*activeColors))
                wave(ampPx * 0.70f, 0.28f, 27, 3.1f, 8, gradient(*accentColors))
                wave(ampPx * 0.68f, 0.25f, 26, 4.7f, 9, gradient(*highlightColors))
            }
            canvas.restore()
        }

        // 3. Thumb: soft halo, white ring, coloured core, crisp rim.
        val thumbInner = 6.5f * dp
        canvas.drawCircle(
            splitX, centerY, thumbOuter + 3f * dp,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(knobCore, (0.35f * 255).toInt()) },
        )
        canvas.drawCircle(
            splitX, centerY, thumbOuter,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(Color.WHITE, (0.95f * 255).toInt()) },
        )
        canvas.drawCircle(splitX, centerY, thumbInner, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = knobCore })
        canvas.drawCircle(
            splitX, centerY, thumbInner,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(Color.WHITE, (0.50f * 255).toInt())
                style = Paint.Style.STROKE
                strokeWidth = max(1f, dp)
            },
        )
        return out
    }

    /** Same tonal shift the app uses (HSV value + saturation scale), with an explicit alpha. */
    private fun shiftTonal(color: Int, lightnessDelta: Float, saturationScale: Float, alpha: Float): Int {
        val hsv = FloatArray(3)
        Color.RGBToHSV(Color.red(color), Color.green(color), Color.blue(color), hsv)
        val originalSaturation = hsv[1]
        hsv[1] = (hsv[1] * saturationScale).coerceIn(if (originalSaturation > 0.05f) 0.15f else 0f, 1f)
        hsv[2] = (hsv[2] + lightnessDelta).coerceIn(0.25f, 1f)
        return ColorUtils.setAlphaComponent(Color.HSVToColor(hsv), (alpha * 255).toInt().coerceIn(0, 255))
    }

    /**
     * A periodic train of rounded crests, upward from [baseline], with quintic tapers at both
     * ends (same maths as the app: raised cosine, Hermite-matched cubic segments).
     */
    private fun buildFluidWave(
        width: Float,
        startX: Float,
        endX: Float,
        baseline: Float,
        amplitude: Float,
        leftTaper: Float,
        rightTaper: Float,
        step: Float,
        phase: Float,
        wavelengthFraction: Float,
        speed: Int,
        offset: Float,
        breathingSpeed: Int,
    ): Path {
        val path = Path()
        if (width <= 0f || endX <= startX || leftTaper <= 0f || rightTaper <= 0f) return path
        path.moveTo(startX, baseline)

        val wavelength = width * wavelengthFraction
        val waveNumber = TWO_PI / wavelength
        val travel = phase * speed + offset
        val breathing = 0.90f + 0.10f * sin(phase * breathingSpeed + offset)
        val gain = amplitude * breathing

        fun heightAt(x: Float): Float {
            val left = smoothEdge((x - startX) / leftTaper)
            val right = smoothEdge((endX - x) / rightTaper)
            val bump = 0.5f + 0.5f * cos(waveNumber * x - travel)
            return gain * (0.02f + 0.98f * bump) * left * right
        }

        fun slopeAt(x: Float): Float {
            if (x <= startX || x >= endX) return 0f
            val u = (x - startX) / leftTaper
            val v = (endX - x) / rightTaper
            val left = smoothEdge(u)
            val right = smoothEdge(v)
            val leftSlope = smoothEdgeDerivative(u) / leftTaper
            val rightSlope = -smoothEdgeDerivative(v) / rightTaper
            val angle = waveNumber * x - travel
            val bump = 0.02f + 0.98f * (0.5f + 0.5f * cos(angle))
            val bumpSlope = -0.49f * waveNumber * sin(angle)
            return -gain * (bumpSlope * left * right + bump * (leftSlope * right + left * rightSlope))
        }

        val sampleStep = minOf(step, leftTaper / 8f, rightTaper / 8f, wavelength / 32f).coerceAtLeast(1f)
        var x = startX
        var y = baseline
        var slope = 0f
        while (x < endX) {
            val nextX = min(x + sampleStep, endX)
            if (nextX <= x) break
            val nextY = if (nextX == endX) baseline else baseline - heightAt(nextX)
            val nextSlope = slopeAt(nextX)
            val dx = (nextX - x) / 3f
            path.cubicTo(x + dx, y + slope * dx, nextX - dx, nextY - nextSlope * dx, nextX, nextY)
            x = nextX
            y = nextY
            slope = nextSlope
        }
        path.lineTo(endX, baseline)
        path.close()
        return path
    }

    /** Quintic smootherstep: zero first and second derivatives at both ends. */
    private fun smoothEdge(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    private fun smoothEdgeDerivative(value: Float): Float {
        if (value <= 0f || value >= 1f) return 0f
        val oneMinusT = 1f - value
        return 30f * value * value * oneMinusT * oneMinusT
    }
}
