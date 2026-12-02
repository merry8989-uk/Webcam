package com.osintgram.webcam.app

import com.osintgram.webcam.security.PairingManager
import com.osintgram.webcam.security.RequestAuthorizer
import com.osintgram.webcam.security.SessionStore

/**
 * One owner for pairing and sessions, shared by the service, the API and the UI.
 *
 * Sessions live in memory only: stopping the webcam revokes every device, so a
 * phone that is not streaming cannot be watched by a client that paired
 * yesterday.
 */
object SessionManager {

    val sessions = SessionStore()
    val pairing = PairingManager()
    val authorizer = RequestAuthorizer(sessions)

    /** The code to show on the phone, creating one if none is live. */
    @Synchronized
    fun codeOrNew(): PairingManager.Code = pairing.active() ?: pairing.issue()

    @Synchronized
    fun newCode(): PairingManager.Code = pairing.issue()

    /** Drops every session and the live code. Called when streaming stops. */
    @Synchronized
    fun reset() {
        sessions.revokeAll()
        pairing.cancel()
    }

    fun pairedCount(): Int = sessions.count()

    fun pairedDevices(): List<SessionStore.Session> = sessions.list()
}
