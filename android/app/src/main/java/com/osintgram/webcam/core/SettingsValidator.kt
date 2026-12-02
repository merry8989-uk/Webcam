package com.osintgram.webcam.core

/**
 * Validates and clamps settings that arrive from the network against what the
 * camera can actually do, so a client cannot ask for an ISO the sensor does not
 * have or a zoom past the lens.
 *
 * Pure Kotlin on purpose: every rule here is unit tested on the JVM.
 */
object SettingsValidator {

    /** Ranges read from the live camera session. */
    data class Capabilities(
        val minIso: Int = 50,
        val maxIso: Int = 3200,
        val minExposureNs: Long = 1_000L,
        val maxExposureNs: Long = 100_000_000L,
        val maxZoom: Float = 1f,
        val supportsManualExposure: Boolean = true,
        val supportsManualFocus: Boolean = true,
        val supportsTorch: Boolean = true,
    )

    data class Outcome(
        val settings: CamSettings,
        val applied: List<String>,
        val rejected: List<String>,
    ) {
        val changed: Boolean get() = applied.isNotEmpty()
    }

    /**
     * Applies [input] on top of [current]. Unknown keys and out-of-range values
     * are reported in [Outcome.rejected] instead of being silently accepted.
     */
    fun apply(
        current: CamSettings,
        input: Map<String, String>,
        caps: Capabilities = Capabilities(),
    ): Outcome {
        var next = current
        val applied = mutableListOf<String>()
        val rejected = mutableListOf<String>()

        fun accept(key: String, block: () -> Unit) {
            block()
            applied += key
        }

        for ((rawKey, rawValue) in input) {
            val key = rawKey.trim().lowercase()
            val value = rawValue.trim()
            when (key) {
                "zoom" -> {
                    val zoom = value.toFloatOrNull()
                    if (zoom == null) rejected += key
                    else accept(key) {
                        next = next.copy(zoom = zoom.coerceIn(1f, caps.maxZoom.coerceAtLeast(1f)))
                    }
                }
                "mirror" -> bool(value)?.let { parsed ->
                    accept(key) { next = next.copy(mirror = parsed) }
                } ?: run { rejected += key }
                "torch" -> {
                    val parsed = bool(value)
                    if (parsed == null || !caps.supportsTorch) rejected += key
                    else accept(key) { next = next.copy(torch = parsed) }
                }
                "rotation" -> {
                    val rotation = value.toIntOrNull()
                    if (rotation == null || rotation !in ROTATIONS) rejected += key
                    else accept(key) { next = next.copy(rotation = rotation) }
                }
                "quality" -> {
                    val quality = value.toIntOrNull()
                    if (quality == null || quality !in 30..100) rejected += key
                    else accept(key) { next = next.copy(quality = quality) }
                }
                "fps" -> {
                    val fps = value.toIntOrNull()
                    if (fps == null || fps !in 5..60) rejected += key
                    else accept(key) { next = next.copy(fps = fps) }
                }
                "resolution" -> {
                    val preset = ResolutionPreset.entries.firstOrNull { it.id == value.lowercase() }
                    if (preset == null) rejected += key
                    else accept(key) { next = next.copy(resolution = preset) }
                }
                "lens" -> {
                    val lens = Lens.entries.firstOrNull { it.id == value.lowercase() }
                    if (lens == null) rejected += key
                    else accept(key) { next = next.copy(lens = lens) }
                }
                "audio" -> bool(value)?.let { parsed ->
                    accept(key) { next = next.copy(audioEnabled = parsed) }
                } ?: run { rejected += key }
                "audiogain" -> {
                    val gain = value.toFloatOrNull()
                    if (gain == null) rejected += key
                    else accept(key) { next = next.copy(audioGain = gain.coerceIn(0f, 4f)) }
                }
                "manual" -> {
                    val parsed = bool(value)
                    if (parsed == null || (parsed && !caps.supportsManualExposure)) rejected += key
                    else accept(key) { next = next.copy(manualExposure = parsed) }
                }
                "iso" -> {
                    val iso = value.toIntOrNull()
                    if (iso == null || !caps.supportsManualExposure) rejected += key
                    else accept(key) {
                        next = next.copy(iso = iso.coerceIn(caps.minIso, caps.maxIso))
                    }
                }
                "exposureus" -> {
                    val micros = value.toLongOrNull()
                    if (micros == null || !caps.supportsManualExposure) rejected += key
                    else accept(key) {
                        val ns = (micros * 1000L).coerceIn(caps.minExposureNs, caps.maxExposureNs)
                        next = next.copy(exposureNs = ns)
                    }
                }
                "ev" -> {
                    val ev = value.toIntOrNull()
                    if (ev == null || ev !in -12..12) rejected += key
                    else accept(key) { next = next.copy(exposureCompensation = ev) }
                }
                "awb" -> {
                    val mode = AwbMode.entries.firstOrNull { it.id == value.lowercase() }
                    if (mode == null) rejected += key
                    else accept(key) { next = next.copy(awbMode = mode) }
                }
                "gainr" -> {
                    val gain = value.toFloatOrNull()
                    if (gain == null) rejected += key
                    else accept(key) { next = next.copy(wbGainR = gain.coerceIn(0.1f, 4f)) }
                }
                "gainb" -> {
                    val gain = value.toFloatOrNull()
                    if (gain == null) rejected += key
                    else accept(key) { next = next.copy(wbGainB = gain.coerceIn(0.1f, 4f)) }
                }
                "focus" -> {
                    val mode = FocusMode.entries.firstOrNull { it.id == value.lowercase() }
                    if (mode == null || (mode == FocusMode.MANUAL && !caps.supportsManualFocus)) {
                        rejected += key
                    } else {
                        accept(key) { next = next.copy(focusMode = mode) }
                    }
                }
                "focusdistance" -> {
                    val distance = value.toFloatOrNull()
                    if (distance == null || !caps.supportsManualFocus) rejected += key
                    else accept(key) { next = next.copy(focusDistance = distance.coerceIn(0f, 20f)) }
                }
                else -> rejected += rawKey
            }
        }

        return Outcome(next, applied, rejected)
    }

    private fun bool(value: String): Boolean? = when (value.lowercase()) {
        "1", "true", "on", "yes" -> true
        "0", "false", "off", "no" -> false
        else -> null
    }

    private val ROTATIONS = setOf(0, 90, 180, 270)
}
