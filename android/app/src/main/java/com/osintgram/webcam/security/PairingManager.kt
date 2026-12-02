package com.osintgram.webcam.security

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Short-lived pairing codes.
 *
 * The phone owner reads the code off the phone and types it on the PC, so a
 * device that is merely on the same network cannot pair itself. A code is
 * single-use, expires, and dies after [maxAttempts] wrong guesses.
 */
class PairingManager(
    private val clock: () -> Long = System::currentTimeMillis,
    private val codeTtlMs: Long = DEFAULT_TTL_MS,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    private val random: SecureRandom = SecureRandom(),
) {

    data class Code(val value: String, val expiresAt: Long)

    enum class Verdict { OK, WRONG, EXPIRED, TOO_MANY_ATTEMPTS }

    private var code: Code? = null
    private var attemptsLeft: Int = maxAttempts

    /** Creates a new code and invalidates any previous one. */
    @Synchronized
    fun issue(): Code {
        val fresh = Code(generate(), clock() + codeTtlMs)
        code = fresh
        attemptsLeft = maxAttempts
        return fresh
    }

    /** The code that is still valid right now, or null. */
    @Synchronized
    fun active(): Code? {
        val current = code ?: return null
        if (clock() >= current.expiresAt) {
            code = null
            return null
        }
        return current
    }

    /**
     * Checks a submitted code. On success the code is consumed, so replaying it
     * does nothing.
     */
    @Synchronized
    fun verify(candidate: String): Verdict {
        val current = active() ?: return Verdict.EXPIRED
        if (attemptsLeft <= 0) return Verdict.TOO_MANY_ATTEMPTS

        val submitted = candidate.trim()
        val matches = MessageDigest.isEqual(
            current.value.toByteArray(Charsets.UTF_8),
            submitted.toByteArray(Charsets.UTF_8),
        )
        if (matches) {
            code = null
            attemptsLeft = 0
            return Verdict.OK
        }

        attemptsLeft -= 1
        return if (attemptsLeft <= 0) Verdict.TOO_MANY_ATTEMPTS else Verdict.WRONG
    }

    @Synchronized
    fun cancel() {
        code = null
    }

    @Synchronized
    fun attemptsRemaining(): Int = attemptsLeft

    private fun generate(): String {
        val digits = StringBuilder(CODE_LENGTH)
        repeat(CODE_LENGTH) { digits.append(random.nextInt(10)) }
        return digits.toString()
    }

    companion object {
        const val CODE_LENGTH = 6
        const val DEFAULT_TTL_MS = 120_000L
        const val DEFAULT_MAX_ATTEMPTS = 5
    }
}
