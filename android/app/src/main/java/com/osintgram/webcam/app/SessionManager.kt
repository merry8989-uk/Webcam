package com.osintgram.webcam.app

import android.content.Context
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.security.PairingManager
import com.osintgram.webcam.security.PrefsSessionStorage
import com.osintgram.webcam.security.RequestAuthorizer
import com.osintgram.webcam.security.SessionStore

/**
 * One owner for pairing and sessions, shared by the service, the API and the UI.
 *
 * Paired devices are remembered on disk, so a PC pairs once. The pairing code
 * only has to be typed again after "Disconnect all", after the seven-day
 * expiry, or when the user turns the code requirement back on.
 */
object SessionManager {

    /** Used before [init] runs, and by tests. */
    private val fallback = SessionStore()

    private var store: SessionStore? = null
    private var pairingManager: PairingManager? = null
    private var requestAuthorizer: RequestAuthorizer? = null

    fun init(context: Context) {
        if (store != null) return
        val created = SessionStore(storage = PrefsSessionStorage(context))
        store = created
        pairingManager = PairingManager()
        requestAuthorizer = RequestAuthorizer(created) {
            // "Same Wi-Fi, no code" mode from Settings.
            !Prefs.app.value.requirePairing
        }
    }

    val sessions: SessionStore
        get() = store ?: fallback

    val pairing: PairingManager
        get() = pairingManager ?: PairingManager().also { pairingManager = it }

    val authorizer: RequestAuthorizer
        get() = requestAuthorizer ?: RequestAuthorizer(sessions).also { requestAuthorizer = it }

    /** The code to show on the phone, creating one if none is live. */
    @Synchronized
    fun codeOrNew(): PairingManager.Code = pairing.active() ?: pairing.issue()

    @Synchronized
    fun newCode(): PairingManager.Code = pairing.issue()

    /** Forgets every paired device and the live code. */
    @Synchronized
    fun reset() {
        sessions.revokeAll()
        pairing.cancel()
    }

    /** Drops only the live code; paired devices stay paired. */
    @Synchronized
    fun forgetCode() {
        pairing.cancel()
    }

    fun pairedCount(): Int = sessions.count()

    fun pairedDevices(): List<SessionStore.Session> = sessions.list()
}
