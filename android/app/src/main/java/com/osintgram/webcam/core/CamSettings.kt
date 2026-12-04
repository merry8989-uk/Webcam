package com.osintgram.webcam.core

/** Which physical camera to stream. */
enum class Lens(val id: String, val label: String) {
    BACK("back", "Back"),
    FRONT("front", "Front");

    companion object {
        fun from(id: String?): Lens = entries.firstOrNull { it.id == id } ?: BACK
    }
}

/**
 * Capture resolution. AUTO lets CameraX pick the best size the sensor offers;
 * the fixed presets ask for an exact size and fall back to the closest one the
 * device supports, so 4K is offered only where the sensor can do it.
 */
enum class ResolutionPreset(val id: String, val label: String, val width: Int, val height: Int) {
    AUTO("auto", "Auto", 0, 0),
    HD("720p", "720p", 1280, 720),
    FHD("1080p", "1080p", 1920, 1080),
    QHD("1440p", "1440p", 2560, 1440),
    UHD("2160p", "4K", 3840, 2160);

    companion object {
        fun from(id: String?): ResolutionPreset = entries.firstOrNull { it.id == id } ?: FHD
    }
}

/** Auto white balance presets, plus MANUAL for the R/B gain sliders. */
enum class AwbMode(val id: String, val label: String) {
    AUTO("auto", "Auto"),
    INCANDESCENT("incandescent", "Incandescent"),
    FLUORESCENT("fluorescent", "Fluorescent"),
    DAYLIGHT("daylight", "Daylight"),
    CLOUDY("cloudy", "Cloudy"),
    SHADE("shade", "Shade"),
    MANUAL("manual", "Manual gains");

    companion object {
        fun from(id: String?): AwbMode = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class FocusMode(val id: String, val label: String) {
    CONTINUOUS("continuous", "Continuous"),
    AUTO("auto", "Auto"),
    MANUAL("manual", "Manual");

    companion object {
        fun from(id: String?): FocusMode = entries.firstOrNull { it.id == id } ?: CONTINUOUS
    }
}

/**
 * Everything that controls the picture. The durable subset (lens, resolution,
 * fps, quality, mirror, audio) is persisted by [Prefs]; zoom, torch, ISO,
 * exposure, white balance and focus reset to safe defaults on every start.
 */
data class CamSettings(
    val lens: Lens = Lens.BACK,
    val resolution: ResolutionPreset = ResolutionPreset.FHD,
    val fps: Int = 30,
    val quality: Int = 80,
    val mirror: Boolean = false,
    /** Extra rotation in degrees on top of the sensor orientation: 0/90/180/270. */
    val rotation: Int = 0,
    val zoom: Float = 1f,
    val torch: Boolean = false,
    val manualExposure: Boolean = false,
    /** ISO sensitivity. Ignored unless [manualExposure] is on. */
    val iso: Int = 400,
    /** Exposure time in nanoseconds. Ignored unless [manualExposure] is on. */
    val exposureNs: Long = 16_666_666L,
    /** EV compensation for the automatic exposure mode, in thirds of a stop. */
    val exposureCompensation: Int = 0,
    val awbMode: AwbMode = AwbMode.AUTO,
    val wbGainR: Float = 1f,
    val wbGainB: Float = 1f,
    val focusMode: FocusMode = FocusMode.CONTINUOUS,
    /** Focus distance in dioptres, used when [focusMode] is MANUAL. */
    val focusDistance: Float = 0f,
    val audioEnabled: Boolean = true,
    val audioGain: Float = 1f,

    // ---- green screen -----------------------------------------------------
    /** Replace the background behind the subject (needs a green backdrop). */
    val greenScreen: Boolean = false,
    /** How strictly a pixel counts as background, 20..120. */
    val greenThreshold: Int = 45,
    /** Flat colour used where the background was keyed out. */
    val backgroundColor: Long = 0xFF101014,
    /** A picked image to put behind the subject instead of a flat colour. */
    val backgroundImageUri: String = "",

    // ---- preview helpers (not part of the stream) -------------------------
    val grid: Boolean = false,
)
