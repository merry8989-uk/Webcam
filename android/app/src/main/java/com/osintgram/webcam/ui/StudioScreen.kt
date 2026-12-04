package com.osintgram.webcam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Intent
import com.osintgram.webcam.core.AwbMode
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.FocusMode
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.core.ResolutionPreset
import com.osintgram.webcam.profile.ProfileStore

/**
 * Everything that shapes the picture: capture, lens, exposure, colour and
 * profiles. Values come from the live state, so what is shown is what the
 * camera is actually doing.
 */
@Composable
fun StudioScreen() {
    val cam by CamController.settings.collectAsState()
    val state by CamController.state.collectAsState()
    val context = LocalContext.current
    val backgroundPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            CamController.update {
                it.copy(backgroundImageUri = uri.toString(), greenScreen = true)
            }
        }
    }
    var saved by remember { mutableStateOf(ProfileStore.saved()) }
    var profileName by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionTitle("Capture", "Requested ${cam.resolution.label} at ${cam.fps} fps")
        FieldLabel("Resolution")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ResolutionPreset.HD, ResolutionPreset.FHD, ResolutionPreset.QHD).forEach { preset ->
                FilterChip(
                    selected = cam.resolution == preset,
                    onClick = { CamController.update { it.copy(resolution = preset) } },
                    label = { Text(preset.label) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ResolutionPreset.UHD, ResolutionPreset.AUTO).forEach { preset ->
                FilterChip(
                    selected = cam.resolution == preset,
                    onClick = { CamController.update { it.copy(resolution = preset) } },
                    label = { Text(if (preset == ResolutionPreset.UHD) "4K" else "Auto") },
                )
            }
        }
        Text(
            "Streaming ${state.width} x ${state.height}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        FieldLabel("Frame rate")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 24, 30, 60).forEach { fps ->
                FilterChip(
                    selected = cam.fps == fps,
                    onClick = { CamController.update { it.copy(fps = fps) } },
                    label = { Text("$fps") },
                )
            }
        }

        FieldLabel("JPEG quality  ${cam.quality}")
        Slider(
            value = cam.quality.toFloat(),
            onValueChange = { value -> CamController.update { it.copy(quality = value.toInt()) } },
            valueRange = 40f..100f,
            steps = 11,
        )

        HorizontalDivider()

        SectionTitle("Lens")
        FieldLabel("Camera")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Lens.entries.forEach { lens ->
                FilterChip(
                    selected = cam.lens == lens,
                    onClick = { CamController.update { it.copy(lens = lens) } },
                    label = { Text(lens.label) },
                )
            }
        }
        FieldLabel("Zoom  ${"%.1f".format(cam.zoom)}x of ${"%.1f".format(state.maxZoom)}x")
        Slider(
            value = cam.zoom.coerceIn(1f, state.maxZoom.coerceAtLeast(1f)),
            onValueChange = { value -> CamController.update { it.copy(zoom = value) } },
            valueRange = 1f..state.maxZoom.coerceAtLeast(1f),
        )
        FieldLabel("Rotation")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 90, 180, 270).forEach { degrees ->
                FilterChip(
                    selected = cam.rotation == degrees,
                    onClick = { CamController.update { it.copy(rotation = degrees) } },
                    label = { Text("$degrees°") },
                )
            }
        }
        SwitchRow("Mirror the picture", "Selfie view", cam.mirror) { value ->
            CamController.update { it.copy(mirror = value) }
        }
        SwitchRow("Torch", "Uses the phone's LED", cam.torch) { value ->
            CamController.update { it.copy(torch = value) }
        }

        HorizontalDivider()

        SectionTitle("Exposure", "Manual controls only apply where the sensor supports them")
        SwitchRow("Manual ISO and shutter", null, cam.manualExposure) { value ->
            CamController.update { it.copy(manualExposure = value) }
        }
        FieldLabel("ISO  ${cam.iso}  (${state.minIso}-${state.maxIso})")
        Slider(
            value = cam.iso.toFloat().coerceIn(state.minIso.toFloat(), state.maxIso.toFloat()),
            onValueChange = { value -> CamController.update { it.copy(iso = value.toInt()) } },
            valueRange = state.minIso.toFloat()..state.maxIso.toFloat().coerceAtLeast(
                state.minIso + 1f,
            ),
        )
        FieldLabel("Shutter  ${shutterLabel(cam.exposureNs)}")
        Slider(
            value = cam.exposureNs.toFloat(),
            onValueChange = { value -> CamController.update { it.copy(exposureNs = value.toLong()) } },
            valueRange = state.minExposureNs.toFloat()..state.maxExposureNs.toFloat().coerceAtLeast(
                state.minExposureNs + 1f,
            ),
        )
        FieldLabel("Exposure compensation  ${cam.exposureCompensation}")
        Slider(
            value = cam.exposureCompensation.toFloat(),
            onValueChange = { value ->
                CamController.update { it.copy(exposureCompensation = value.toInt()) }
            },
            valueRange = -12f..12f,
            steps = 23,
        )

        HorizontalDivider()

        SectionTitle("Colour")
        FieldLabel("White balance")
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
        if (cam.awbMode == AwbMode.MANUAL) {
            FieldLabel("Red gain  ${"%.2f".format(cam.wbGainR)}")
            Slider(
                value = cam.wbGainR,
                onValueChange = { value -> CamController.update { it.copy(wbGainR = value) } },
                valueRange = 0.2f..4f,
            )
            FieldLabel("Blue gain  ${"%.2f".format(cam.wbGainB)}")
            Slider(
                value = cam.wbGainB,
                onValueChange = { value -> CamController.update { it.copy(wbGainB = value) } },
                valueRange = 0.2f..4f,
            )
        }

        FieldLabel("Focus")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FocusMode.entries.forEach { mode ->
                FilterChip(
                    selected = cam.focusMode == mode,
                    onClick = { CamController.update { it.copy(focusMode = mode) } },
                    label = { Text(mode.label) },
                )
            }
        }
        if (cam.focusMode == FocusMode.MANUAL) {
            FieldLabel("Focus distance  ${"%.1f".format(cam.focusDistance)} dioptre")
            Slider(
                value = cam.focusDistance,
                onValueChange = { value -> CamController.update { it.copy(focusDistance = value) } },
                valueRange = 0f..20f,
            )
        }

        HorizontalDivider()

        SectionTitle(
            "Background (green screen)",
            "Put a green cloth behind you and the app swaps it out",
        )
        SwitchRow(
            "Replace the background",
            "Applies to the stream and to photos you take",
            cam.greenScreen,
        ) { value -> CamController.update { it.copy(greenScreen = value) } }
        if (cam.greenScreen) {
            FieldLabel("Strength  ${cam.greenThreshold}")
            Slider(
                value = cam.greenThreshold.toFloat(),
                onValueChange = { value ->
                    CamController.update { it.copy(greenThreshold = value.toInt()) }
                },
                valueRange = 10f..120f,
            )
            FieldLabel("Background colour")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                backgroundColours.forEach { colour ->
                    val selected = cam.backgroundColor == colour && cam.backgroundImageUri.isBlank()
                    Box(
                        modifier = Modifier
                            .size(if (selected) 34.dp else 28.dp)
                            .clip(CircleShape)
                            .background(Color(colour))
                            .clickable {
                                CamController.update {
                                    it.copy(backgroundColor = colour, backgroundImageUri = "")
                                }
                            },
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = { backgroundPicker.launch(arrayOf("image/*")) }) {
                    Text("Pick an image")
                }
                if (cam.backgroundImageUri.isNotBlank()) {
                    OutlinedButton(onClick = {
                        CamController.update { it.copy(backgroundImageUri = "") }
                    }) { Text("Use colour") }
                }
            }
            Text(
                if (cam.backgroundImageUri.isBlank()) {
                    "Using a flat colour behind you."
                } else {
                    "Using your image behind you."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider()

        SectionTitle("Profiles", "Presets apply through the same validation as the API")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileStore.presets().take(2).forEach { profile ->
                FilterChip(
                    selected = false,
                    onClick = {
                        val outcome = ProfileStore.apply(profile)
                        message = describe(profile.name, outcome.rejected)
                    },
                    label = { Text(profile.name) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProfileStore.presets().drop(2).forEach { profile ->
                FilterChip(
                    selected = false,
                    onClick = {
                        val outcome = ProfileStore.apply(profile)
                        message = describe(profile.name, outcome.rejected)
                    },
                    label = { Text(profile.name) },
                )
            }
        }

        if (saved.isNotEmpty()) {
            Text(
                "Saved profiles",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            saved.forEach { profile ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(onClick = {
                        val outcome = ProfileStore.apply(profile)
                        message = describe(profile.name, outcome.rejected)
                    }) { Text(profile.name) }
                    TextButton(onClick = { saved = ProfileStore.delete(profile.name) }) {
                        Text("Delete")
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.OutlinedTextField(
                value = profileName,
                onValueChange = { profileName = it.take(24) },
                label = { Text("Profile name") },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = {
                    val name = profileName.trim()
                    if (name.isNotEmpty()) {
                        saved = ProfileStore.save(ProfileStore.current(name))
                        profileName = ""
                        message = "Saved \"$name\""
                    }
                },
            ) { Text("Save") }
        }

        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private val backgroundColours = listOf(
    0xFF101014, 0xFFFFFFFF, 0xFF0047BB, 0xFF2E7D32, 0xFF8D6E63,
)

private fun describe(name: String, rejected: List<String>): String =
    if (rejected.isEmpty()) "Applied \"$name\""
    else "Applied \"$name\"; the camera rejected: ${rejected.joinToString()}"

private fun shutterLabel(nanos: Long): String {
    val seconds = nanos / 1e9
    return if (seconds >= 0.5) "%.1f s".format(seconds) else "1/${Math.round(1 / seconds)} s"
}
