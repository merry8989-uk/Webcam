package com.osintgram.webcam.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.osintgram.webcam.app.SessionManager
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.security.SessionStore
import kotlinx.coroutines.delay

/**
 * Who is allowed to watch, and how to let a new device in.
 *
 * Every device here holds a session token; revoking one closes its streams on
 * the next request. Stopping the webcam revokes them all.
 */
@Composable
fun DevicesScreen() {
    val context = LocalContext.current
    val state by CamController.state.collectAsState()
    var sessions by remember { mutableStateOf<List<SessionStore.Session>>(emptyList()) }
    var code by remember { mutableStateOf(SessionManager.codeOrNew()) }
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            sessions = SessionManager.pairedDevices()
            code = SessionManager.codeOrNew()
            clock = System.currentTimeMillis()
            delay(1_000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionTitle(
            "Pair a device",
            "Type this code in the browser page, or send it with the Windows receiver",
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(Modifier.padding(16.dp)) {
                if (state.running) {
                    Text(
                        code.value.chunked(3).joinToString(" "),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        "Expires in ${((code.expiresAt - clock) / 1000).coerceAtLeast(0)}s  •  " +
                            "${SessionManager.pairing.attemptsRemaining()} attempts left",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row {
                        TextButton(onClick = { code = SessionManager.newCode() }) {
                            Text("New code")
                        }
                        TextButton(onClick = { copy(context, code.value) }) {
                            Text("Copy code")
                        }
                        TextButton(onClick = { copy(context, state.url) }) {
                            Text("Copy address")
                        }
                    }
                } else {
                    Text(
                        "Start the webcam on the Camera tab to generate a pairing code.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }

        Text(
            "Address: ${state.url}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "On the PC: open the address, type the code, and the page connects. " +
                "The Windows receiver asks for the same code.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider()

        SectionTitle("Paired devices", "${sessions.size} of 8 slots used")

        if (sessions.isEmpty()) {
            Text(
                "No device is paired right now.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            sessions.forEach { session ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(session.deviceName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "seen ${ago(clock, session.lastSeenAt)}  •  " +
                                "expires in ${((session.expiresAt - clock) / 60_000).coerceAtLeast(0)} min",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = {
                        SessionManager.sessions.revoke(session.token)
                        sessions = SessionManager.pairedDevices()
                    }) { Text("Revoke") }
                }
            }
            OutlinedButton(
                onClick = {
                    SessionManager.sessions.revokeAll()
                    sessions = SessionManager.pairedDevices()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Disconnect all devices") }
        }

        HorizontalDivider()

        SectionTitle("How access works")
        Text(
            "A device pairs once with the code and then reconnects by itself for " +
                "seven days. Video, audio, snapshots and every control route need " +
                "that session. Revoking a device logs it out immediately, and " +
                "\"Disconnect all\" clears every one. Tokens never appear in a URL.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "In Settings you can turn the code off entirely: then any device on " +
                "this Wi-Fi can connect straight away, like the first version.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun ago(now: Long, then: Long): String {
    val seconds = ((now - then) / 1000).coerceAtLeast(0)
    return when {
        seconds < 5 -> "just now"
        seconds < 60 -> "${seconds}s ago"
        seconds < 3600 -> "${seconds / 60}m ago"
        else -> "${seconds / 3600}h ago"
    }
}

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Wireless Webcam", text))
}
