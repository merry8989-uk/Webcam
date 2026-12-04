package com.osintgram.webcam.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.osintgram.webcam.core.Intents

/**
 * The developer's profile and contact details, in one place. Change them here
 * and they change everywhere.
 */
object Contact {

    const val DEVELOPER_NAME = "Amit Gupta"
    const val DEVELOPER_TAGLINE = "Apps, tools and experiments"
    const val INITIALS = "AG"

    const val EMAIL = "br19shc39@gmail.com"
    const val INSTAGRAM_HANDLE = "osintgram_io"
    const val INSTAGRAM_URL = "https://instagram.com/osintgram_io"
    const val REPO_URL = "https://github.com/merry8989-uk/Webcam"

    /** Opens Instagram — the app if installed, else the browser. */
    fun openInstagram(context: Context) {
        Intents.launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(INSTAGRAM_URL)))
    }

    /** Opens the user's mail app, addressed to the developer. */
    fun sendEmail(context: Context, subject: String = "Wireless Webcam feedback") {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_EMAIL, arrayOf(EMAIL))
            putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        Intents.launch(context, intent)
    }
}
