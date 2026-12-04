package com.osintgram.webcam.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.Settings
import android.view.ScaleGestureDetector
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.LifecycleOwner
import com.osintgram.webcam.app.SessionManager
import com.osintgram.webcam.cam.CameraEngine
import com.osintgram.webcam.core.AwbMode
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.FocusMode
import com.osintgram.webcam.core.Intents
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.media.PhotoStore
import com.osintgram.webcam.svc.WebcamService
import kotlinx.coroutines.delay
import java.io.File

/**
 * Preview first, and the preview is live even before anything is paired.
 *
 * Before streaming the screen binds its own camera so nothing is ever black;
 * while streaming it shows the phone's own preview, or the processed frames
 * when the green screen is on, so what you see is what the PC gets.
 */
@Composable
fun CameraScreen(onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val state by CamController.state.collectAsState()
    val cam by CamController.settings.collectAsState()

    var cameraGranted by remember { mutableStateOf(hasCamera(context)) }
    var code by remember { mutableStateOf(SessionManager.codeOrNew()) }
    var clock by remember { mutableStateOf(System.currentTimeMillis()) }
    var panel by remember { mutableStateOf<String?>(null) }
    var shots by remember { mutableStateOf(PhotoStore.recent(context)) }
    var viewer by remember { mutableStateOf<File?>(null) }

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

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 4.dp)) {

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
                    !state.running -> "preview"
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
                .padding(vertical = 6.dp)
                .background(Color.Black, RoundedCornerShape(14.dp))
                .clip(RoundedCornerShape(14.dp)),
        ) {
            if (!cameraGranted) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(20.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "Camera and microphone access is needed.",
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
            } else if (state.running && cam.greenScreen) {
                ProcessedPreview()
            } else if (state.running) {
                LiveEnginePreview()
            } else {
                LocalPreview(lens = cam.lens)
            }

            if (cam.grid && cameraGranted) {
                GridOverlay()
            }

            Row(
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.width > 0) OverlayChip("${state.width}x${state.height}")
                if (state.running) OverlayChip("%.0f fps".format(state.fps))
                if (cam.greenScreen) OverlayChip("green screen")
            }

            // Camera-style control strip: tap a label, adjust the slider above it.
            Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                panel?.let { active ->
                    ControlPanel(
                        panel = active,
                        cam = cam,
                        maxZoom = state.maxZoom.coerceAtLeast(1f),
                        minIso = state.minIso,
                        maxIso = state.maxIso,
                        minExposureNs = state.minExposureNs,
                        maxExposureNs = state.maxExposureNs,
                        onClose = { panel = null },
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xB3000000))
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    OverlayToggle("Grid", cam.grid) {
                        CamController.update { it.copy(grid = !it.grid) }
                    }
                    OverlayToggle("Zoom", panel == "zoom") {
                        panel = if (panel == "zoom") null else "zoom"
                    }
                    OverlayToggle("Exposure", panel == "exposure") {
                        panel = if (panel == "exposure") null else "exposure"
                    }
                    OverlayToggle("WB", panel == "wb") {
                        panel = if (panel == "wb") null else "wb"
                    }
                    OverlayToggle("Focus", panel == "focus") {
                        panel = if (panel == "focus") null else "focus"
                    }
                    OverlayToggle("Green", cam.greenScreen) {
                        CamController.update { it.copy(greenScreen = !it.greenScreen) }
                    }
                }
            }
        }

        // ---- shutter + gallery ---------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Thumbnail(
                file = shots.firstOrNull()?.file,
                onClick = { shots.firstOrNull()?.let { viewer = it.file } },
            )
            Spacer(Modifier.width(24.dp))
            ShutterButton(
                enabled = cameraGranted,
                onCapture = {
                    val saved = PhotoStore.save(context, CameraEngine.instance?.lastFrame)
                    if (saved != null) {
                        shots = PhotoStore.recent(context)
                        viewer = saved
                    }
                },
            )
            Spacer(Modifier.width(24.dp))
            Thumbnail(
                file = shots.getOrNull(1)?.file,
                onClick = { shots.getOrNull(1)?.let { viewer = it.file } },
            )
        }

        // ---- connection strip ----------------------------------------------
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    state.url,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    if (state.running) {
                        "Pairing code " + code.value.chunked(3).joinToString(" ") +
                            "  ·  ${((code.expiresAt - clock) / 1000).coerceAtLeast(0)}s"
                    } else {
                        "Preview is live. Press Start to stream to your PC."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { copy(context, state.url) }) { Text("Copy") }
            TextButton(onClick = { open(context, state.url) }) { Text("Open") }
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
            modifier = Modifier.fillMaxWidth().height(50.dp),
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

    viewer?.let { file ->
        PhotoDialog(
            file = file,
            onDismiss = { viewer = null },
            onShare = { sharePhoto(context, file) },
        )
    }
}

// ---------------------------------------------------------------- previews ----

/** Before streaming: the activity owns the camera, so the screen is never black. */
@Composable
private fun LocalPreview(lens: Lens) {
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner
    val view = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
        }
    }

    AndroidView(modifier = Modifier.fillMaxSize(), factory = { view })

    DisposableEffect(lens, lifecycleOwner) {
        val owner = lifecycleOwner
        if (owner == null) {
            onDispose { }
        } else {
            val future = ProcessCameraProvider.getInstance(context)
            var bound: Preview? = null
            future.addListener({
                runCatching {
                    val provider = future.get()
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider(view.surfaceProvider)
                    bound = preview
                    provider.bindToLifecycle(owner, selectorFor(lens), preview)
                }
            }, ContextCompat.getMainExecutor(context))
            onDispose {
                runCatching { bound?.let { future.get().unbind(it) } }
            }
        }
    }
}

/** While streaming: the service owns the camera and feeds this surface. */
@Composable
private fun LiveEnginePreview() {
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

/** Green screen on: show the frames the PC actually receives. */
@Composable
private fun ProcessedPreview() {
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            val jpeg = CameraEngine.instance?.lastFrame
            if (jpeg != null) {
                val decoded = runCatching {
                    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
                }.getOrNull()
                if (decoded != null) frame = decoded.asImageBitmap()
            }
            delay(60)
        }
    }
    frame?.let {
        Image(
            bitmap = it,
            contentDescription = "Camera preview",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
    } ?: Box(Modifier.fillMaxSize())
}

/** Rule-of-thirds grid drawn over the preview. */
@Composable
private fun GridOverlay() {
    androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
        drawGrid()
    }
}

private fun DrawScope.drawGrid() {
    val line = Color(0x66FFFFFF)
    val thirdX = size.width / 3f
    val thirdY = size.height / 3f
    for (index in 1..2) {
        drawLine(line, Offset(thirdX * index, 0f), Offset(thirdX * index, size.height), 1f)
        drawLine(line, Offset(0f, thirdY * index), Offset(size.width, thirdY * index), 1f)
    }
    val centre = Color(0x88FFFFFF)
    drawLine(
        centre,
        Offset(size.width / 2f - 12f, size.height / 2f),
        Offset(size.width / 2f + 12f, size.height / 2f),
        1f,
    )
    drawLine(
        centre,
        Offset(size.width / 2f, size.height / 2f - 12f),
        Offset(size.width / 2f, size.height / 2f + 12f),
        1f,
    )
}

// ------------------------------------------------------------ overlay bits ----

@Composable
private fun OverlayToggle(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Color(0xCC4FC3F7) else Color(0x66000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics { contentDescription = label },
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Color(0xFF04222F) else Color(0xFFE8EDF6),
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** The panel that opens above the strip, like a camera app's adjustment bar. */
@Composable
private fun ControlPanel(
    panel: String,
    cam: CamSettings,
    maxZoom: Float,
    minIso: Int,
    maxIso: Int,
    minExposureNs: Long,
    maxExposureNs: Long,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xE6000000))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (panel) {
                    "zoom" -> "Zoom"
                    "exposure" -> "Exposure and brightness"
                    "wb" -> "White balance"
                    else -> "Focus"
                },
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFB8E6FF),
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onClose) { Text("Done", color = Color(0xFFB8E6FF)) }
        }

        when (panel) {
            "zoom" -> {
                SliderRow(
                    label = "%.1fx".format(cam.zoom),
                    value = cam.zoom.coerceIn(1f, maxZoom),
                    range = 1f..maxZoom,
                    onChange = { value -> CamController.update { it.copy(zoom = value) } },
                )
            }
            "exposure" -> {
                SliderRow(
                    label = "EV ${if (cam.exposureCompensation > 0) "+" else ""}${cam.exposureCompensation}",
                    value = cam.exposureCompensation.toFloat(),
                    range = -12f..12f,
                    onChange = { value ->
                        CamController.update { it.copy(exposureCompensation = value.toInt()) }
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Manual ISO",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFE8EDF6),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = cam.manualExposure,
                        onClick = {
                            CamController.update { it.copy(manualExposure = !it.manualExposure) }
                        },
                        label = { Text(if (cam.manualExposure) "On" else "Off") },
                    )
                }
                if (cam.manualExposure) {
                    SliderRow(
                        label = "ISO ${cam.iso}",
                        value = cam.iso.toFloat().coerceIn(minIso.toFloat(), maxIso.toFloat()),
                        range = minIso.toFloat()..maxIso.toFloat().coerceAtLeast(minIso + 1f),
                        onChange = { value -> CamController.update { it.copy(iso = value.toInt()) } },
                    )
                    SliderRow(
                        label = shutterLabel(cam.exposureNs),
                        value = cam.exposureNs.toFloat(),
                        range = minExposureNs.toFloat()..maxExposureNs.toFloat()
                            .coerceAtLeast(minExposureNs + 1f),
                        onChange = { value ->
                            CamController.update { it.copy(exposureNs = value.toLong()) }
                        },
                    )
                }
            }
            "wb" -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AwbMode.AUTO, AwbMode.DAYLIGHT, AwbMode.INCANDESCENT).forEach { mode ->
                        FilterChip(
                            selected = cam.awbMode == mode,
                            onClick = { CamController.update { it.copy(awbMode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(AwbMode.CLOUDY, AwbMode.MANUAL).forEach { mode ->
                        FilterChip(
                            selected = cam.awbMode == mode,
                            onClick = { CamController.update { it.copy(awbMode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                if (cam.awbMode == AwbMode.MANUAL) {
                    SliderRow(
                        label = "R ${"%.2f".format(cam.wbGainR)}",
                        value = cam.wbGainR,
                        range = 0.2f..4f,
                        onChange = { value -> CamController.update { it.copy(wbGainR = value) } },
                    )
                    SliderRow(
                        label = "B ${"%.2f".format(cam.wbGainB)}",
                        value = cam.wbGainB,
                        range = 0.2f..4f,
                        onChange = { value -> CamController.update { it.copy(wbGainB = value) } },
                    )
                }
            }
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FocusMode.entries.forEach { mode ->
                        FilterChip(
                            selected = cam.focusMode == mode,
                            onClick = { CamController.update { it.copy(focusMode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                if (cam.focusMode == FocusMode.MANUAL) {
                    SliderRow(
                        label = "%.1f dpt".format(cam.focusDistance),
                        value = cam.focusDistance,
                        range = 0f..20f,
                        onChange = { value ->
                            CamController.update { it.copy(focusDistance = value) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = Color(0xFFB8E6FF),
            modifier = Modifier.width(78.dp),
        )
    }
}

// ------------------------------------------------------------------ shutter ----

@Composable
private fun ShutterButton(enabled: Boolean, onCapture: () -> Unit) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(CircleShape)
            .border(3.dp, Color(0xFFE8EDF6), CircleShape)
            .clickable(enabled = enabled, onClick = onCapture)
            .semantics { contentDescription = "Take a photo" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (enabled) Color(0xFFE8EDF6) else Color(0xFF5A6474)),
        )
    }
}

@Composable
private fun Thumbnail(file: File?, onClick: () -> Unit) {
    val bitmap = remember(file) {
        file?.let { PhotoStore.decode(it, maxSize = 160) }?.asImageBitmap()
    }
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(enabled = bitmap != null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = "Last photo",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text("—", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun PhotoDialog(file: File, onDismiss: () -> Unit, onShare: () -> Unit) {
    val bitmap = remember(file) { PhotoStore.decode(file, maxSize = 1400)?.asImageBitmap() }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onShare) { Text("Share") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text(file.name, style = MaterialTheme.typography.labelMedium) },
        text = {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = "Photo",
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.Fit,
                )
            } else {
                Text("Could not open this photo.")
            }
        },
    )
}

// ------------------------------------------------------------------ helpers ----

private fun selectorFor(lens: Lens): CameraSelector =
    if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA
    else CameraSelector.DEFAULT_BACK_CAMERA

private fun shutterLabel(nanos: Long): String {
    val seconds = nanos / 1e9
    return if (seconds >= 0.5) "%.1f s".format(seconds) else "1/${Math.round(1 / seconds)} s"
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

private fun sharePhoto(context: Context, file: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intents.share(context, send, "Share photo")
    }
}
