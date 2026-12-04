package com.osintgram.webcam.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingManagerTest {

    private var now = 1_000_000L

    private fun manager(ttl: Long = 60_000L, attempts: Int = 3) =
        PairingManager(clock = { now }, codeTtlMs = ttl, maxAttempts = attempts)

    @Test
    fun `code is six digits and verifies once`() {
        val pairing = manager()
        val code = pairing.issue()

        assertEquals(6, code.value.length)
        assertTrue(code.value.all { it.isDigit() })
        assertEquals(PairingManager.Verdict.OK, pairing.verify(code.value))
        // Single use: the same code cannot pair a second device.
        assertEquals(PairingManager.Verdict.EXPIRED, pairing.verify(code.value))
    }

    @Test
    fun `wrong codes are counted and then locked out`() {
        val pairing = manager(attempts = 3)
        pairing.issue()

        assertEquals(PairingManager.Verdict.WRONG, pairing.verify("000000"))
        assertEquals(PairingManager.Verdict.WRONG, pairing.verify("111111"))
        assertEquals(PairingManager.Verdict.TOO_MANY_ATTEMPTS, pairing.verify("222222"))
        assertEquals(0, pairing.attemptsRemaining())
    }

    @Test
    fun `code expires`() {
        val pairing = manager(ttl = 1_000L)
        val code = pairing.issue()
        now += 1_001L

        assertNull(pairing.active())
        assertEquals(PairingManager.Verdict.EXPIRED, pairing.verify(code.value))
    }

    @Test
    fun `a new code replaces the old one`() {
        val pairing = manager()
        val first = pairing.issue()
        val second = pairing.issue()

        assertNotNull(pairing.active())
        assertEquals(second.value, pairing.active()?.value)
        if (first.value != second.value) {
            assertEquals(PairingManager.Verdict.WRONG, pairing.verify(first.value))
        }
    }
}

class SessionStoreTest {

    private var now = 5_000_000L
    private val store = SessionStore(clock = { now }, ttlMs = 10_000L, maxSessions = 3)

    private class FakeStorage : SessionStorage {
        var saved: List<SessionStore.Session> = emptyList()
        override fun load(): List<SessionStore.Session> = saved
        override fun save(sessions: List<SessionStore.Session>) {
            saved = sessions
        }
    }

    @Test
    fun `paired devices survive a restart`() {
        val storage = FakeStorage()
        val session = SessionStore(clock = { now }, storage = storage).issue("Studio PC")

        val afterRestart = SessionStore(clock = { now }, storage = storage)
        assertNotNull(afterRestart.validate(session.token))
        assertEquals(1, afterRestart.count())
    }

    @Test
    fun `revoking a device clears the stored copy`() {
        val storage = FakeStorage()
        val first = SessionStore(clock = { now }, storage = storage)
        val session = first.issue("PC")
        first.revoke(session.token)

        assertEquals(0, SessionStore(clock = { now }, storage = storage).count())
    }

    @Test
    fun `expired stored devices are not loaded back`() {
        val storage = FakeStorage()
        SessionStore(clock = { now }, ttlMs = 1_000L, storage = storage).issue("PC")
        now += 2_000L

        assertEquals(0, SessionStore(clock = { now }, ttlMs = 1_000L, storage = storage).count())
    }

    @Test
    fun `issued token validates and can be revoked`() {
        val session = store.issue("Studio PC")

        assertEquals("Studio PC", session.deviceName)
        assertNotNull(store.validate(session.token))
        assertTrue(store.revoke(session.token))
        assertNull(store.validate(session.token))
        assertFalse(store.revoke(session.token))
    }

    @Test
    fun `unknown and blank tokens are rejected`() {
        store.issue("PC")
        assertNull(store.validate("not-a-token"))
        assertNull(store.validate(""))
        assertNull(store.validate(null))
    }

    @Test
    fun `expired sessions are pruned`() {
        val session = store.issue("PC")
        now += 10_001L

        assertNull(store.validate(session.token))
        assertEquals(0, store.count())
    }

    @Test
    fun `the oldest session is evicted past the cap`() {
        val first = store.issue("A")
        now += 1
        val second = store.issue("B")
        now += 1
        val third = store.issue("C")
        now += 1
        val fourth = store.issue("D")

        assertEquals(3, store.count())
        assertNull(store.validate(first.token))
        assertNotNull(store.validate(second.token))
        assertNotNull(store.validate(third.token))
        assertNotNull(store.validate(fourth.token))
    }

    @Test
    fun `revoke all clears everything`() {
        store.issue("A")
        store.issue("B")
        store.revokeAll()
        assertEquals(0, store.count())
    }
}

class RequestAuthorizerTest {

    private val sessions = SessionStore()
    private val authorizer = RequestAuthorizer(sessions)

    @Test
    fun `public routes are listed`() {
        assertTrue(RequestAuthorizer.isPublic("/"))
        assertTrue(RequestAuthorizer.isPublic("/health"))
        assertTrue(RequestAuthorizer.isPublic("/api/v2/health"))
        assertFalse(RequestAuthorizer.isPublic("/video"))
        assertFalse(RequestAuthorizer.isPublic("/api/state"))
        assertFalse(RequestAuthorizer.isPublic("/api/v2/camera/settings"))
    }

    @Test
    fun `no token is denied`() {
        val verdict = authorizer.authorize(emptyMap())
        assertTrue(verdict is RequestAuthorizer.Verdict.Denied)
        assertEquals(401, (verdict as RequestAuthorizer.Verdict.Denied).status)
    }

    @Test
    fun `bearer token is accepted`() {
        val session = sessions.issue("PC")
        val verdict = authorizer.authorize(mapOf("authorization" to "Bearer ${session.token}"))
        assertTrue(verdict is RequestAuthorizer.Verdict.Allowed)
    }

    @Test
    fun `cookie token is accepted`() {
        val session = sessions.issue("Browser")
        val verdict = authorizer.authorize(
            mapOf("cookie" to "other=1; ${RequestAuthorizer.COOKIE_NAME}=${session.token}"),
        )
        assertTrue(verdict is RequestAuthorizer.Verdict.Allowed)
    }

    @Test
    fun `wrong token is denied`() {
        sessions.issue("PC")
        val verdict = authorizer.authorize(mapOf("authorization" to "Bearer wrong"))
        assertTrue(verdict is RequestAuthorizer.Verdict.Denied)
    }

    @Test
    fun `anonymous clients are let through when the code is switched off`() {
        val open = RequestAuthorizer(sessions) { true }
        val verdict = open.authorize(emptyMap())

        assertTrue(verdict is RequestAuthorizer.Verdict.Allowed)
        assertNull((verdict as RequestAuthorizer.Verdict.Allowed).session)
    }

    @Test
    fun `a paired device is still identified in open mode`() {
        val open = RequestAuthorizer(sessions) { true }
        val session = sessions.issue("Studio PC")

        val verdict = open.authorize(mapOf("authorization" to "Bearer ${session.token}"))
        assertEquals(
            "Studio PC",
            (verdict as RequestAuthorizer.Verdict.Allowed).session?.deviceName,
        )
    }

    @Test
    fun `closed mode still refuses anonymous clients`() {
        val closed = RequestAuthorizer(sessions) { false }
        assertTrue(closed.authorize(emptyMap()) is RequestAuthorizer.Verdict.Denied)
    }
}
