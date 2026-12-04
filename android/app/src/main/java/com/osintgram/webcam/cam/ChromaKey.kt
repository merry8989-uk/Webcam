package com.osintgram.webcam.cam

/**
 * Chroma key for the "green screen" mode.
 *
 * A pixel is background when green clearly dominates the other channels. Pure
 * Kotlin and side-effect free so the rule can be unit tested without a camera.
 */
object ChromaKey {

    data class Config(
        val enabled: Boolean = false,
        /** How much green must beat red and blue, 0..255. Higher = stricter. */
        val dominance: Int = 45,
        /** Minimum green value before a pixel can be keyed at all. */
        val minGreen: Int = 55,
        /** Colour written into keyed pixels when no image is supplied. */
        val replacement: Int = 0xFF101014.toInt(),
    )

    /** True when this pixel looks like the green screen. */
    fun isBackground(pixel: Int, config: Config): Boolean {
        val r = (pixel shr 16) and 0xFF
        val g = (pixel shr 8) and 0xFF
        val b = pixel and 0xFF
        if (g < config.minGreen) return false
        val strongestOther = if (r > b) r else b
        return g - strongestOther >= config.dominance
    }

    /**
     * Replaces keyed pixels in [pixels] with [background] when supplied (same
     * length, already scaled) or with the flat replacement colour.
     *
     * Mutates in place and returns how many pixels were keyed, which is useful
     * for diagnostics.
     */
    fun apply(
        pixels: IntArray,
        config: Config,
        background: IntArray? = null,
    ): Int {
        if (!config.enabled) return 0
        var keyed = 0
        val useImage = background != null && background.size == pixels.size
        for (index in pixels.indices) {
            if (!isBackground(pixels[index], config)) continue
            pixels[index] = if (useImage) background!![index] else config.replacement
            keyed++
        }
        return keyed
    }
}
