package com.lastwave.app.widget.sd

import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** Which of the two SoundDrop Media widgets a placed widget is. */
internal enum class SdMediaMode {
    /** Text, icons, tile and logo take tones of the cover colour. */
    DYNAMIC,

    /** Neutral: white on dark covers, black on light covers, logo to match. */
    NORMAL,
}

/** Every colour drawn on top of the card surface for one render. */
internal class SdMediaStyle(
    /** Brand name, title, previous/next icons, played part of the progress bar. */
    val foreground: Int,
    /** Artist and the two time labels. */
    val secondary: Int,
    /** Unplayed part of the progress bar. */
    val track: Int,
    /** Play/pause tile. */
    val fill: Int,
    /** Play/pause icon on [fill]. */
    val onFill: Int,
    /** SoundDrop logo. */
    val logo: Int,
) {
    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val INK = 0xFF111114.toInt()

        fun of(mode: SdMediaMode, art: SdMediaArt): SdMediaStyle {
            val lightCard = art.isLight
            return when (mode) {
                SdMediaMode.NORMAL -> {
                    val fg = if (lightCard) INK else WHITE
                    SdMediaStyle(
                        foreground = fg,
                        secondary = alpha(fg, if (lightCard) 0xB3 else 0x9A),
                        track = alpha(fg, 0x55),
                        fill = fg,
                        onFill = if (lightCard) WHITE else INK,
                        logo = fg,
                    )
                }
                SdMediaMode.DYNAMIC -> {
                    val palette = art.palette
                    if (lightCard) {
                        val fg = palette.tone(min(palette.saturation, 0.70f), 0.10f)
                        val fill = palette.tone(min(palette.saturation, 0.80f), 0.22f)
                        SdMediaStyle(
                            foreground = fg,
                            secondary = alpha(fg, 0xB3),
                            track = alpha(fg, 0x55),
                            fill = fill,
                            onFill = palette.tone(min(palette.saturation, 0.50f), 0.94f),
                            logo = fill,
                        )
                    } else {
                        val fg = palette.tone(min(palette.saturation, 0.60f), 0.94f)
                        SdMediaStyle(
                            foreground = fg,
                            secondary = alpha(fg, 0x9A),
                            track = alpha(fg, 0x55),
                            fill = palette.accent,
                            onFill = palette.onAccent,
                            logo = palette.accent,
                        )
                    }
                }
            }
        }

        private fun alpha(color: Int, alpha: Int): Int = ColorUtils.setAlphaComponent(color, alpha)
    }
}
