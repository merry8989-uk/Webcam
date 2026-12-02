package com.osintgram.webcam.ui

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.osintgram.webcam.core.AwbMode
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.FocusMode
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.core.ResolutionPreset
import com.osintgram.webcam.diagnostics.DiagnosticsSection
import com.osintgram.webcam.svc.WebcamService

private val accents = listOf(
    0xFF4FC3F7,
    0xFF4ADE80,
    0xFFFFB74D,
    0xFFF472B6,
    0xFFA78BFA,
    0xFFE8EDF6,
)

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val app by Prefs.app.collectAsState()
    val cam by CamController.settings.collectAsState()
    val state by CamController.state.collectAsState()
    var portText by remember { mutableStateOf(app.port.toString()) }
    var portMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                "Settings",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {

            // ---------------- Appearance ----------------
            SectionTitle("Appearance")
            Label("Theme")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { pair ->
                    FilterChip(
                        selected = app.theme == pair.first,
                        onClick = { Prefs.setTheme(pair.first) },
                        label = { Text(pair.second) },
                    )
                }
            }
            Label("Accent colour")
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
            Label("Text size  ${"%.2f".format(app.textScale)}x")
            Slider(
                value = app.textScale,
                onValueChange = { Prefs.setTextScale(it) },
                valueRange = 0.85f..1.3f,
            )

            HorizontalDivider()

            // ---------------- Streaming ----------------
            SectionTitle("Streaming")
            Label("Server port")
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                    modifier = Modifier.width(140.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Spacer(Modifier.width(10.dp))
                Button(onClick = {
                    val parsed = portText.toIntOrNull()
                    if (parsed == null || parsed !in 1024..65535) {
                        portMessage = "Use a port between 1024 and 65535"
                    } else {
                        val wasRunning = state.running
                        Prefs.setPort(parsed)
                        CamController.updateState { it.copy(port = parsed) }
                        if (wasRunning) {
                            WebcamService.stop(context)
                            Handler(Looper.getMainLooper()).postDelayed(
                                { WebcamService.start(context) },
                                700,
                            )
                            portMessage = "Restarting the server on port $parsed"
                        } else {
                            portMessage = "Saved. The server will use port $parsed"
                        }
                    }
                }) { Text("Apply") }
            }
            portMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

            Label("Resolution")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ResolutionPreset.HD, ResolutionPreset.FHD, ResolutionPreset.QHD).forEach { p ->
                    FilterChip(
                        selected = cam.resolution == p,
                        onClick = { CamController.update { it.copy(resolution = p) } },
                        label = { Text(p.label) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ResolutionPreset.UHD, ResolutionPreset.AUTO).forEach { p ->
                    FilterChip(
                        selected = cam.resolution == p,
                        onClick = { CamController.update { it.copy(resolution = p) } },
                        label = { Text(if (p == ResolutionPreset.UHD) "4K" else "Auto") },
                    )
                }
            }

            Label("Frame rate")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 24, 30, 60).forEach { fps ->
                    FilterChip(
                        selected = cam.fps == fps,
                        onClick = { CamController.update { it.copy(fps = fps) } },
                        label = { Text("$fps fps") },
                    )
                }
            }

            Label("JPEG quality  ${cam.quality}")
            Slider(
                value = cam.quality.toFloat(),
                onValueChange = { value -> CamController.update { it.copy(quality = value.toInt()) } },
                valueRange = 40f..100f,
                steps = 11,
            )

            SwitchRow("Mirror the image", cam.mirror) {
                CamController.update { s -> s.copy(mirror = it) }
            }
            SwitchRow("Stream the microphone", cam.audioEnabled) {
                CamController.update { s -> s.copy(audioEnabled = it) }
            }

            HorizontalDivider()

            // ---------------- Camera ----------------
            SectionTitle("Camera")
            Label("Lens")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Lens.entries.forEach { lens ->
                    FilterChip(
                        selected = cam.lens == lens,
                        onClick = { CamController.update { it.copy(lens = lens) } },
                        label = { Text(lens.label) },
                    )
                }
            }
            Label("Extra rotation")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 90, 180, 270).forEach { deg ->
                    FilterChip(
                        selected = cam.rotation == deg,
                        onClick = { CamController.update { it.copy(rotation = deg) } },
                        label = { Text("$deg°") },
                    )
                }
            }
            Label("White balance")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AwbMode.AUTO, AwbMode.INCANDESCENT, AwbMode.DAYLIGHT).forEach { mode ->
                    FilterChip(
                        selected = cam.awbMode == mode,
                        onClick = { CamController.update { it.copy(awbMode = mode) } },
                        label = { Text(mode.label) },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(AwbMode.CLOUDY, AwbMode.SHADE, AwbMode.MANUAL).forEach { mode ->
                    FilterChip(
                        selected = cam.awbMode == mode,
                        onClick = { CamController.update { it.copy(awbMode = mode) } },
                        label = { Text(mode.label) },
                    )
                }
            }
            Label("Focus")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusMode.entries.forEach { mode ->
                    FilterChip(
                        selected = cam.focusMode == mode,
                        onClick = { CamController.update { it.copy(focusMode = mode) } },
                        label = { Text(mode.label) },
                    )
                }
            }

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
                    if (state.running) {
                        WebcamService.stop(context)
                        Handler(Looper.getMainLooper()).postDelayed(
                            { WebcamService.start(context) },
                            700,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Reset all settings")
            }

            HorizontalDivider()

            // ---------------- About (always last) ----------------
            AboutSection()
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.height(6.dp))
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun Label(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
