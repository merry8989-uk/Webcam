package com.osintgram.webcam.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Paired devices and their session tokens.
 *
 * Tokens are 32 random bytes, compared in constant time, expire after
 * [ttlMs], and can be revoked one by one or all at once. Nothing here is
 * persisted: a restart of the service ends every session, which is the safe
 * default for a camera.
 */
class SessionStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxSessions: Int = DEFAULT_MAX_SESSIONS,
    private val random: SecureRandom = SecureRandom(),
) {

    data class Session(
        val token: String,
        val deviceName: String,
        val createdAt: Long,
        val lastSeenAt: Long,
        val expiresAt: Long,
    ) {
        fun isExpired(now: Long): Boolean = now >= expiresAt
    }

    private val sessions = LinkedHashMap<String, Session>()

    @Synchronized
    fun issue(deviceName: String): Session {
        prune()
        while (sessions.size >= maxSessions) {
            val oldest = sessions.entries.minByOrNull { it.value.lastSeenAt } ?: break
            sessions.remove(oldest.key)
        }
        val token = newToken()
        val now = clock()
        val session = Session(
            token = token,
            deviceName = deviceName.trim().take(48).ifBlank { "Unknown device" },
            createdAt = now,
            lastSeenAt = now,
            expiresAt = now + ttlMs,
        )
        sessions[token] = session
        return session
    }

    /** Returns the live session for [token], or null. Touches lastSeenAt. */
    @Synchronized
    fun validate(token: String?): Session? {
        if (token.isNullOrBlank()) return null
        val now = clock()
        prune()

        // Compare against every live token in constant time so the lookup does
        // not leak which prefix matched.
        var match: Session? = null
        for (session in sessions.values) {
            if (MessageDigest.isEqual(
                    session.token.toByteArray(Charsets.UTF_8),
                    token.toByteArray(Charsets.UTF_8),
                )
            ) {
                match = session
            }
        }
        val found = match ?: return null
        val refreshed = found.copy(lastSeenAt = now)
        sessions[refreshed.token] = refreshed
        return refreshed
    }

    @Synchronized
    fun revoke(token: String): Boolean = sessions.remove(token) != null

    @Synchronized
    fun revokeAll() = sessions.clear()

    @Synchronized
    fun list(): List<Session> {
        prune()
        return sessions.values.sortedByDescending { it.lastSeenAt }
    }

    @Synchronized
    fun count(): Int {
        prune()
        return sessions.size
    }

    @Synchronized
    fun prune() {
        val now = clock()
        sessions.entries.removeAll { it.value.isExpired(now) }
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        const val DEFAULT_TTL_MS = 12 * 60 * 60 * 1000L
        const val DEFAULT_MAX_SESSIONS = 8
    }
}
