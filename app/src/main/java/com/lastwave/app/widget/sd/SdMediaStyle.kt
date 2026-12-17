package com.lastwave.app.widget.sd

import androidx.core.graphics.ColorUtils
import kotlin.math.min

/** Which of the two SoundDrop Media widgets a placed widget is. */
internal enum class SdMediaMode {
    /** Text, icons, waveform and logo take tones of the cover colour. */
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
    /** Colours of the waveform progress bar. */
    val wave: SdWaveColors,
) {
    companion object {
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val INK = 0xFF111114.toInt()

        /** Dark card layer over the cover (Dynamic: dark cover) / over a light cover (white layer). */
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
                        wave = SdWaveColors(primary = fg, secondary = fg, inactive = alpha(fg, 0x38)),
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
                            wave = SdWaveColors(
                                primary = palette.tone(min(palette.saturation, 0.90f), 0.32f),
                                secondary = palette.tone(min(palette.saturation, 0.80f), 0.40f),
                                inactive = alpha(fg, 0x38),
                            ),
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
                            wave = SdWaveColors(
                                primary = palette.tone(min(palette.saturation, 0.90f), 0.72f),
                                secondary = palette.tone(min(palette.saturation, 0.80f), 0.64f),
                                inactive = alpha(fg, 0x38),
                            ),
                        )
                    }
                }
            }
        }

        private fun alpha(color: Int, alpha: Int): Int = ColorUtils.setAlphaComponent(color, alpha)
    }
}
