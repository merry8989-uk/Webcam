package com.osintgram.webcam.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.osintgram.webcam.app.SessionManager
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.Intents
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.diagnostics.DiagnosticsSection
import com.osintgram.webcam.svc.WebcamService

private val accents = listOf(
    0xFF4FC3F7, 0xFF4ADE80, 0xFFFFB74D, 0xFFF472B6, 0xFFA78BFA, 0xFFE8EDF6,
)

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val app by Prefs.app.collectAsState()
    val state by CamController.state.collectAsState()
    var portText by remember { mutableStateOf(app.port.toString()) }
    var portMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {

        // ---------------- Appearance ----------------
        SectionTitle("Appearance")
        FieldLabel("Theme")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { pair ->
                FilterChip(
                    selected = app.theme == pair.first,
                    onClick = { Prefs.setTheme(pair.first) },
                    label = { Text(pair.second) },
                )
            }
        }
        FieldLabel("Accent colour")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            accents.forEach { value ->
                val selected = app.accent == value
                Box(
                    modifier = Modifier
                        .size(if (selected) 34.dp else 28.dp)
                        .clip(CircleShape)
                        .background(Color(value))
                        .clickable { Prefs.setAccent(value) },
                )
            }
        }
        FieldLabel("Text size  ${"%.2f".format(app.textScale)}x")
        Slider(
            value = app.textScale,
            onValueChange = { Prefs.setTextScale(it) },
            valueRange = 0.85f..1.3f,
        )

        HorizontalDivider()

        // ---------------- Network ----------------
        SectionTitle("Network", "The phone is the server")
        FieldLabel("Server port")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = portText,
                onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                modifier = Modifier.width(130.dp),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.width(10.dp))
            Button(onClick = {
                val parsed = portText.toIntOrNull()
                if (parsed == null || parsed !in 1024..65535) {
                    portMessage = "Use a port between 1024 and 65535"
                } else {
                    val wasRunning = WebcamService.isRunning
                    Prefs.setPort(parsed)
                    CamController.updateState { it.copy(port = parsed) }
                    if (wasRunning) {
                        WebcamService.stop(context)
                        Handler(Looper.getMainLooper()).postDelayed(
                            { WebcamService.start(context) }, 700,
                        )
                        portMessage = "Restarting on port $parsed"
                    } else {
                        portMessage = "Saved. The server will use port $parsed"
                    }
                }
            }) { Text("Apply") }
        }
        portMessage?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            "Current address: ${state.url}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SwitchRow("Show the notification", "The stream URL and a Stop action in the shade", app.notificationsEnabled) {
            Prefs.setNotificationsEnabled(it)
        }
        SwitchRow(
            "Require a pairing code",
            if (app.requirePairing) {
                "A device pairs once, then reconnects on its own."
            } else {
                "Off: anyone on this Wi-Fi can watch and control the camera."
            },
            app.requirePairing,
        ) { enabled ->
            Prefs.setRequirePairing(enabled)
            if (enabled) SessionManager.forgetCode()
        }
        if (!app.requirePairing) {
            Text(
                "No code is asked for. That is fine on your own home Wi-Fi and a bad " +
                    "idea on a shared or public network.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider()

        // ---------------- Privacy ----------------
        SectionTitle("Permissions and privacy")
        PermissionRow("Camera", granted(context, Manifest.permission.CAMERA))
        PermissionRow("Microphone", granted(context, Manifest.permission.RECORD_AUDIO))
        PermissionRow("Notifications", granted(context, Manifest.permission.POST_NOTIFICATIONS))
        Text(
            "Video and audio never leave your network. No analytics, no account, " +
                "no advertising ID.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = {
                Intents.launch(
                    context,
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Open Android app settings") }

        HorizontalDivider()

        // ---------------- Diagnostics ----------------
        DiagnosticsSection(
            enabled = app.diagnosticsEnabled,
            onEnabledChange = { enabled ->
                Prefs.setDiagnosticsEnabled(enabled)
                DiagnosticsLogger.setEnabled(enabled)
            },
        )

        HorizontalDivider()

        OutlinedButton(
            onClick = {
                Prefs.reset()
                CamController.update { CamSettings() }
                portText = Prefs.app.value.port.toString()
                portMessage = "Everything is back to defaults"
                if (WebcamService.isRunning) {
                    WebcamService.stop(context)
                    Handler(Looper.getMainLooper()).postDelayed(
                        { WebcamService.start(context) }, 700,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Reset all settings") }

        HorizontalDivider()

        AboutSection()
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            if (granted) "Allowed" else "Not allowed",
            style = MaterialTheme.typography.bodySmall,
            color = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
    }
}

private fun granted(context: android.content.Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
