package com.osintgram.webcam

import android.app.Application
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CrashGuard
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.app.SessionManager
import com.osintgram.webcam.profile.ProfileStore

class WebcamApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // First, before anything that could throw: a crash has to be readable
        // on the next launch instead of leaving the phone with "keeps stopping".
        CrashGuard.install(this)
        try {
            DiagnosticsLogger.init(this)
            DiagnosticsLogger.installCrashHandler()
            Prefs.init(this)
            ProfileStore.init(this)
            // Paired devices are loaded from disk here, before any service runs.
            SessionManager.init(this)
            DiagnosticsLogger.setEnabled(Prefs.app.value.diagnosticsEnabled)
            CamController.init(this)
            DiagnosticsLogger.log("app", "started v${BuildConfig.VERSION_NAME}")
        } catch (error: Throwable) {
            // Never let startup bookkeeping kill the app; record and carry on
            // with defaults so the UI can still open and show what happened.
            CrashGuard.record(error)
        }
    }
}
