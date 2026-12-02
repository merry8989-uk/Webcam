package com.osintgram.webcam.core

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The single source of truth for camera settings and live state.
 *
 * The UI, the web control panel and the camera service all read and write
 * here, so a slider moved on the PC shows up on the phone immediately.
 */
object CamController {

    private val _settings = MutableStateFlow(CamSettings())
    val settings: StateFlow<CamSettings> = _settings

    private val _state = MutableStateFlow(CamState())
    val state: StateFlow<CamState> = _state

    fun init(context: Context) {
        Prefs.init(context)
        _settings.value = Prefs.loadCamDefaults()
        _state.value = _state.value.copy(
            port = Prefs.app.value.port,
            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            android = "Android ${Build.VERSION.RELEASE}",
        )
    }

    /** Applies a settings change everywhere and persists the durable part. */
    fun update(transform: (CamSettings) -> CamSettings) {
        val old = _settings.value
        val new = transform(old)
        if (new == old) return
        _settings.value = new
        Prefs.saveCamDefaults(new)
    }

    fun updateState(transform: (CamState) -> CamState) {
        _state.value = transform(_state.value)
    }

    fun currentUrl(): String = _state.value.url
}
