package com.osintgram.webcam.security

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Keeps paired devices in preferences so a PC pairs once and reconnects by
 * itself after that.
 *
 * The tokens are private to the app (not readable by other apps without root),
 * but they are not hardware-backed: a rooted phone can read them. The Devices
 * tab can revoke any of them at any time.
 */
class PrefsSessionStorage(context: Context) : SessionStorage {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): List<SessionStore.Session> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val token = item.optString("token")
                if (token.isBlank()) return@mapNotNull null
                SessionStore.Session(
                    token = token,
                    deviceName = item.optString("device", "Device"),
                    createdAt = item.optLong("createdAt"),
                    lastSeenAt = item.optLong("lastSeenAt"),
                    expiresAt = item.optLong("expiresAt"),
                )
            }
        }.getOrDefault(emptyList())
    }

    override fun save(sessions: List<SessionStore.Session>) {
        val array = JSONArray()
        sessions.forEach { session ->
            array.put(
                JSONObject()
                    .put("token", session.token)
                    .put("device", session.deviceName)
                    .put("createdAt", session.createdAt)
                    .put("lastSeenAt", session.lastSeenAt)
                    .put("expiresAt", session.expiresAt),
            )
        }
        prefs.edit().putString(KEY, array.toString()).apply()
    }

    private companion object {
        const val FILE = "webcam_sessions"
        const val KEY = "sessions"
    }
}
