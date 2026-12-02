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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.osintgram.webcam.MainActivity
import com.osintgram.webcam.R
import com.osintgram.webcam.cam.AudioStreamer
import com.osintgram.webcam.cam.Broadcaster
import com.osintgram.webcam.cam.CameraEngine
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.net.WebServer
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Keeps the camera and the HTTP server alive while the app is in the
 * background or the screen is off: a foreground service with the camera and
 * microphone types, plus a partial wake lock.
 */
class WebcamService : LifecycleService() {

    companion object {
        private const val ACTION_START = "com.osintgram.webcam.action.START"
        private const val ACTION_STOP = "com.osintgram.webcam.action.STOP"
        private const val CHANNEL_ID = "webcam_server"
        private const val NOTIFICATION_ID = 42

        fun start(context: Context) {
            val intent = Intent(context, WebcamService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WebcamService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }

    private lateinit var engine: CameraEngine
    private lateinit var server: WebServer
    private lateinit var audioStreamer: AudioStreamer
    private val video = Broadcaster<ByteArray>(capacity = 1)
    private val audio = Broadcaster<ByteArray>(capacity = 8)

    private var wakeLock: PowerManager.WakeLock? = null
    private var ticker: ScheduledExecutorService? = null
    private var audioRunning = false
    private val main = Handler(Looper.getMainLooper())
    private var ticks = 0

    override fun onCreate() {
        super.onCreate()
        DiagnosticsLogger.log("service", "onCreate")

        createChannel()
        startForegroundWithType()
        acquireWakeLock()

        engine = CameraEngine(applicationContext)
        CameraEngine.instance = engine
        engine.onFrame = { jpeg -> video.publish(jpeg) }

        audioStreamer.onChunk = { chunk -> audio.publish(chunk) }

        server = WebServer(
            context = applicationContext,
            video = video,
            audio = audio,
            snapshot = { engine.lastFrame },
            onStartRequested = {
                main.post {
                    engine.start(this)
                    syncAudio(CamController.settings.value)
                }
            },
            onStopRequested = {
                // Give the HTTP response a moment to leave the phone.
                main.postDelayed({ stopSelf() }, 400)
            },
        )

        if (server.start()) {
            DiagnosticsLogger.log("service", "server on port ${server.port}")
        } else {
            CamController.updateState { it.copy(error = "Port ${Prefs.app.value.port} is busy") }
        }

        engine.start(this)
        syncAudio(CamController.settings.value)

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
        ticker?.shutdownNow()
        ticker = null
        runCatching { engine.shutdown() }
        if (CameraEngine.instance === engine) CameraEngine.instance = null
        runCatching { server.stop() }
        runCatching { audioStreamer.stop() }
        audioRunning = false
        releaseWakeLock()
        CamController.updateState {
            it.copy(running = false, fps = 0f, videoClients = 0, audioClients = 0, audioActive = false)
        }
        super.onDestroy()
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

    private fun startTicker() {
        val executor = Executors.newSingleThreadScheduledExecutor()
        ticker = executor
        executor.scheduleAtFixedRate({
            runCatching {
                val frames = engine.takeFrameCount()
                val ip = if (ticks % 5 == 0) localIpAddress() else CamController.state.value.ip
                ticks++
                CamController.updateState {
                    it.copy(
                        fps = frames.toFloat(),
                        videoClients = video.clientCount,
                        audioClients = audio.clientCount,
                        ip = ip,
                        port = server.port,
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
        } catch (e: Exception) {
            ""
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows the webcam URL while streaming"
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
        } catch (e: Exception) {
            // Missing camera permission or a blocked foreground start: report it
            // to the UI instead of crashing the app.
            DiagnosticsLogger.log("service", "startForeground failed: ${e.message}")
            CamController.updateState { it.copy(error = "Foreground service refused: ${e.message}") }
            stopSelf()
        }
    }

    private fun buildNotification(): Notification {
        val state = CamController.state.value
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WebcamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText("${state.url}  •  ${state.videoClients} client(s)")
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
