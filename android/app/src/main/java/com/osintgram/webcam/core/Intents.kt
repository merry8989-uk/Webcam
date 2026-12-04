package com.osintgram.webcam.core

import android.content.Context
import android.content.Intent

/**
 * Starts an activity from any context.
 *
 * The diagnostics exporter, the updater and the contact links all run with the
 * application context, and Android refuses `startActivity()` from a context
 * that is not an activity without `FLAG_ACTIVITY_NEW_TASK` — a crash that only
 * appears when a user actually taps the button. One helper, so the flag cannot
 * be forgotten at a new call site.
 */
object Intents {

    /** Adds the required flags and swallows the "no app can handle this" case. */
    fun launch(context: Context, intent: Intent): Boolean = runCatching {
        context.startActivity(
            intent.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
        )
    }.isSuccess

    /** Opens the system share sheet for [target]. */
    fun share(context: Context, target: Intent, title: String): Boolean =
        launch(context, Intent.createChooser(target, title))
}
