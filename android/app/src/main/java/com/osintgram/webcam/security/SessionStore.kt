package com.osintgram.webcam.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Somewhere to keep paired devices between runs.
 *
 * The store itself stays free of Android types so it can be unit tested; the
 * app supplies a preference-backed implementation.
 */
interface SessionStorage {
    fun load(): List<SessionStore.Session>
    fun save(sessions: List<SessionStore.Session>)
}

/**
 * Paired devices and their session tokens.
 *
 * A device pairs once and stays paired: with a [storage] the tokens survive a
 * restart, so the code only has to be typed the first time. Tokens are 32
 * random bytes, compared in constant time, and expire after [ttlMs].
 */
class SessionStore(
    private val clock: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxSessions: Int = DEFAULT_MAX_SESSIONS,
    private val random: SecureRandom = SecureRandom(),
    private val storage: SessionStorage? = null,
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

    init {
        val now = clock()
        storage?.load()?.forEach { session ->
            if (!session.isExpired(now) && sessions.size < maxSessions) {
                sessions[session.token] = session
            }
        }
    }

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
        persist()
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
        // lastSeen stays in memory: writing it on every request would hammer
        // the disk for no benefit.
        val refreshed = found.copy(lastSeenAt = now)
        sessions[refreshed.token] = refreshed
        return refreshed
    }

    @Synchronized
    fun revoke(token: String): Boolean {
        val removed = sessions.remove(token) != null
        if (removed) persist()
        return removed
    }

    @Synchronized
    fun revokeAll() {
        sessions.clear()
        persist()
    }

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
        val before = sessions.size
        sessions.entries.removeAll { it.value.isExpired(now) }
        if (sessions.size != before) persist()
    }

    private fun persist() {
        storage?.save(sessions.values.toList())
    }

    private fun newToken(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    companion object {
        /** A week: long enough that pairing is a one-time thing, short enough to age out. */
        const val DEFAULT_TTL_MS = 7L * 24 * 60 * 60 * 1000
        const val DEFAULT_MAX_SESSIONS = 8
    }
}
