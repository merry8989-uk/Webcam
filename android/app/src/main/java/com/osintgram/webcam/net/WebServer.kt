package com.osintgram.webcam.net

import android.content.Context
import com.osintgram.webcam.R
import com.osintgram.webcam.cam.AudioStreamer
import com.osintgram.webcam.cam.Broadcaster
import com.osintgram.webcam.core.AwbMode
import com.osintgram.webcam.core.CamController
import com.osintgram.webcam.core.DiagnosticsLogger
import com.osintgram.webcam.core.FocusMode
import com.osintgram.webcam.core.Lens
import com.osintgram.webcam.core.Prefs
import com.osintgram.webcam.core.ResolutionPreset
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The routes the phone serves.
 *
 *   /                control panel (HTML)
 *   /video           MJPEG stream, opens in a browser, VLC or OBS
 *   /snapshot.jpg    one JPEG
 *   /audio           live WAV (48 kHz mono PCM16)
 *   /api/state       JSON: settings + live state
 *   /api/set?...     change any setting, returns the new state
 *   /api/start|stop  start or stop the camera remotely
 */
class WebServer(
    private val context: Context,
    private val video: Broadcaster<ByteArray>,
    private val audio: Broadcaster<ByteArray>,
    private val snapshot: () -> ByteArray?,
    private val onStartRequested: () -> Unit,
    private val onStopRequested: () -> Unit,
) {

    private val server = HttpServer(Prefs.app.value.port) { request, out -> route(request, out) }

    val port: Int get() = server.boundPort

    fun start(): Boolean = server.start()

    fun stop() = server.stop()

    private fun route(request: HttpServer.Request, out: OutputStream) {
        try {
            when (request.path) {
                "/", "/index.html", "/control" -> serveControlPage(out)
                "/video", "/stream.mjpg", "/mjpeg" -> serveMjpeg(out)
                "/snapshot.jpg", "/snapshot" -> serveSnapshot(out)
                "/audio", "/audio.wav" -> serveWav(out)
                "/api/state" -> serveJson(out)
                "/api/set" -> {
                    applyQuery(request.query)
                    serveJson(out)
                }
                "/api/start" -> {
                    onStartRequested()
                    serveJson(out)
                }
                "/api/stop" -> {
                    onStopRequested()
                    serveJson(out)
                }
                "/health" -> HttpServer.writeResponse(out, 200, "text/plain", "ok".toByteArray())
                "/favicon.ico" -> HttpServer.writeResponse(out, 204, "text/plain", ByteArray(0))
                else -> HttpServer.writeResponse(
                    out, 404, "text/plain", "not found".toByteArray(),
                )
            }
        } catch (e: Exception) {
            DiagnosticsLogger.log("http", "route ${request.path} failed: ${e.message}")
        }
    }

    private fun serveControlPage(out: OutputStream) {
        val html = context.resources.openRawResource(R.raw.control).use {
            it.readBytes().toString(Charsets.UTF_8)
        }
        HttpServer.writeResponse(out, 200, "text/html; charset=utf-8", html.toByteArray())
    }

    private fun serveSnapshot(out: OutputStream) {
        val jpeg = snapshot()
        if (jpeg == null) {
            HttpServer.writeResponse(out, 503, "text/plain", "no frame yet".toByteArray())
        } else {
            HttpServer.writeResponse(out, 200, "image/jpeg", jpeg)
        }
    }

    private fun serveMjpeg(out: OutputStream) {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: multipart/x-mixed-replace; boundary=frame\r\n" +
            "Cache-Control: no-store, no-cache, must-revalidate\r\n" +
            "Pragma: no-cache\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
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
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            // Client went away.
        } finally {
            video.unsubscribe(queue)
        }
    }

    private fun serveWav(out: OutputStream) {
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: audio/wav\r\n" +
            "Cache-Control: no-store\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray())
        out.write(wavHeader())
        out.flush()

        val queue = audio.subscribe()
        try {
            while (true) {
                val chunk = queue.take()
                out.write(chunk)
                out.flush()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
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
        val byteRate = rate * channels * bits / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(-1)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(channels.toShort())
        header.putInt(rate)
        header.putInt(byteRate)
        header.putShort((channels * bits / 8).toShort())
        header.putShort(bits.toShort())
        header.put("data".toByteArray())
        header.putInt(-1)
        return header.array()
    }

    private fun serveJson(out: OutputStream) {
        HttpServer.writeResponse(out, 200, "application/json", stateJson().toByteArray())
    }

    private fun stateJson(): String {
        val s = CamController.settings.value
        val st = CamController.state.value

        val camera = JSONObject()
            .put("lens", s.lens.id)
            .put("resolution", s.resolution.id)
            .put("fps", s.fps)
            .put("quality", s.quality)
            .put("mirror", s.mirror)
            .put("rotation", s.rotation)
            .put("zoom", s.zoom.toDouble())
            .put("torch", s.torch)
            .put("manualExposure", s.manualExposure)
            .put("iso", s.iso)
            .put("exposureNs", s.exposureNs)
            .put("exposureCompensation", s.exposureCompensation)
            .put("awb", s.awbMode.id)
            .put("wbGainR", s.wbGainR.toDouble())
            .put("wbGainB", s.wbGainB.toDouble())
            .put("focus", s.focusMode.id)
            .put("focusDistance", s.focusDistance.toDouble())
            .put("audio", s.audioEnabled)
            .put("audioGain", s.audioGain.toDouble())

        return JSONObject()
            .put("running", st.running)
            .put("error", st.error ?: JSONObject.NULL)
            .put("url", st.url)
            .put("width", st.width)
            .put("height", st.height)
            .put("fps", st.fps.toDouble())
            .put("videoClients", st.videoClients)
            .put("audioClients", st.audioClients)
            .put("maxZoom", st.maxZoom.toDouble())
            .put("minIso", st.minIso)
            .put("maxIso", st.maxIso)
            .put("minExposureNs", st.minExposureNs)
            .put("maxExposureNs", st.maxExposureNs)
            .put("audioActive", st.audioActive)
            .put("device", st.device)
            .put("android", st.android)
            .put("camera", camera)
            .put("resolutions", JSONArray(ResolutionPreset.entries.map { it.id }))
            .put("lenses", JSONArray(Lens.entries.map { it.id }))
            .put("awbModes", JSONArray(AwbMode.entries.map { it.id }))
            .put("focusModes", JSONArray(FocusMode.entries.map { it.id }))
            .toString()
    }

    private fun applyQuery(query: Map<String, String>) {
        if (query.isEmpty()) return
        CamController.update { s ->
            var n = s
            query["zoom"]?.toFloatOrNull()?.let { n = n.copy(zoom = it) }
            query["mirror"]?.let { n = n.copy(mirror = it.asBool() ?: n.mirror) }
            query["torch"]?.let { n = n.copy(torch = it.asBool() ?: n.torch) }
            query["rotation"]?.toIntOrNull()?.let { n = n.copy(rotation = it) }
            query["quality"]?.toIntOrNull()?.let { n = n.copy(quality = it.coerceIn(30, 100)) }
            query["fps"]?.toIntOrNull()?.let { n = n.copy(fps = it.coerceIn(5, 60)) }
            query["resolution"]?.let { n = n.copy(resolution = ResolutionPreset.from(it)) }
            query["lens"]?.let { n = n.copy(lens = Lens.from(it)) }
            query["audio"]?.let { n = n.copy(audioEnabled = it.asBool() ?: n.audioEnabled) }
            query["audioGain"]?.toFloatOrNull()?.let { n = n.copy(audioGain = it.coerceIn(0f, 4f)) }
            query["manual"]?.let { n = n.copy(manualExposure = it.asBool() ?: n.manualExposure) }
            query["iso"]?.toIntOrNull()?.let { n = n.copy(iso = it.coerceIn(1, 25600)) }
            query["exposureUs"]?.toLongOrNull()?.let {
                n = n.copy(exposureNs = (it * 1000L).coerceAtLeast(100L))
            }
            query["ev"]?.toIntOrNull()?.let { n = n.copy(exposureCompensation = it.coerceIn(-12, 12)) }
            query["awb"]?.let { n = n.copy(awbMode = AwbMode.from(it)) }
            query["gainR"]?.toFloatOrNull()?.let { n = n.copy(wbGainR = it.coerceIn(0.1f, 4f)) }
            query["gainB"]?.toFloatOrNull()?.let { n = n.copy(wbGainB = it.coerceIn(0.1f, 4f)) }
            query["focus"]?.let { n = n.copy(focusMode = FocusMode.from(it)) }
            query["focusDistance"]?.toFloatOrNull()?.let {
                n = n.copy(focusDistance = it.coerceIn(0f, 20f))
            }
            n
        }
    }

    private fun String.asBool(): Boolean? = when (lowercase()) {
        "1", "true", "on", "yes" -> true
        "0", "false", "off", "no" -> false
        else -> null
    }
}
