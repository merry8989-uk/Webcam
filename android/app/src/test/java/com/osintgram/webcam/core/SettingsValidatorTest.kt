package com.osintgram.webcam.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsValidatorTest {

    private val base = CamSettings()
    private val caps = SettingsValidator.Capabilities(
        minIso = 100,
        maxIso = 800,
        minExposureNs = 1_000L,
        maxExposureNs = 50_000_000L,
        maxZoom = 4f,
    )

    @Test
    fun `values are clamped to the camera range`() {
        val outcome = SettingsValidator.apply(
            base,
            mapOf("iso" to "99999", "zoom" to "12.5", "quality" to "150"),
            caps,
        )

        assertEquals(800, outcome.settings.iso)
        assertEquals(4f, outcome.settings.zoom, 0.001f)
        // An out-of-range quality is rejected outright, leaving the old value.
        assertEquals(base.quality, outcome.settings.quality)
        assertTrue(outcome.rejected.contains("quality"))
    }

    @Test
    fun `unknown keys are rejected`() {
        val outcome = SettingsValidator.apply(base, mapOf("nonsense" to "1"), caps)
        assertEquals(listOf("nonsense"), outcome.rejected)
        assertEquals(base, outcome.settings)
    }

    @Test
    fun `enums parse by id and reject junk`() {
        val outcome = SettingsValidator.apply(
            base,
            mapOf("resolution" to "2160p", "lens" to "front", "awb" to "daylight", "focus" to "manual"),
            caps,
        )
        assertEquals(ResolutionPreset.UHD, outcome.settings.resolution)
        assertEquals(Lens.FRONT, outcome.settings.lens)
        assertEquals(AwbMode.DAYLIGHT, outcome.settings.awbMode)
        assertEquals(FocusMode.MANUAL, outcome.settings.focusMode)

        val bad = SettingsValidator.apply(base, mapOf("resolution" to "8k"), caps)
        assertEquals(ResolutionPreset.FHD, bad.settings.resolution)
        assertTrue(bad.rejected.contains("resolution"))
    }

    @Test
    fun `booleans accept the shapes clients send`() {
        listOf("1", "true", "on", "yes").forEach { value ->
            val outcome = SettingsValidator.apply(base, mapOf("mirror" to value), caps)
            assertTrue("$value should be true", outcome.settings.mirror)
        }
        listOf("0", "false", "off", "no").forEach { value ->
            val outcome = SettingsValidator.apply(
                base.copy(mirror = true), mapOf("mirror" to value), caps,
            )
            assertTrue("$value should be false", !outcome.settings.mirror)
        }
        assertTrue(SettingsValidator.apply(base, mapOf("mirror" to "maybe"), caps).rejected.contains("mirror"))
    }

    @Test
    fun `rotation only accepts quarter turns`() {
        assertEquals(90, SettingsValidator.apply(base, mapOf("rotation" to "90"), caps).settings.rotation)
        assertTrue(
            SettingsValidator.apply(base, mapOf("rotation" to "45"), caps).rejected.contains("rotation"),
        )
    }

    @Test
    fun `exposure microseconds convert to nanoseconds and clamp`() {
        val outcome = SettingsValidator.apply(base, mapOf("exposureUs" to "2000"), caps)
        assertEquals(2_000_000L, outcome.settings.exposureNs)

        val clamped = SettingsValidator.apply(base, mapOf("exposureUs" to "999999"), caps)
        assertEquals(50_000_000L, clamped.settings.exposureNs)
    }

    @Test
    fun `manual controls are refused when the device has no range`() {
        val flat = caps.copy(minIso = 400, maxIso = 400, supportsManualExposure = false)
        val outcome = SettingsValidator.apply(base, mapOf("manual" to "1", "iso" to "200"), flat)
        assertTrue(outcome.rejected.contains("manual"))
        assertTrue(outcome.rejected.contains("iso"))
        assertEquals(false, outcome.settings.manualExposure)
    }

    @Test
    fun `applied list reports what actually changed`() {
        val outcome = SettingsValidator.apply(base, mapOf("fps" to "24", "quality" to "70"), caps)
        assertEquals(listOf("fps", "quality"), outcome.applied)
        assertTrue(outcome.changed)
    }

    @Test
    fun `empty input changes nothing`() {
        val outcome = SettingsValidator.apply(base, emptyMap(), caps)
        assertEquals(base, outcome.settings)
        assertTrue(outcome.applied.isEmpty())
        assertTrue(!outcome.changed)
    }
}
