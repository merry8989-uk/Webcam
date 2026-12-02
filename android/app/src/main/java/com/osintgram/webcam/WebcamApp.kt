package com.osintgram.webcam

import android.app.Application
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.Prefs

class WebcamApp : Application() {

    override fun onCreate() {
        super.onCreate()
        DiagnosticsLogger.init(this)
        DiagnosticsLogger.installCrashHandler()
        Prefs.init(this)
        DiagnosticsLogger.setEnabled(Prefs.app.value.diagnosticsEnabled)
        CamController.init(this)
        DiagnosticsLogger.log("app", "started v${BuildConfig.VERSION_NAME}")
    }
}
