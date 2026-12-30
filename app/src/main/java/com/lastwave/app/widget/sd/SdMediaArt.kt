package com.lastwave.app.widget.sd

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.lastwave.app.data.repository.pickArtworkAccent
import com.lastwave.app.widget.WidgetUpdater
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * Colours derived from the cover hue. [tone] builds any shade of that hue, which is what the
 * Dynamic mode uses for text, icons and the logo.
 */
internal data class SdMediaPalette(
    /** Pale tone of the cover hue: play tile and logo on a dark card. */
    val accent: Int,
    /** Dark tone of the cover hue: icon drawn on [accent]. */
    val onAccent: Int,
    /** Vivid tone of the cover hue tinted over the art on a dark card. */
    val overlay: Int,
    val hue: Float,
    /** Saturation of the cover seed colour; used as a cap so grey covers stay grey. */
    val saturation: Float,
) {
    fun tone(sat: Float, light: Float): Int =
        ColorUtils.HSLToColor(floatArrayOf(hue, sat.coerceIn(0f, 1f), light.coerceIn(0f, 1f)))
}

/**
 * A decoded cover (owned copy, safe to draw) plus its palette. [bitmap] is null when idle.
 * [isLight] is true for bright covers: the card then stays light and text/icons turn dark.
 */
internal class SdMediaArt(
    val bitmap: Bitmap?,
    val key: String,
    val palette: SdMediaPalette,
    val isLight: Boolean,
)

internal object SdMediaArtResolver {
    private const val MAX_SIDE_PX = 480
    private const val PALETTE_PX = 48
    /** Average relative luminance above which a cover counts as light. */
    private const val LIGHT_LUMINANCE = 0.42f

    private val DEFAULT_PALETTE = SdMediaPalette(
        accent = 0xFFD0BCFF.toInt(),
        onAccent = 0xFF2B1F4A.toInt(),
        overlay = 0xFF6750A4.toInt(),
        hue = 261f,
        saturation = 0.6f,
    )
    private val NONE = SdMediaArt(null, "none", DEFAULT_PALETTE, isLight = false)

    private var cachedKey: String? = null
    private var cachedValue: SdMediaArt = NONE

    fun none(): SdMediaArt = NONE

    /** Drops the decoded cover (about 1 MB). It is decoded again the next time it is needed. */
    @Synchronized
    fun clear() {
        cachedKey = null
        cachedValue = NONE
    }

    /** Prefers the in-memory cover the player already holds, falls back to the saved file. */
    @Synchronized
    fun resolve(artPath: String?): SdMediaArt {
        val memory = WidgetUpdater.memoryArtBitmap?.takeIf { !it.isRecycled }
        val key = when {
            memory != null -> "m${System.identityHashCode(memory)}:${memory.width}x${memory.height}"
            !artPath.isNullOrBlank() -> {
                val file = File(artPath)
                if (!file.exists()) return NONE
                "f$artPath:${file.lastModified()}:${file.length()}"
            }
            else -> return NONE
        }
        if (key == cachedKey) return cachedValue

        val raw = memory ?: decodeSampled(artPath.orEmpty()) ?: return NONE
        val soft = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            raw.config == Bitmap.Config.HARDWARE
        ) {
            raw.copy(Bitmap.Config.ARGB_8888, false) ?: return NONE
        } else raw

        // Always draw into our own bitmap so a recycled shared cover can never crash a render.
        val scale = min(1f, MAX_SIDE_PX.toFloat() / max(soft.width, soft.height))
        val width = max(1, (soft.width * scale).toInt())
        val height = max(1, (soft.height * scale).toInt())
        val own = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(own).drawBitmap(soft, null, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        if (soft !== raw) soft.recycle()

        val small = Bitmap.createScaledBitmap(own, PALETTE_PX, PALETTE_PX, true)
        val palette = paletteOf(small)
        val light = averageLuminance(small) > LIGHT_LUMINANCE
        if (small !== own) small.recycle()

        val result = SdMediaArt(own, key, palette, light)
        cachedKey = key
        cachedValue = result
        return result
    }

    /** Decodes at the smallest power-of-two reduction that still covers [MAX_SIDE_PX]. */
    private fun decodeSampled(path: String): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val longest = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= MAX_SIDE_PX) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun averageLuminance(small: Bitmap): Float {
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        var sum = 0.0
        var count = 0
        for (pixel in pixels) {
            if (Color.alpha(pixel) < 16) continue
            sum += ColorUtils.calculateLuminance(pixel)
            count++
        }
        return if (count == 0) 0f else (sum / count).toFloat()
    }

    private fun paletteOf(small: Bitmap): SdMediaPalette {
        val palette = Palette.from(small).clearFilters().maximumColorCount(16).generate()
        val seed = pickArtworkAccent(palette.swatches.map { it.rgb to it.population })?.seed
            ?: return DEFAULT_PALETTE
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(Color.parseColor(seed), hsl)
        val hue = hsl[0]
        val saturation = hsl[1]
        fun tone(sat: Float, light: Float) =
            ColorUtils.HSLToColor(floatArrayOf(hue, sat.coerceIn(0f, 1f), light))
        // Saturation is capped, never forced up, so a grey cover stays grey.
        return SdMediaPalette(
            accent = tone(min(saturation, 0.90f), 0.86f),
            onAccent = tone(min(saturation, 0.45f), 0.14f),
            overlay = tone(saturation * 1.35f, 0.46f),
            hue = hue,
            saturation = saturation,
        )
    }
}
