package com.osintgram.webcam.core

/** Live state of the server and the camera, shown in the UI and the web panel. */
data class CamState(
    val running: Boolean = false,
    val error: String? = null,
    /** Size of the frames actually being encoded (may differ from the preset). */
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    val videoClients: Int = 0,
    val audioClients: Int = 0,
    val maxZoom: Float = 1f,
    val minIso: Int = 50,
    val maxIso: Int = 3200,
    val minExposureNs: Long = 1_000L,
    val maxExposureNs: Long = 100_000_000L,
    val port: Int = 8080,
    val ip: String = "",
    val device: String = "",
    val android: String = "",
    val startedAt: Long = 0L,
    val audioActive: Boolean = false,
    /** 0..1 microphone level, for the meter in the UI. */
    val audioLevel: Float = 0f,
    /** Devices currently paired to this session. */
    val pairedDevices: Int = 0,
    /** Frames the encoder skipped because the frame-rate cap was reached. */
    val droppedFrames: Long = 0L,
) {
    val url: String get() = if (ip.isBlank()) "http://<phone-ip>:$port" else "http://$ip:$port"
}
