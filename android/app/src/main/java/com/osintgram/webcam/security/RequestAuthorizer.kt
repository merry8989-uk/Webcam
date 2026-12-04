package com.osintgram.webcam.security

/**
 * Decides whether a request may touch a protected route.
 *
 * Public: the control page itself and a non-sensitive health check. Everything
 * else — video, audio, snapshots, state and every control route — needs a
 * session, whether it arrives as `Authorization: Bearer <token>` (scripts,
 * Windows/Rust receiver) or as the `ww_session` cookie (the browser, which
 * cannot set headers on an `<img>` stream).
 *
 * [allowAnonymous] is the "same Wi-Fi, no code" mode the user can switch on:
 * when it returns true, a request with no session is let through as an
 * anonymous client. It is a deliberate trade of security for convenience and
 * the app says so next to the switch.
 */
class RequestAuthorizer(
    private val sessions: SessionStore,
    private val allowAnonymous: () -> Boolean = { false },
) {

    sealed interface Verdict {
        data class Allowed(val session: SessionStore.Session?) : Verdict
        data class Denied(val status: Int, val code: String, val message: String) : Verdict
    }

    fun authorize(headers: Map<String, String>): Verdict {
        val token = bearerToken(headers) ?: cookieToken(headers)
        val session = sessions.validate(token)
        if (session != null) return Verdict.Allowed(session)
        if (allowAnonymous()) return Verdict.Allowed(null)
        return Verdict.Denied(
            status = 401,
            code = "UNAUTHORIZED",
            message = "Pair this device with the code shown on the phone.",
        )
    }

    fun bearerToken(headers: Map<String, String>): String? {
        val raw = headers["authorization"]?.trim() ?: return null
        if (!raw.startsWith("Bearer ", ignoreCase = true)) return null
        return raw.substring(7).trim().ifEmpty { null }
    }

    fun cookieToken(headers: Map<String, String>): String? {
        val cookie = headers["cookie"] ?: return null
        for (part in cookie.split(';')) {
            val trimmed = part.trim()
            if (!trimmed.startsWith("$COOKIE_NAME=")) continue
            return trimmed.substring(COOKIE_NAME.length + 1).ifEmpty { null }
        }
        return null
    }

    companion object {
        const val COOKIE_NAME = "ww_session"

        /** Routes that are safe without a session. */
        private val PUBLIC_PATHS = setOf(
            "/",
            "/index.html",
            "/control",
            "/favicon.ico",
            "/health",
            "/api/v2/health",
            // Pairing is how a device earns a session, so it cannot require one.
            "/api/v2/pair",
        )

        fun isPublic(path: String): Boolean = path in PUBLIC_PATHS
    }
}
