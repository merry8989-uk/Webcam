package com.osintgram.webcam.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** App-level preferences (appearance, diagnostics, server port). */
data class AppSettings(
    val theme: String = "system",
    val accent: Long = 0xFF4FC3F7,
    val textScale: Float = 1f,
    val diagnosticsEnabled: Boolean = true,
    val notificationsEnabled: Boolean = true,
    val port: Int = 8080,
    /** When false, any device on the LAN can watch without a pairing code. */
    val requirePairing: Boolean = true,
)

/**
 * Storage for every setting.
 *
 * SharedPreferences rather than DataStore on purpose: this is a dozen
 * primitives that must be readable synchronously when the camera service
 * starts, and the platform API does that with no extra dependency.
 */
object Prefs {

    private const val FILE = "webcam_prefs"
    private const val KEY_THEME = "theme"
    private const val KEY_ACCENT = "accent"
    private const val KEY_TEXT_SCALE = "text_scale"
    private const val KEY_DIAGNOSTICS = "diagnostics"
    private const val KEY_NOTIFICATIONS = "notifications"
    private const val KEY_PORT = "port"
    private const val KEY_REQUIRE_PAIRING = "require_pairing"

    @Volatile
    private var sp: SharedPreferences? = null

    private val _app = MutableStateFlow(AppSettings())
    val app: StateFlow<AppSettings> = _app

    fun init(context: Context) {
        if (sp != null) return
        val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        sp = p
        _app.value = AppSettings(
            theme = p.getString(KEY_THEME, "system") ?: "system",
            accent = p.getLong(KEY_ACCENT, 0xFF4FC3F7),
            textScale = p.getFloat(KEY_TEXT_SCALE, 1f),
            diagnosticsEnabled = p.getBoolean(KEY_DIAGNOSTICS, true),
            notificationsEnabled = p.getBoolean(KEY_NOTIFICATIONS, true),
            port = p.getInt(KEY_PORT, 8080),
            requirePairing = p.getBoolean(KEY_REQUIRE_PAIRING, true),
        )
    }

    private fun edit(block: (SharedPreferences.Editor) -> Unit) {
        val p = sp ?: return
        val editor = p.edit()
        block(editor)
        editor.apply()
    }

    fun setTheme(value: String) {
        _app.value = _app.value.copy(theme = value)
        edit { it.putString(KEY_THEME, value) }
    }

    fun setAccent(value: Long) {
        _app.value = _app.value.copy(accent = value)
        edit { it.putLong(KEY_ACCENT, value) }
    }

    fun setTextScale(value: Float) {
        _app.value = _app.value.copy(textScale = value)
        edit { it.putFloat(KEY_TEXT_SCALE, value) }
    }

    fun setDiagnosticsEnabled(value: Boolean) {
        _app.value = _app.value.copy(diagnosticsEnabled = value)
        edit { it.putBoolean(KEY_DIAGNOSTICS, value) }
    }

    fun setNotificationsEnabled(value: Boolean) {
        _app.value = _app.value.copy(notificationsEnabled = value)
        edit { it.putBoolean(KEY_NOTIFICATIONS, value) }
    }

    fun setPort(value: Int) {
        _app.value = _app.value.copy(port = value)
        edit { it.putInt(KEY_PORT, value) }
    }

    fun setRequirePairing(value: Boolean) {
        _app.value = _app.value.copy(requirePairing = value)
        edit { it.putBoolean(KEY_REQUIRE_PAIRING, value) }
    }

    fun reset() {
        edit { it.clear() }
        _app.value = AppSettings()
    }

    /** The subset of [CamSettings] that survives an app restart. */
    fun loadCamDefaults(): CamSettings = CamSettings(
        lens = Lens.from(sp?.getString("cam_lens", null)),
        resolution = ResolutionPreset.from(sp?.getString("cam_resolution", null)),
        fps = sp?.getInt("cam_fps", 30) ?: 30,
        quality = sp?.getInt("cam_quality", 80) ?: 80,
        mirror = sp?.getBoolean("cam_mirror", false) ?: false,
        audioEnabled = sp?.getBoolean("cam_audio", true) ?: true,
        rotation = sp?.getInt("cam_rotation", 0) ?: 0,
        greenScreen = sp?.getBoolean("cam_green", false) ?: false,
        greenThreshold = sp?.getInt("cam_green_threshold", 45) ?: 45,
        backgroundColor = sp?.getLong("cam_background_color", 0xFF101014) ?: 0xFF101014,
        backgroundImageUri = sp?.getString("cam_background_image", "") ?: "",
        grid = sp?.getBoolean("cam_grid", false) ?: false,
    )

    fun saveCamDefaults(s: CamSettings) = edit {
        it.putString("cam_lens", s.lens.id)
        it.putString("cam_resolution", s.resolution.id)
        it.putInt("cam_fps", s.fps)
        it.putInt("cam_quality", s.quality)
        it.putBoolean("cam_mirror", s.mirror)
        it.putBoolean("cam_audio", s.audioEnabled)
        it.putInt("cam_rotation", s.rotation)
        it.putBoolean("cam_green", s.greenScreen)
        it.putInt("cam_green_threshold", s.greenThreshold)
        it.putLong("cam_background_color", s.backgroundColor)
        it.putString("cam_background_image", s.backgroundImageUri)
        it.putBoolean("cam_grid", s.grid)
    }
}
