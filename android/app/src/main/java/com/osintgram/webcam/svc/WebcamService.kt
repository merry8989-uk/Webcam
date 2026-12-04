package com.osintgram.webcam.svc

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.osintgram.webcam.MainActivity
import com.osintgram.webcam.R
import com.osintgram.webcam.app.SessionManager
import com.osintgram.webcam.cam.AudioStreamer
import com.osintgram.webcam.cam.Broadcaster
import com.osintgram.webcam.cam.CameraEngine
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.CamState
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.core.SettingsValidator
import com.osintgram.webcam.net.HttpServer
import com.osintgram.webcam.net.WebServer
import com.osintgram.webcam.stream.StreamMetrics
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Owns the camera, the microphone and the HTTP server.
 *
 * A foreground service with the camera and microphone types plus a partial
 * wake lock, so streaming continues with the screen off. Stopping it revokes
 * every paired session and closes every stream.
 */
class WebcamService : LifecycleService() {

    companion object {
        private const val ACTION_START = "com.osintgram.webcam.action.START"
        private const val ACTION_STOP = "com.osintgram.webcam.action.STOP"
        private const val CHANNEL_ID = "webcam_server"
        private const val NOTIFICATION_ID = 42

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, WebcamService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WebcamService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    // Created eagerly. A `lateinit` property that nobody assigns only fails at
    // the first use, in production, on a user's phone — which is exactly what
    // 2.0.0 did. Anything that can be built without context is built here.
    private val audioStreamer = AudioStreamer()

    // These need the application context or the configured port, so they are
    // assigned at the top of onCreate, before anything can touch them.
    private lateinit var engine: CameraEngine
    private lateinit var http: HttpServer
    private lateinit var server: WebServer

    private val video = Broadcaster<ByteArray>(capacity = 1)
    private val audio = Broadcaster<ByteArray>(capacity = 8)
    private val metrics = StreamMetrics()

    private var wakeLock: PowerManager.WakeLock? = null
    private var ticker: ScheduledExecutorService? = null
    private var audioRunning = false
    private val main = Handler(Looper.getMainLooper())
    private var ticks = 0

    override fun onCreate() {
        super.onCreate()
        DiagnosticsLogger.log("service", "onCreate")
        isRunning = true

        createChannel()
        startForegroundWithType()
        acquireWakeLock()

        engine = CameraEngine(applicationContext)
        CameraEngine.instance = engine
        engine.onFrame = { jpeg -> video.publish(jpeg) }
        engine.onEncoded = { nanos, bytes ->
            metrics.onFrame(nanos, bytes, SystemClock.elapsedRealtime())
        }
        engine.onSkipped = { metrics.onDropped() }
        audioStreamer.onChunk = { chunk -> audio.publish(chunk) }

        val port = Prefs.app.value.port
        http = HttpServer(port, logger = { message -> DiagnosticsLogger.log("http", message) })
        server = WebServer(
            html = { readControlPage() },
            sessions = SessionManager.sessions,
            pairing = SessionManager.pairing,
            authorizer = SessionManager.authorizer,
            state = { CamController.state.value },
            settings = { CamController.settings.value },
            capabilities = { capabilities() },
            applySettings = { input -> applySettings(input) },
            video = video,
            audio = audio,
            snapshot = { engine.lastFrame },
            metrics = { metrics.snapshot(CamController.state.value.fps) },
            onStart = { main.post { startCamera() } },
            onStop = { main.post { stopCamera() } },
            legacyEnabled = true,
        )
        http.handler = server

        if (http.start()) {
            DiagnosticsLogger.log("service", "server on port ${http.boundPort}")
            CamController.updateState { it.copy(port = http.boundPort, error = null) }
        } else {
            CamController.updateState {
                it.copy(error = "Port $port is in use. Change it in Settings.")
            }
        }

        startCamera()

        lifecycleScope.launch {
            CamController.settings.drop(1).collect { settings ->
                engine.apply(settings)
                syncAudio(settings)
            }
        }

        startTicker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        DiagnosticsLogger.log("service", "onDestroy")
        isRunning = false
        ticker?.shutdownNow()
        ticker = null
        runCatching { engine.shutdown() }
        if (CameraEngine.instance === engine) CameraEngine.instance = null
        runCatching { http.stop() }
        runCatching { audioStreamer.stop() }
        audioRunning = false
        // Paired devices survive a stop now; only the live code is dropped.
        SessionManager.forgetCode()
        metrics.reset()
        releaseWakeLock()
        CamController.updateState {
            it.copy(
                running = false, fps = 0f, videoClients = 0, audioClients = 0,
                audioActive = false, audioLevel = 0f, pairedDevices = 0,
            )
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------ camera ----

    private fun startCamera() {
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.CAMERA,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            CamController.updateState {
                it.copy(error = "Camera permission is not granted.")
            }
            return
        }
        engine.start(this)
        syncAudio(CamController.settings.value)
    }

    private fun stopCamera() {
        engine.stop()
        audioStreamer.stop()
        audioRunning = false
        CamController.updateState {
            it.copy(running = false, fps = 0f, audioActive = false, audioLevel = 0f)
        }
        refreshNotification()
    }

    private fun syncAudio(settings: CamSettings) {
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        val wanted = settings.audioEnabled && granted
        audioStreamer.gain = settings.audioGain
        when {
            wanted && !audioRunning -> audioRunning = audioStreamer.start()
            !wanted && audioRunning -> {
                audioStreamer.stop()
                audioRunning = false
            }
        }
        CamController.updateState { it.copy(audioActive = audioRunning) }
    }

    // -------------------------------------------------------------- api ----

    private fun capabilities(): SettingsValidator.Capabilities {
        val live = CamController.state.value
        return SettingsValidator.Capabilities(
            minIso = live.minIso,
            maxIso = live.maxIso,
            minExposureNs = live.minExposureNs,
            maxExposureNs = live.maxExposureNs,
            maxZoom = live.maxZoom.coerceAtLeast(1f),
            supportsManualExposure = live.maxIso > live.minIso,
            supportsManualFocus = true,
            supportsTorch = true,
        )
    }

    private fun applySettings(input: Map<String, String>): SettingsValidator.Outcome {
        val outcome = SettingsValidator.apply(
            CamController.settings.value, input, capabilities(),
        )
        if (outcome.changed) CamController.update { outcome.settings }
        if (outcome.rejected.isNotEmpty()) {
            DiagnosticsLogger.log("api", "rejected settings: ${outcome.rejected.joinToString()}")
        }
        return outcome
    }

    private fun readControlPage(): String =
        applicationContext.resources.openRawResource(R.raw.control).use {
            it.readBytes().toString(Charsets.UTF_8)
        }

    // ----------------------------------------------------------- ticker ----

    private fun startTicker() {
        val executor = Executors.newSingleThreadScheduledExecutor()
        ticker = executor
        executor.scheduleAtFixedRate({
            runCatching {
                val frames = engine.takeFrameCount()
                val ip = if (ticks % 5 == 0) localIpAddress() else CamController.state.value.ip
                ticks++
                val level = if (audioRunning) audioStreamer.level else 0f
                CamController.updateState {
                    it.copy(
                        fps = frames.toFloat(),
                        videoClients = video.clientCount,
                        audioClients = audio.clientCount,
                        audioLevel = level,
                        pairedDevices = SessionManager.pairedCount(),
                        ip = ip,
                        port = http.boundPort,
                    )
                }
                refreshNotification()
            }
        }, 1, 1, TimeUnit.SECONDS)
    }

    private fun localIpAddress(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return ""
            for (networkInterface in interfaces) {
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                for (address in networkInterface.inetAddresses) {
                    if (address is Inet4Address && !address.isLoopbackAddress) {
                        return address.hostAddress ?: ""
                    }
                }
            }
            ""
        } catch (error: Exception) {
            ""
        }
    }

    // ----------------------------------------------------- notification ----

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows the webcam URL and pairing state while streaming"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startForegroundWithType() {
        val cameraGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        val audioGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        var type = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cameraGranted) {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            if (audioGranted) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type)
        } catch (error: Exception) {
            DiagnosticsLogger.log("service", "startForeground failed: ${error.javaClass.simpleName}")
            CamController.updateState {
                it.copy(error = "Android refused the foreground service: ${error.message}")
            }
            stopSelf()
        }
    }

    private fun buildNotification(): Notification {
        val live = CamController.state.value
        val status = when {
            !live.running -> "Camera stopped"
            live.videoClients > 0 -> "${live.videoClients} client(s) watching"
            live.pairedDevices > 0 -> "Paired, waiting for a viewer"
            else -> "Waiting for pairing"
        }
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, WebcamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText("${live.url}  •  $status")
            .setSmallIcon(R.drawable.ic_stat_webcam)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun refreshNotification() {
        if (!Prefs.app.value.notificationsEnabled) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        runCatching { manager.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun acquireWakeLock() {
        val power = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "webcam:stream").apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }
    }

    private fun releaseWakeLock() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }
}
