package com.osintgram.webcam.cam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.RggbChannelVector
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.osintgram.webcam.core.AwbMode
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.FocusMode
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.core.ResolutionPreset
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Owns the CameraX pipeline: one [ImageAnalysis] use case that turns every
 * preview frame into a JPEG, plus an optional [Preview] for the phone screen.
 *
 * Structural changes (lens, resolution, fps, manual exposure, white balance,
 * focus) rebind the use cases; cheap changes (zoom, torch) go straight to the
 * camera control; mirror/rotation/quality are applied while encoding.
 */
class CameraEngine(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var analysis: ImageAnalysis? = null
    private var lifecycleOwner: LifecycleOwner? = null

    @Volatile
    private var running = false

    @Volatile
    var settings: CamSettings = CamSettings()

    /** Called on the analysis thread with every encoded JPEG. */
    @Volatile
    var onFrame: ((ByteArray) -> Unit)? = null

    /** Called with (encode nanos, byte count) after each frame is compressed. */
    @Volatile
    var onEncoded: ((Long, Int) -> Unit)? = null

    /** Called when a frame is skipped because the frame-rate cap was reached. */
    @Volatile
    var onSkipped: (() -> Unit)? = null

    /** Latest JPEG, served by /snapshot.jpg. */
    @Volatile
    var lastFrame: ByteArray? = null
        private set

    private val framesSinceTick = AtomicInteger(0)

    @Volatile
    private var frameIntervalMs: Long = 33L

    @Volatile
    private var lastSentAt: Long = 0L

    @Volatile
    private var lastReportedWidth: Int = 0

    @Volatile
    private var lastReportedHeight: Int = 0

    /** The phone's own preview, when the activity is on screen. */
    var previewView: PreviewView? = null
        set(value) {
            if (field === value) return
            field = value
            if (running) rebind()
        }

    fun start(owner: LifecycleOwner) {
        lifecycleOwner = owner
        running = true
        settings = CamController.settings.value
        frameIntervalMs = intervalFor(settings.fps)
        main.post { rebind() }
    }

    fun stop() {
        running = false
        main.post {
            analysis?.clearAnalyzer()
            analysis = null
            runCatching { provider?.unbindAll() }
            camera = null
            CamController.updateState { it.copy(running = false, fps = 0f, videoClients = 0) }
        }
    }

    /** Returns the number of frames encoded since the last call (for the fps meter). */
    fun takeFrameCount(): Int = framesSinceTick.getAndSet(0)

    /**
     * Applies new settings. Rebinds only when the change affects the capture
     * session; everything else is applied live.
     */
    fun apply(new: CamSettings) {
        val old = settings
        settings = new
        frameIntervalMs = intervalFor(new.fps)
        if (!running) return
        val structural = old.lens != new.lens ||
            old.resolution != new.resolution ||
            old.fps != new.fps ||
            old.manualExposure != new.manualExposure ||
            old.iso != new.iso ||
            old.exposureNs != new.exposureNs ||
            old.exposureCompensation != new.exposureCompensation ||
            old.awbMode != new.awbMode ||
            old.wbGainR != new.wbGainR ||
            old.wbGainB != new.wbGainB ||
            old.focusMode != new.focusMode ||
            old.focusDistance != new.focusDistance
        if (structural) {
            main.post { rebind() }
        } else {
            main.post { applyLive(new) }
        }
    }

    private fun intervalFor(fps: Int): Long = 1000L / fps.coerceIn(1, 60)

    private fun applyLive(s: CamSettings) {
        val cam = camera ?: return
        val maxZoom = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
        runCatching { cam.cameraControl.setZoomRatio(s.zoom.coerceIn(1f, maxZoom)) }
        runCatching { cam.cameraControl.enableTorch(s.torch) }
    }

    private fun rebind() {
        val owner = lifecycleOwner ?: return
        val s = settings
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                p.unbindAll()
                analysis?.clearAnalyzer()

                val analysisBuilder = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .setResolutionSelector(analysisSelector(s))
                applyCaptureOptions(analysisBuilder, s)

                val newAnalysis = analysisBuilder.build()
                newAnalysis.setAnalyzer(analysisExecutor) { proxy -> processFrame(proxy) }
                analysis = newAnalysis

                val useCases = mutableListOf<UseCase>(newAnalysis)
                val pv = previewView
                if (pv != null) {
                    val preview = Preview.Builder().build()
                    preview.setSurfaceProvider(pv.surfaceProvider)
                    useCases.add(preview)
                }

                val cam = p.bindToLifecycle(owner, lensSelector(s.lens), *useCases.toTypedArray())
                camera = cam
                applyLive(s)
                reportRanges(cam)
                DiagnosticsLogger.log(
                    "camera",
                    "bound ${s.lens.id} ${s.resolution.id} ${s.fps}fps " +
                        "preview=${pv != null} manual=${s.manualExposure}",
                )
                CamController.updateState { it.copy(running = true, error = null) }
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                DiagnosticsLogger.log("camera", "bind failed: $message")
                CamController.updateState { it.copy(running = false, error = message) }
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun lensSelector(lens: Lens): CameraSelector =
        if (lens == Lens.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA

    private fun analysisSelector(s: CamSettings): ResolutionSelector {
        val builder = ResolutionSelector.Builder()
        if (s.resolution == ResolutionPreset.AUTO) {
            builder.setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
        } else {
            builder.setResolutionStrategy(
                ResolutionStrategy(
                    Size(s.resolution.width, s.resolution.height),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                ),
            )
        }
        return builder.build()
    }

    private fun applyCaptureOptions(builder: ImageAnalysis.Builder, s: CamSettings) {
        val extender = Camera2Interop.Extender(builder)

        if (s.manualExposure) {
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_OFF,
            )
            extender.setCaptureRequestOption(
                CaptureRequest.SENSOR_SENSITIVITY,
                s.iso.coerceAtLeast(1),
            )
            extender.setCaptureRequestOption(
                CaptureRequest.SENSOR_EXPOSURE_TIME,
                s.exposureNs.coerceAtLeast(1L),
            )
        } else {
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_MODE,
                CaptureRequest.CONTROL_AE_MODE_ON,
            )
            extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                s.exposureCompensation,
            )
        }

        when (s.awbMode) {
            AwbMode.AUTO -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_AUTO,
            )
            AwbMode.INCANDESCENT -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT,
            )
            AwbMode.FLUORESCENT -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT,
            )
            AwbMode.DAYLIGHT -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT,
            )
            AwbMode.CLOUDY -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            )
            AwbMode.SHADE -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_SHADE,
            )
            AwbMode.MANUAL -> {
                extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AWB_MODE,
                    CaptureRequest.CONTROL_AWB_MODE_OFF,
                )
                extender.setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_MODE,
                    CaptureRequest.COLOR_CORRECTION_MODE_HIGH_QUALITY,
                )
                extender.setCaptureRequestOption(
                    CaptureRequest.COLOR_CORRECTION_GAINS,
                    RggbChannelVector(s.wbGainR, 1f, 1f, s.wbGainB),
                )
            }
        }

        when (s.focusMode) {
            FocusMode.CONTINUOUS -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO,
            )
            FocusMode.AUTO -> extender.setCaptureRequestOption(
                CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_AUTO,
            )
            FocusMode.MANUAL -> {
                extender.setCaptureRequestOption(
                    CaptureRequest.CONTROL_AF_MODE,
                    CaptureRequest.CONTROL_AF_MODE_OFF,
                )
                extender.setCaptureRequestOption(
                    CaptureRequest.LENS_FOCUS_DISTANCE,
                    s.focusDistance,
                )
            }
        }
    }

    private fun reportRanges(cam: Camera) {
        val info = Camera2CameraInfo.from(cam.cameraInfo)
        val isoRange = runCatching {
            info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        }.getOrNull()
        val exposureRange = runCatching {
            info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        }.getOrNull()
        val maxZoom = cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
        CamController.updateState {
            it.copy(
                maxZoom = maxZoom,
                minIso = isoRange?.lower ?: it.minIso,
                maxIso = isoRange?.upper ?: it.maxIso,
                minExposureNs = exposureRange?.lower ?: it.minExposureNs,
                maxExposureNs = exposureRange?.upper ?: it.maxExposureNs,
            )
        }
    }

    private fun processFrame(image: ImageProxy) {
        try {
            val now = SystemClock.elapsedRealtime()
            if (now - lastSentAt < frameIntervalMs) {
                onSkipped?.invoke()
                return
            }
            val startedAt = System.nanoTime()
            val jpeg = image.toJpeg(settings) ?: return
            onEncoded?.invoke(System.nanoTime() - startedAt, jpeg.size)
            lastSentAt = now
            lastFrame = jpeg
            framesSinceTick.incrementAndGet()
            if (image.width != lastReportedWidth || image.height != lastReportedHeight) {
                lastReportedWidth = image.width
                lastReportedHeight = image.height
                CamController.updateState { it.copy(width = image.width, height = image.height) }
            }
            onFrame?.invoke(jpeg)
        } catch (t: Throwable) {
            DiagnosticsLogger.log("frame", "encode failed: ${t.message}")
        } finally {
            image.close()
        }
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun ImageProxy.toJpeg(s: CamSettings): ByteArray? {
        val plane = planes.firstOrNull() ?: return null
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * width
        val paddedWidth = width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        var bitmap = if (paddedWidth != width) {
            Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
        } else {
            padded
        }

        val rotation = ((imageInfo.rotationDegrees + s.rotation) % 360 + 360) % 360
        val matrix = Matrix()
        if (rotation != 0) matrix.postRotate(rotation.toFloat())
        if (s.mirror) matrix.postScale(-1f, 1f)
        if (!matrix.isIdentity) {
            val transformed = Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height, matrix, false,
            )
            if (transformed !== bitmap) {
                bitmap.recycle()
                bitmap = transformed
            }
        }

        if (s.greenScreen) {
            applyChromaKey(bitmap, s)
        }

        val out = ByteArrayOutputStream(256 * 1024)
        bitmap.compress(Bitmap.CompressFormat.JPEG, s.quality.coerceIn(30, 100), out)
        bitmap.recycle()
        return out.toByteArray()
    }

    fun shutdown() {
        running = false
        runCatching { analysis?.clearAnalyzer() }
        runCatching { provider?.unbindAll() }
        analysisExecutor.shutdown()
    }

    // ------------------------------------------------------- green screen ----

    @Volatile
    private var pixelBuffer: IntArray? = null

    @Volatile
    private var backgroundCache: Pair<String, IntArray>? = null

    /**
     * Keys the background out of [bitmap] in place. Buffers are reused so a
     * 1080p frame does not allocate two new arrays every time.
     */
    private fun applyChromaKey(bitmap: Bitmap, s: CamSettings) {
        val width = bitmap.width
        val height = bitmap.height
        val size = width * height
        if (size <= 0) return

        val buffer = pixelBuffer?.takeIf { it.size == size } ?: IntArray(size)
        pixelBuffer = buffer
        bitmap.getPixels(buffer, 0, width, 0, 0, width, height)

        val config = ChromaKey.Config(
            enabled = true,
            dominance = s.greenThreshold.coerceIn(10, 160),
            replacement = s.backgroundColor.toInt(),
        )
        ChromaKey.apply(buffer, config, backgroundPixels(width, height, s.backgroundImageUri))
        bitmap.setPixels(buffer, 0, width, 0, 0, width, height)
    }

    /** The chosen background image, scaled to the frame and cached. */
    private fun backgroundPixels(width: Int, height: Int, uri: String): IntArray? {
        if (uri.isBlank()) return null
        val key = "$uri@${width}x$height"
        backgroundCache?.let { (cachedKey, pixels) -> if (cachedKey == key) return pixels }

        val scaled = runCatching {
            context.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use { stream ->
                val original = android.graphics.BitmapFactory.decodeStream(stream)
                val resized = android.graphics.Bitmap.createScaledBitmap(original, width, height, true)
                if (resized !== original) original.recycle()
                resized
            }
        }.getOrNull() ?: return null

        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        scaled.recycle()
        backgroundCache = key to pixels
        return pixels
    }

    companion object {
        /**
         * The engine the running service owns. The activity attaches its
         * PreviewView here; it is cleared when the service stops.
         */
        @Volatile
        var instance: CameraEngine? = null
    }
}
