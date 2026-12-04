package com.osintgram.webcam.cam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromaKeyTest {

    private val config = ChromaKey.Config(
        enabled = true,
        dominance = 45,
        minGreen = 55,
        replacement = 0xFF000000.toInt(),
    )

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun `strong green is background`() {
        assertTrue(ChromaKey.isBackground(rgb(20, 200, 40), config))
        assertTrue(ChromaKey.isBackground(rgb(90, 180, 60), config))
    }

    @Test
    fun `subject colours are kept`() {
        // Skin tone, a grey wall, a red shirt and a blue shirt must survive.
        assertFalse(ChromaKey.isBackground(rgb(224, 172, 140), config))
        assertFalse(ChromaKey.isBackground(rgb(128, 128, 128), config))
        assertFalse(ChromaKey.isBackground(rgb(200, 40, 40), config))
        assertFalse(ChromaKey.isBackground(rgb(40, 60, 200), config))
        // Dark green fabric in shadow is not keyed out either.
        assertFalse(ChromaKey.isBackground(rgb(20, 40, 25), config))
    }

    @Test
    fun `a stricter dominance keys less`() {
        val pixel = rgb(120, 160, 110)
        assertTrue(ChromaKey.isBackground(pixel, config.copy(dominance = 30)))
        assertFalse(ChromaKey.isBackground(pixel, config.copy(dominance = 90)))
    }

    @Test
    fun `apply replaces only the keyed pixels`() {
        val pixels = intArrayOf(
            rgb(10, 200, 20),   // keyed
            rgb(200, 30, 30),   // kept
            rgb(30, 210, 30),   // keyed
        )
        val keyed = ChromaKey.apply(pixels, config)

        assertEquals(2, keyed)
        assertEquals(0xFF000000.toInt(), pixels[0])
        assertEquals(rgb(200, 30, 30), pixels[1])
        assertEquals(0xFF000000.toInt(), pixels[2])
    }

    @Test
    fun `a background image is used where supplied`() {
        val pixels = intArrayOf(rgb(10, 200, 20), rgb(200, 30, 30))
        val background = intArrayOf(0xFF112233.toInt(), 0xFF445566.toInt())

        ChromaKey.apply(pixels, config, background)

        assertEquals(0xFF112233.toInt(), pixels[0])
        assertEquals(rgb(200, 30, 30), pixels[1])
    }

    @Test
    fun `a mismatched background falls back to the flat colour`() {
        val pixels = intArrayOf(rgb(10, 200, 20))
        ChromaKey.apply(pixels, config, intArrayOf(1, 2, 3))
        assertEquals(0xFF000000.toInt(), pixels[0])
    }

    @Test
    fun `disabled config leaves every pixel alone`() {
        val pixels = intArrayOf(rgb(10, 200, 20))
        assertEquals(0, ChromaKey.apply(pixels, config.copy(enabled = false)))
        assertEquals(rgb(10, 200, 20), pixels[0])
    }
}
