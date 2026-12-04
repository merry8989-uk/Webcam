package com.osintgram.webcam.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.ScaleGestureDetector
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.osintgram.webcam.app.SessionManager
import com.osintgram.webcam.cam.CameraEngine
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.Intents
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.svc.WebcamService
import kotlinx.coroutines.delay

/**
 * Preview first: the live picture, one start/stop action, the connection strip
 * with the pairing code, and the health numbers. Everything advanced lives in
 * Studio.
 */
@Composable
fun CameraScreen(onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val state by CamController.state.collectAsState()
    val cam by CamController.settings.collectAsState()

    var cameraGranted by remember { mutableStateOf(hasCamera(context)) }
    var code by remember { mutableStateOf(SessionManager.codeOrNew()) }
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        cameraGranted = result[Manifest.permission.CAMERA] == true || hasCamera(context)
        if (cameraGranted) WebcamService.start(context)
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            clock = System.currentTimeMillis()
            code = SessionManager.codeOrNew()
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 6.dp)) {

        // ---- top bar -------------------------------------------------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Wireless Webcam",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(8.dp))
            StatusPill(
                text = when {
                    !state.running -> "stopped"
                    state.videoClients > 0 -> "live"
                    state.pairedDevices > 0 -> "paired"
                    else -> "waiting"
                },
                live = state.running,
            )
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Default.Settings, contentDescription = "Settings")
            }
        }

        // ---- preview -------------------------------------------------------
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 8.dp)
                .background(Color.Black, RoundedCornerShape(14.dp)),
        ) {
            if (cameraGranted) {
                CameraPreview()
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Camera and microphone access is needed to stream.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.CAMERA,
                                Manifest.permission.RECORD_AUDIO,
                                Manifest.permission.POST_NOTIFICATIONS,
                            ),
                        )
                    }) { Text("Grant permissions") }
                }
            }

            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.width > 0) OverlayChip("${state.width}x${state.height}")
                if (state.running) OverlayChip("%.0f fps".format(state.fps))
                if (state.videoClients > 0) OverlayChip("${state.videoClients} viewer(s)")
            }

            state.error?.let { message ->
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(10.dp)
                        .background(Color(0xCC2B0A0A), RoundedCornerShape(8.dp))
                        .padding(10.dp),
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFD7D7),
                    )
                }
            }
        }

        // ---- connection strip ----------------------------------------------
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Open on your PC",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            state.url,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    TextButton(onClick = { copy(context, state.url) }) { Text("Copy") }
                    TextButton(onClick = { open(context, state.url) }) { Text("Open") }
                }

                if (state.running) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "Pairing code ${code.value}" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Pairing code",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                code.value.chunked(3).joinToString(" "),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                "Expires in ${((code.expiresAt - clock) / 1000).coerceAtLeast(0)}s",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { code = SessionManager.newCode() }) {
                            Text("New code")
                        }
                    }
                } else {
                    Text(
                        "Start the webcam to get a pairing code.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // ---- quick controls ------------------------------------------------
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = cam.lens == Lens.FRONT,
                onClick = {
                    CamController.update {
                        it.copy(lens = if (it.lens == Lens.BACK) Lens.FRONT else Lens.BACK)
                    }
                },
                label = { Text(if (cam.lens == Lens.BACK) "Flip" else "Front") },
            )
            FilterChip(
                selected = cam.torch,
                onClick = { CamController.update { it.copy(torch = !it.torch) } },
                label = { Text("Torch") },
            )
            FilterChip(
                selected = cam.mirror,
                onClick = { CamController.update { it.copy(mirror = !it.mirror) } },
                label = { Text("Mirror") },
            )
            FilterChip(
                selected = cam.audioEnabled,
                onClick = { CamController.update { it.copy(audioEnabled = !it.audioEnabled) } },
                label = { Text("Mic") },
            )
        }

        // ---- health --------------------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                "%.0f fps".format(state.fps),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${state.droppedFrames} dropped",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${state.videoClients} viewer(s)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${state.pairedDevices} paired",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Button(
            onClick = {
                when {
                    !cameraGranted -> permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.CAMERA,
                            Manifest.permission.RECORD_AUDIO,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ),
                    )
                    WebcamService.isRunning -> WebcamService.stop(context)
                    else -> WebcamService.start(context)
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (WebcamService.isRunning) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            ),
        ) {
            Text(if (WebcamService.isRunning) "Stop webcam" else "Start webcam")
        }
    }
}

@Composable
private fun CameraPreview() {
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            PreviewView(context).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FIT_CENTER
                val detector = ScaleGestureDetector(
                    context,
                    object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        override fun onScale(detector: ScaleGestureDetector): Boolean {
                            val max = CamController.state.value.maxZoom.coerceAtLeast(1f)
                            CamController.update { current ->
                                current.copy(
                                    zoom = (current.zoom * detector.scaleFactor)
                                        .coerceIn(1f, max),
                                )
                            }
                            return true
                        }
                    },
                )
                setOnTouchListener { _, event ->
                    detector.onTouchEvent(event)
                    true
                }
                CameraEngine.instance?.previewView = this
            }
        },
        update = { view -> CameraEngine.instance?.previewView = view },
    )
}

private fun hasCamera(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

private fun copy(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Webcam address", text))
}

private fun open(context: Context, url: String) {
    Intents.launch(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}
