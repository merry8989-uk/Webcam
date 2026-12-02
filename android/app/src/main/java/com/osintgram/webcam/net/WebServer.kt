package com.osintgram.webcam.net

import com.osintgram.webcam.cam.AudioStreamer
import com.osintgram.webcam.cam.Broadcaster
import com.osintgram.webcam.core.AwbMode
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.CamState
import com.osintgram.webcam.core.FocusMode
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.core.ResolutionPreset
import com.osintgram.webcam.core.SettingsValidator
import com.osintgram.webcam.security.PairingManager
import com.osintgram.webcam.security.RequestAuthorizer
import com.osintgram.webcam.security.SessionStore
import com.osintgram.webcam.stream.StreamMetrics
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The phone's routes.
 *
 * Public: the control page and a non-sensitive health check.
 * Authenticated: every stream, snapshot, state and control route, in both the
 * v2 API and the legacy paths kept for existing clients.
 *
 *   GET    /                          control page (pairs itself)
 *   GET    /health                    "ok"
 *   GET    /api/v2/health             {status, apiVersion, paired}
 *   POST   /api/v2/pair               {code, device} -> token + cookie
 *   POST   /api/v2/session/revoke     drop this session
 *   GET    /api/v2/state              full state
 *   PATCH  /api/v2/camera/settings    validated settings
 *   POST   /api/v2/stream/start|stop
 *   GET    /api/v2/stream/video|audio, /api/v2/snapshot.jpg
 *
 * Legacy (authenticated, kept for the current browser page and receiver):
 *   /video /stream.mjpg /mjpeg /audio /audio.wav /snapshot.jpg /snapshot
 *   /api/state /api/set /api/start /api/stop
 */
class WebServer(
    private val html: () -> String,
    private val sessions: SessionStore,
    private val pairing: PairingManager,
    private val authorizer: RequestAuthorizer,
    private val state: () -> CamState,
    private val settings: () -> CamSettings,
    private val capabilities: () -> SettingsValidator.Capabilities,
    private val applySettings: (Map<String, String>) -> SettingsValidator.Outcome,
    private val video: Broadcaster<ByteArray>,
    private val audio: Broadcaster<ByteArray>,
    private val snapshot: () -> ByteArray?,
    private val metrics: () -> StreamMetrics.Snapshot,
    private val onStart: () -> Unit,
    private val onStop: () -> Unit,
    private val legacyEnabled: Boolean = true,
) : HttpServer.Handler {

    override fun handle(request: HttpServer.Request, out: OutputStream) {
        val methods = ROUTES[request.path]
        if (methods == null) {
            HttpServer.writeError(out, 404, "NOT_FOUND", "No such route.")
            return
        }
        if (request.method !in methods) {
            HttpServer.writeError(
                out, 405, "METHOD_NOT_ALLOWED",
                "This route accepts ${methods.joinToString("/")}.",
            )
            return
        }

        var session: SessionStore.Session? = null
        if (!RequestAuthorizer.isPublic(request.path)) {
            when (val verdict = authorizer.authorize(request.headers)) {
                is RequestAuthorizer.Verdict.Denied -> {
                    HttpServer.writeError(out, verdict.status, verdict.code, verdict.message)
                    return
                }
                is RequestAuthorizer.Verdict.Allowed -> session = verdict.session
            }
        }

        try {
            when (request.path) {
                "/", "/index.html", "/control" -> servePage(out)
                "/health" -> HttpServer.writeResponse(out, 200, "text/plain", "ok".toByteArray())
                "/api/v2/health" -> serveHealth(out)
                "/api/v2/pair" -> pair(request, out)
                "/api/v2/session/revoke" -> revoke(session, out)
                "/api/v2/state" -> serveJson(out, stateJsonV2(session))
                "/api/v2/camera/settings" -> updateSettings(request, out)
                "/api/v2/stream/start" -> {
                    onStart()
                    serveJson(out, stateJsonV2(session))
                }
                "/api/v2/stream/stop" -> {
                    onStop()
                    serveJson(out, stateJsonV2(session))
                }
                "/api/v2/stream/video", "/video", "/stream.mjpg", "/mjpeg" -> serveMjpeg(out)
                "/api/v2/stream/audio", "/audio", "/audio.wav" -> serveWav(out)
                "/api/v2/snapshot.jpg", "/snapshot.jpg", "/snapshot" -> serveSnapshot(out)
                "/api/state" -> serveJson(out, stateJsonLegacy())
                "/api/set" -> {
                    applySettings(request.query)
                    serveJson(out, stateJsonLegacy())
                }
                "/api/start" -> {
                    onStart()
                    serveJson(out, stateJsonLegacy())
                }
                "/api/stop" -> {
                    onStop()
                    serveJson(out, stateJsonLegacy())
                }
                else -> HttpServer.writeError(out, 404, "NOT_FOUND", "No such route.")
            }
        } catch (error: Exception) {
            HttpServer.writeError(
                out, 500, "INTERNAL_ERROR",
                "The phone could not complete that request.",
            )
        }
    }

    // ------------------------------------------------------------- public ----

    private fun servePage(out: OutputStream) {
        HttpServer.writeResponse(
            out, 200, "text/html; charset=utf-8", html().toByteArray(Charsets.UTF_8),
            listOf(
                "Content-Security-Policy: default-src 'self'; img-src 'self' data:; " +
                    "style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; " +
                    "connect-src 'self'",
            ),
        )
    }

    private fun serveHealth(out: OutputStream) {
        val json = JSONObject()
            .put("status", "ok")
            .put("apiVersion", 2)
            .put("paired", sessions.count() > 0)
        serveJson(out, json.toString())
    }

    private fun pair(request: HttpServer.Request, out: OutputStream) {
        val body = runCatching { JSONObject(request.body) }.getOrNull()
        val code = body?.optString("code").orEmpty()
            .ifBlank { request.query["code"].orEmpty() }
        val device = body?.optString("device").orEmpty()
            .ifBlank { request.query["device"].orEmpty() }

        when (pairing.verify(code)) {
            PairingManager.Verdict.OK -> {
                val session = sessions.issue(device)
                val json = JSONObject()
                    .put("apiVersion", 2)
                    .put("token", session.token)
                    .put("deviceName", session.deviceName)
                    .put("expiresAt", session.expiresAt)
                HttpServer.writeResponse(
                    out, 200, "application/json", json.toString().toByteArray(),
                    listOf(cookieHeader(session)),
                )
            }
            PairingManager.Verdict.WRONG -> HttpServer.writeError(
                out, 401, "PAIRING_CODE_WRONG",
                "That code is not right. ${pairing.attemptsRemaining()} attempt(s) left.",
            )
            PairingManager.Verdict.EXPIRED -> HttpServer.writeError(
                out, 401, "PAIRING_CODE_EXPIRED",
                "The code expired. Generate a new one on the phone.",
            )
            PairingManager.Verdict.TOO_MANY_ATTEMPTS -> HttpServer.writeError(
                out, 429, "PAIRING_LOCKED",
                "Too many attempts. Generate a new code on the phone.",
            )
        }
    }

    private fun revoke(session: SessionStore.Session?, out: OutputStream) {
        if (session != null) sessions.revoke(session.token)
        HttpServer.writeResponse(
            out, 200, "application/json",
            JSONObject().put("revoked", true).toString().toByteArray(),
            listOf("Set-Cookie: ${RequestAuthorizer.COOKIE_NAME}=; Path=/; Max-Age=0; HttpOnly"),
        )
    }

    private fun updateSettings(request: HttpServer.Request, out: OutputStream) {
        val body = runCatching { JSONObject(request.body) }.getOrNull()
        if (body == null) {
            HttpServer.writeError(out, 400, "BAD_REQUEST", "Send a JSON object of settings.")
            return
        }
        val input = LinkedHashMap<String, String>()
        for (key in body.keys()) input[key] = body.opt(key).toString()
        val outcome = applySettings(input)
        val json = JSONObject(stateJsonV2(null))
        json.put("applied", JSONArray(outcome.applied))
        json.put("rejected", JSONArray(outcome.rejected))
        serveJson(out, json.toString())
    }

    // ------------------------------------------------------------- media ----

    private fun serveSnapshot(out: OutputStream) {
        val jpeg = snapshot()
        if (jpeg == null) {
            HttpServer.writeError(out, 503, "NO_FRAME", "The camera has not produced a frame yet.")
            return
        }
        HttpServer.writeResponse(out, 200, "image/jpeg", jpeg)
    }

    private fun serveMjpeg(out: OutputStream) {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n" +
            "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
            "Pragma: no-cache\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.flush()

        val queue = video.subscribe()
        try {
            while (true) {
                val jpeg = queue.take()
                out.write("--frame\r\nContent-Type: image/jpeg\r\n".toByteArray())
                out.write("Content-Length: ${jpeg.size}\r\n\r\n".toByteArray())
                out.write(jpeg)
                out.write("\r\n".toByteArray())
                out.flush()
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            // Client went away.
        } finally {
            video.unsubscribe(queue)
        }
    }

    private fun serveWav(out: OutputStream) {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: audio/wav\r\n" +
            "Cache-Control: no-store\r\n" +
            "X-Content-Type-Options: nosniff\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(wavHeader())
        out.flush()

        val queue = audio.subscribe()
        try {
            while (true) {
                out.write(queue.take())
                out.flush()
            }
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Exception) {
            // Client went away.
        } finally {
            audio.unsubscribe(queue)
        }
    }

    /** 44-byte WAV header with unknown (0xFFFFFFFF) lengths: this is a live stream. */
    private fun wavHeader(): ByteArray {
        val rate = AudioStreamer.SAMPLE_RATE
        val channels = AudioStreamer.CHANNELS
        val bits = AudioStreamer.BITS
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(-1)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(rate)
        header.putInt(rate * channels * bits / 8)
        header.putShort((channels * bits / 8).toShort())
        header.putShort(bits.toShort())
        header.put("data".toByteArray())
        header.putInt(-1)
        return header.array()
    }

    // -------------------------------------------------------------- json ----

    private fun serveJson(out: OutputStream, body: String) {
        HttpServer.writeResponse(out, 200, "application/json", body.toByteArray())
    }

    private fun cookieHeader(session: SessionStore.Session): String {
        val maxAge = ((session.expiresAt - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
        return "Set-Cookie: ${RequestAuthorizer.COOKIE_NAME}=${session.token}; " +
            "Path=/; HttpOnly; SameSite=Strict; Max-Age=$maxAge"
    }

    /** Blueprint §8 shape: versioned, grouped, measured. */
    fun stateJsonV2(session: SessionStore.Session?): String {
        val current = settings()
        val live = state()
        val caps = capabilities()
        val snapshot = metrics()

        val stream = JSONObject()
            .put("running", live.running)
            .put("transport", "mjpeg")
            .put("width", live.width)
            .put("height", live.height)
            .put("measuredFps", live.fps.toDouble())
            .put("droppedFrames", snapshot.droppedFrames)
            .put("framesSent", snapshot.framesSent)
            .put("encodeMsMedian", snapshot.encodeMsMedian.toDouble())
            .put("encodeMsP95", snapshot.encodeMsP95.toDouble())
            .put("kbps", snapshot.kbps)
            .put("videoClients", live.videoClients)
            .put("audioClients", live.audioClients)
            .put("audioActive", live.audioActive)

        val camera = JSONObject()
            .put("lens", current.lens.id)
            .put("resolution", current.resolution.id)
            .put("requestedFps", current.fps)
            .put("actualWidth", live.width)
            .put("actualHeight", live.height)
            .put("quality", current.quality)
            .put("mirror", current.mirror)
            .put("rotation", current.rotation)
            .put("zoom", current.zoom.toDouble())
            .put("maxZoom", live.maxZoom.toDouble())
            .put("torch", current.torch)
            .put("manualExposure", current.manualExposure)
            .put("iso", current.iso)
            .put("minIso", caps.minIso)
            .put("maxIso", caps.maxIso)
            .put("exposureNs", current.exposureNs)
            .put("minExposureNs", caps.minExposureNs)
            .put("maxExposureNs", caps.maxExposureNs)
            .put("exposureCompensation", current.exposureCompensation)
            .put("awb", current.awbMode.id)
            .put("wbGainR", current.wbGainR.toDouble())
            .put("wbGainB", current.wbGainB.toDouble())
            .put("focus", current.focusMode.id)
            .put("focusDistance", current.focusDistance.toDouble())
            .put("audio", current.audioEnabled)
            .put("audioGain", current.audioGain.toDouble())
            .put(
                "capabilities",
                JSONObject()
                    .put("manualExposure", caps.supportsManualExposure)
                    .put("manualFocus", caps.supportsManualFocus)
                    .put("torch", caps.supportsTorch),
            )

        val sessionJson = JSONObject()
            .put("authenticated", session != null)
            .put("pairedDeviceName", session?.deviceName ?: JSONObject.NULL)
            .put("pairedDevices", sessions.count())

        return JSONObject()
            .put("apiVersion", 2)
            .put("session", sessionJson)
            .put("stream", stream)
            .put("camera", camera)
            .put("url", live.url)
            .put("device", live.device)
            .put("android", live.android)
            .put("error", live.error ?: JSONObject.NULL)
            .put("resolutions", JSONArray(ResolutionPreset.entries.map { it.id }))
            .put("lenses", JSONArray(Lens.entries.map { it.id }))
            .put("awbModes", JSONArray(AwbMode.entries.map { it.id }))
            .put("focusModes", JSONArray(FocusMode.entries.map { it.id }))
            .toString()
    }

    /** Exactly the shape the 1.0 browser page and receivers already parse. */
    fun stateJsonLegacy(): String {
        val current = settings()
        val live = state()
        val caps = capabilities()

        val camera = JSONObject()
            .put("lens", current.lens.id)
            .put("resolution", current.resolution.id)
            .put("fps", current.fps)
            .put("quality", current.quality)
            .put("mirror", current.mirror)
            .put("rotation", current.rotation)
            .put("zoom", current.zoom.toDouble())
            .put("torch", current.torch)
            .put("manualExposure", current.manualExposure)
            .put("iso", current.iso)
            .put("exposureNs", current.exposureNs)
            .put("exposureCompensation", current.exposureCompensation)
            .put("awb", current.awbMode.id)
            .put("wbGainR", current.wbGainR.toDouble())
            .put("wbGainB", current.wbGainB.toDouble())
            .put("focus", current.focusMode.id)
            .put("focusDistance", current.focusDistance.toDouble())
            .put("audio", current.audioEnabled)
            .put("audioGain", current.audioGain.toDouble())

        return JSONObject()
            .put("running", live.running)
            .put("error", live.error ?: JSONObject.NULL)
            .put("url", live.url)
            .put("width", live.width)
            .put("height", live.height)
            .put("fps", live.fps.toDouble())
            .put("videoClients", live.videoClients)
            .put("audioClients", live.audioClients)
            .put("maxZoom", live.maxZoom.toDouble())
            .put("minIso", caps.minIso)
            .put("maxIso", caps.maxIso)
            .put("minExposureNs", caps.minExposureNs)
            .put("maxExposureNs", caps.maxExposureNs)
            .put("audioActive", live.audioActive)
            .put("device", live.device)
            .put("android", live.android)
            .put("camera", camera)
            .put("resolutions", JSONArray(ResolutionPreset.entries.map { it.id }))
            .put("lenses", JSONArray(Lens.entries.map { it.id }))
            .put("awbModes", JSONArray(AwbMode.entries.map { it.id }))
            .put("focusModes", JSONArray(FocusMode.entries.map { it.id }))
            .toString()
    }

    companion object {
        private val LEGACY_ONLY = setOf(
            "/video", "/stream.mjpg", "/mjpeg", "/audio", "/audio.wav",
            "/snapshot.jpg", "/snapshot", "/api/state", "/api/set",
            "/api/start", "/api/stop",
        )

        private val ROUTES: Map<String, Set<String>> = buildMap {
            put("/", setOf("GET"))
            put("/index.html", setOf("GET"))
            put("/control", setOf("GET"))
            put("/health", setOf("GET"))
            put("/api/v2/health", setOf("GET"))
            put("/api/v2/pair", setOf("POST"))
            put("/api/v2/session/revoke", setOf("POST"))
            put("/api/v2/state", setOf("GET"))
            put("/api/v2/camera/settings", setOf("PATCH"))
            put("/api/v2/stream/start", setOf("POST"))
            put("/api/v2/stream/stop", setOf("POST"))
            put("/api/v2/stream/video", setOf("GET"))
            put("/api/v2/stream/audio", setOf("GET"))
            put("/api/v2/snapshot.jpg", setOf("GET"))
            put("/video", setOf("GET"))
            put("/stream.mjpg", setOf("GET"))
            put("/mjpeg", setOf("GET"))
            put("/audio", setOf("GET"))
            put("/audio.wav", setOf("GET"))
            put("/snapshot.jpg", setOf("GET"))
            put("/snapshot", setOf("GET"))
            put("/api/state", setOf("GET"))
            put("/api/set", setOf("GET"))
            put("/api/start", setOf("GET", "POST"))
            put("/api/stop", setOf("GET", "POST"))
        }

        fun isLegacyPath(path: String): Boolean = path in LEGACY_ONLY
    }
}
