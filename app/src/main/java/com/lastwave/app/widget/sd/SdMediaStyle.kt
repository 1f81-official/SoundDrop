package com.lastwave.app.widget.sd

import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** Which of the two SoundDrop Media widgets a placed widget is. */
internal enum class SdMediaMode {
    /** Text, icons, progress line and logo take tones of the cover colour. */
    DYNAMIC,

    /** Neutral: white on dark, black on a bright cover in light theme. */
    NORMAL,
}

/** Every colour drawn on top of the card for one render. */
internal class SdMediaStyle(
    /** Brand name, title, previous/next icons. */
    val foreground: Int,
    /** Artist and the two time labels. */
    val secondary: Int,
    /** Play/pause tile. */
    val fill: Int,
    /** Play/pause icon on [fill]. */
    val onFill: Int,
    /** SoundDrop logo. */
    val logo: Int,
    /** Progress line colours. */
    val bar: SdBarColors,
) {
    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val INK = 0xFF111114.toInt()
        private const val TRACK_ALPHA = 0x4D

        /** Dynamic: black layer over a dark cover, white layer over a light cover. */
        const val DYNAMIC_DARK_LAYER_ALPHA = 0x80
        const val DYNAMIC_LIGHT_LAYER_ALPHA = 0x8C

        /**
         * [night] is the current system theme. Normal mode: in the dark theme the card carries a
         * strong black layer, so everything is white; in the light theme the layer is light, so a
         * bright cover gets dark text and a dark cover gets white text.
         */
        fun of(mode: SdMediaMode, art: SdMediaArt, night: Boolean): SdMediaStyle {
            return when (mode) {
                SdMediaMode.NORMAL -> {
                    val darkText = !night && art.isLight
                    val fg = if (darkText) INK else WHITE
                    SdMediaStyle(
                        foreground = fg,
                        secondary = alpha(fg, if (darkText) 0xB3 else 0x9A),
                        fill = fg,
                        onFill = if (darkText) WHITE else INK,
                        logo = fg,
                        bar = SdBarColors(fill = fg, track = alpha(fg, TRACK_ALPHA)),
                    )
                }
                SdMediaMode.DYNAMIC -> {
                    val palette = art.palette
                    if (art.isLight) {
                        // White layer over a bright cover: dark tones of the cover hue.
                        val fg = palette.tone(min(palette.saturation, 0.70f), 0.10f)
                        val fill = palette.tone(min(palette.saturation, 0.80f), 0.22f)
                        SdMediaStyle(
                            foreground = fg,
                            secondary = alpha(fg, 0xB3),
                            fill = fill,
                            onFill = palette.tone(min(palette.saturation, 0.50f), 0.94f),
                            logo = fill,
                            bar = SdBarColors(fill = fill, track = alpha(fg, TRACK_ALPHA)),
                        )
                    } else {
                        // Black layer over a dark cover: light tones of the cover hue.
                        val fg = palette.tone(min(palette.saturation, 0.60f), 0.94f)
                        SdMediaStyle(
                            foreground = fg,
                            secondary = alpha(fg, 0x9A),
                            fill = palette.accent,
                            onFill = palette.onAccent,
                            logo = palette.accent,
                            bar = SdBarColors(fill = palette.accent, track = alpha(fg, TRACK_ALPHA)),
                        )
                    }
                }
            }
        }

        private fun alpha(color: Int, alpha: Int): Int = ColorUtils.setAlphaComponent(color, alpha)
    }
}
