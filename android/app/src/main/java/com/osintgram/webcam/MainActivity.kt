package com.osintgram.webcam

import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.osintgram.webcam.core.CrashGuard
import com.osintgram.webcam.ui.AppRoot
import com.osintgram.webcam.ui.theme.WebcamTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // If the previous launch died, show what killed it instead of starting
        // the normal UI — a plain View, so nothing that could crash again runs.
        CrashGuard.last()?.let {
            showCrashReport(it)
            return
        }

        enableEdgeToEdge()
        enterImmersiveMode()

        try {
            setContent {
                WebcamTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        AppRoot()
                    }
                }
            }
        } catch (error: Throwable) {
            CrashGuard.record(error)
            showCrashReport(error.stackTraceToString())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Re-hide the bars whenever focus returns: full-screen by default.
        if (hasFocus) enterImmersiveMode()
    }

    /** Hides the status and navigation bars; a swipe reveals them transiently. */
    private fun enterImmersiveMode() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /**
     * Renders the crash text with platform views only, so it works even when
     * Compose is the thing that is broken. Long-press the text to copy it.
     */
    private fun showCrashReport(report: String) {
        val padding = (16 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding * 3, padding, padding)
        }

        column.addView(
            TextView(this).apply {
                text = getString(R.string.crash_title)
                textSize = 20f
                setPadding(0, 0, 0, padding)
            },
        )
        column.addView(
            TextView(this).apply {
                text = getString(R.string.crash_hint)
                textSize = 13f
                setPadding(0, 0, 0, padding)
            },
        )
        column.addView(
            TextView(this).apply {
                text = report
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(0, 0, 0, padding)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        column.addView(
            Button(this).apply {
                text = getString(R.string.crash_retry)
                setOnClickListener {
                    CrashGuard.clear()
                    recreate()
                }
            },
        )

        setContentView(
            ScrollView(this).apply {
                addView(column, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            },
        )
    }
}
