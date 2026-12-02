package com.osintgram.webcam.profile

import android.content.Context
import android.content.SharedPreferences
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.SettingsValidator
import org.json.JSONArray
import org.json.JSONObject

/**
 * A named bundle of camera settings. Presets cover the common jobs; the user
 * can also save the current setup under their own name.
 */
data class CameraProfile(val name: String, val values: Map<String, String>) {

    fun toJson(): JSONObject {
        val body = JSONObject()
        for ((key, value) in values) body.put(key, value)
        return JSONObject().put("name", name).put("values", body)
    }

    companion object {
        fun fromJson(json: JSONObject): CameraProfile? {
            val name = json.optString("name").takeIf { it.isNotBlank() } ?: return null
            val body = json.optJSONObject("values") ?: return null
            val values = LinkedHashMap<String, String>()
            for (key in body.keys()) values[key] = body.optString(key)
            return CameraProfile(name, values)
        }
    }
}

/**
 * Presets plus the user's saved profiles, stored as JSON in preferences so
 * they survive a restart. Validation goes through [SettingsValidator], the
 * same path the API uses, so a preset cannot set something the camera rejects.
 */
object ProfileStore {

    private const val FILE = "camera_profiles"
    private const val KEY = "saved"

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun presets(): List<CameraProfile> = listOf(
        CameraProfile(
            "Meeting",
            mapOf(
                "resolution" to "720p", "fps" to "30", "quality" to "75",
                "mirror" to "1", "lens" to "front", "audio" to "1",
            ),
        ),
        CameraProfile(
            "Streaming",
            mapOf("resolution" to "1080p", "fps" to "30", "quality" to "85", "lens" to "back"),
        ),
        CameraProfile(
            "Low light",
            mapOf(
                "resolution" to "720p", "fps" to "24", "quality" to "70",
                "manual" to "1", "iso" to "1600",
            ),
        ),
        CameraProfile(
            "4K detail",
            mapOf("resolution" to "2160p", "fps" to "30", "quality" to "90"),
        ),
    )

    fun saved(): List<CameraProfile> {
        val raw = prefs?.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                CameraProfile.fromJson(array.optJSONObject(index) ?: return@mapNotNull null)
            }
        }.getOrDefault(emptyList())
    }

    /** Adds or replaces a saved profile with the same name. */
    fun save(profile: CameraProfile): List<CameraProfile> {
        val current = saved().filterNot { it.name.equals(profile.name, ignoreCase = true) }
        val updated = current + profile
        write(updated)
        return updated
    }

    fun delete(name: String): List<CameraProfile> {
        val updated = saved().filterNot { it.name == name }
        write(updated)
        return updated
    }

    private fun write(profiles: List<CameraProfile>) {
        val array = JSONArray()
        profiles.forEach { array.put(it.toJson()) }
        prefs?.edit()?.putString(KEY, array.toString())?.apply()
    }

    /** Applies a profile to the live camera and returns what was rejected. */
    fun apply(profile: CameraProfile): SettingsValidator.Outcome {
        val outcome = SettingsValidator.apply(CamController.settings.value, profile.values)
        if (outcome.changed) CamController.update { outcome.settings }
        return outcome
    }

    /** Captures the settings worth saving from the current session. */
    fun current(name: String): CameraProfile {
        val live = CamController.settings.value
        return CameraProfile(
            name,
            mapOf(
                "resolution" to live.resolution.id,
                "fps" to live.fps.toString(),
                "quality" to live.quality.toString(),
                "mirror" to if (live.mirror) "1" else "0",
                "lens" to live.lens.id,
                "rotation" to live.rotation.toString(),
                "awb" to live.awbMode.id,
                "focus" to live.focusMode.id,
                "audio" to if (live.audioEnabled) "1" else "0",
            ),
        )
    }
}
