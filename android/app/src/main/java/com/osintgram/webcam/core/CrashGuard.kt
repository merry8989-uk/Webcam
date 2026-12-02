package com.osintgram.webcam.core

import android.content.Context
import android.os.Build
import com.osintgram.webcam.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps the last uncaught exception on disk so a crash can be reported from the
 * phone itself — no PC, no adb. The next launch shows it as plain text instead
 * of starting the normal UI, which is the only way to read the trace when the
 * app dies before it can draw anything.
 */
object CrashGuard {

    private const val FILE_NAME = "last_crash.txt"

    @Volatile
    private var file: File? = null

    /** Call once, first thing in Application.onCreate. */
    fun install(context: Context) {
        file = File(context.filesDir, FILE_NAME)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            record(error)
            previous?.uncaughtException(thread, error)
        }
    }

    /** Writes the trace, overwriting whatever was there. */
    fun record(error: Throwable) {
        val target = file ?: return
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val text = buildString {
            appendLine("Wireless Webcam crash report")
            appendLine("Time:    $stamp")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine(
                "Device:  ${Build.MANUFACTURER} ${Build.MODEL}, " +
                    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            )
            appendLine()
            appendLine("${error.javaClass.name}: ${error.message}")
            appendLine()
            append(error.stackTraceToString())
            var cause = error.cause
            var depth = 0
            while (cause != null && depth < 5) {
                appendLine()
                appendLine("Caused by: ${cause.javaClass.name}: ${cause.message}")
                append(cause.stackTraceToString())
                cause = cause.cause
                depth++
            }
        }
        runCatching { target.writeText(text) }
    }

    /** The last recorded crash, or null when the app has not crashed. */
    fun last(): String? = file
        ?.takeIf { it.exists() && it.length() > 0 }
        ?.let { runCatching { it.readText() }.getOrNull() }

    fun clear() {
        runCatching { file?.delete() }
    }
}
