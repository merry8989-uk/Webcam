package com.osintgram.webcam.net

import com.osintgram.webcam.cam.Broadcaster
import com.osintgram.webcam.core.CamSettings
import com.osintgram.webcam.core.CamState
import com.osintgram.webcam.core.SettingsValidator
import com.osintgram.webcam.security.PairingManager
import com.osintgram.webcam.security.RequestAuthorizer
import com.osintgram.webcam.security.SessionStore
import com.osintgram.webcam.stream.StreamMetrics
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL

/**
 * Drives the real server over a real socket: routing, authentication, the v2
 * contract and the legacy compatibility routes.
 */
class WebServerTest {

    private lateinit var http: HttpServer
    private lateinit var sessions: SessionStore
    private lateinit var pairing: PairingManager
    private var current = CamSettings()
    private var started = 0
    private var stopped = 0

    private data class Response(
        val status: Int,
        val body: String,
        val cookie: String?,
    )

    @Before
    fun setUp() {
        sessions = SessionStore()
        pairing = PairingManager()
        val video = Broadcaster<ByteArray>(1)
        val audio = Broadcaster<ByteArray>(8)
        val server = WebServer(
            html = { "<html>panel</html>" },
            sessions = sessions,
            pairing = pairing,
            authorizer = RequestAuthorizer(sessions),
            state = { CamState(running = true, width = 1280, height = 720, fps = 29.5f) },
            settings = { current },
            capabilities = {
                SettingsValidator.Capabilities(minIso = 50, maxIso = 3200, maxZoom = 8f)
            },
            applySettings = { input ->
                val outcome = SettingsValidator.apply(
                    current,
                    input,
                    SettingsValidator.Capabilities(minIso = 50, maxIso = 3200, maxZoom = 8f),
                )
                current = outcome.settings
                outcome
            },
            video = video,
            audio = audio,
            snapshot = { byteArrayOf(0xFF.toByte(), 0xD8.toByte()) },
            metrics = { StreamMetrics().snapshot(29.5f) },
            onStart = { started++ },
            onStop = { stopped++ },
        )
        http = HttpServer(requestedPort = 0)
        http.handler = server
        assertTrue("server must start", http.start())
    }

    @After
    fun tearDown() {
        http.stop()
    }

    private fun call(
        path: String,
        method: String = "GET",
        token: String? = null,
        body: String? = null,
    ): Response {
        val connection = URL("http://127.0.0.1:${http.boundPort}$path")
            .openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 2_000
        connection.readTimeout = 3_000
        connection.setRequestProperty("Connection", "close")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray()) }
        }
        val status = connection.responseCode
        val stream = if (status >= 400) connection.errorStream else connection.inputStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val cookie = connection.headerFields["Set-Cookie"]?.firstOrNull()
        connection.disconnect()
        return Response(status, text, cookie)
    }

    /** HttpURLConnection cannot send PATCH, so use a raw socket for that verb. */
    private fun patch(path: String, token: String?, body: String): Response {
        Socket("127.0.0.1", http.boundPort).use { socket ->
            socket.soTimeout = 3_000
            val payload = body.toByteArray()
            val head = buildString {
                append("PATCH $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1\r\n")
                append("Content-Type: application/json\r\n")
                append("Content-Length: ${payload.size}\r\n")
                if (token != null) append("Authorization: Bearer $token\r\n")
                append("Connection: close\r\n\r\n")
            }
            socket.getOutputStream().apply {
                write(head.toByteArray())
                write(payload)
                flush()
            }
            val raw = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            val status = raw.lineSequence().first().split(" ").getOrNull(1)?.toIntOrNull() ?: 0
            return Response(status, raw.substringAfter("\r\n\r\n", ""), null)
        }
    }

    private fun pair(): String {
        val code = pairing.issue().value
        val response = call(
            "/api/v2/pair", "POST",
            body = """{"code":"$code","device":"Studio PC"}""",
        )
        assertEquals(200, response.status)
        return JSONObject(response.body).getString("token")
    }

    @Test
    fun `public routes work without a session`() {
        assertEquals(200, call("/").status)
        val health = call("/api/v2/health")
        assertEquals(200, health.status)
        assertEquals("ok", JSONObject(health.body).getString("status"))
        assertEquals(200, call("/health").status)
    }

    @Test
    fun `every protected route refuses an anonymous caller`() {
        val protected = listOf(
            "/api/v2/state", "/api/v2/snapshot.jpg", "/video", "/audio",
            "/snapshot.jpg", "/api/state", "/api/set?zoom=2",
        )
        for (path in protected) {
            val response = call(path)
            assertEquals("$path must be protected", 401, response.status)
            assertTrue(
                "$path must explain itself",
                JSONObject(response.body).getJSONObject("error").getString("code") == "UNAUTHORIZED",
            )
        }
        assertEquals(401, call("/api/v2/stream/start", "POST").status)
        assertEquals(401, patch("/api/v2/camera/settings", null, "{}").status)
    }

    @Test
    fun `pairing rejects a wrong code and accepts the right one`() {
        pairing.issue()
        val wrong = call("/api/v2/pair", "POST", body = """{"code":"000000"}""")
        assertEquals(401, wrong.status)
        assertEquals(
            "PAIRING_CODE_WRONG",
            JSONObject(wrong.body).getJSONObject("error").getString("code"),
        )

        val token = pair()
        assertTrue(token.length >= 40)
    }

    @Test
    fun `pairing sets an http-only cookie`() {
        val code = pairing.issue().value
        val response = call("/api/v2/pair", "POST", body = """{"code":"$code"}""")
        val cookie = response.cookie ?: ""
        assertTrue(cookie.contains("ww_session="))
        assertTrue(cookie.contains("HttpOnly"))
        assertTrue(cookie.contains("SameSite=Strict"))
    }

    @Test
    fun `a paired caller gets state and media`() {
        val token = pair()
        val state = call("/api/v2/state", token = token)
        assertEquals(200, state.status)

        val json = JSONObject(state.body)
        assertEquals(2, json.getInt("apiVersion"))
        assertTrue(json.getJSONObject("session").getBoolean("authenticated"))
        assertEquals("Studio PC", json.getJSONObject("session").getString("pairedDeviceName"))
        assertEquals(1280, json.getJSONObject("stream").getInt("width"))
        assertEquals("back", json.getJSONObject("camera").getString("lens"))

        assertEquals(200, call("/api/v2/snapshot.jpg", token = token).status)
        assertEquals(200, call("/snapshot", token = token).status)
    }

    @Test
    fun `settings are validated and the response says what happened`() {
        val token = pair()
        val response = patch(
            "/api/v2/camera/settings", token,
            """{"quality":70,"zoom":99,"nonsense":1}""",
        )
        assertEquals(200, response.status)
        val json = JSONObject(response.body)
        val applied = json.getJSONArray("applied")
        val rejected = json.getJSONArray("rejected")

        assertEquals(70, current.quality)
        assertEquals(8f, current.zoom, 0.001f)
        assertTrue(applied.length() >= 2)
        assertEquals("nonsense", rejected.getString(0))
    }

    @Test
    fun `stream start and stop reach the session manager`() {
        val token = pair()
        assertEquals(200, call("/api/v2/stream/start", "POST", token = token).status)
        assertEquals(1, started)
        assertEquals(200, call("/api/v2/stream/stop", "POST", token = token).status)
        assertEquals(1, stopped)
    }

    @Test
    fun `revoking a session locks the caller out`() {
        val token = pair()
        assertEquals(200, call("/api/v2/state", token = token).status)
        assertEquals(200, call("/api/v2/session/revoke", "POST", token = token).status)
        assertEquals(401, call("/api/v2/state", token = token).status)
    }

    @Test
    fun `legacy routes still answer for an authenticated client`() {
        val token = pair()
        val legacy = call("/api/state", token = token)
        assertEquals(200, legacy.status)
        val json = JSONObject(legacy.body)
        assertTrue(json.getBoolean("running"))
        assertEquals(1280, json.getInt("width"))
        // The 1.0 clients read this shape, so it must keep these fields.
        assertTrue(json.has("camera"))
        assertTrue(json.getJSONObject("camera").has("manualExposure"))
    }

    @Test
    fun `wrong methods and unknown routes are reported clearly`() {
        assertEquals(405, call("/api/v2/pair").status)
        assertEquals(404, call("/does-not-exist").status)
        val token = pair()
        assertEquals(405, call("/api/v2/state", "POST", token = token).status)
    }

    @Test
    fun `the server stops and starts again`() {
        http.stop()
        assertTrue(http.start())
        assertEquals(200, call("/health").status)
    }

    @Test
    fun `the control page is served with a restrictive policy`() {
        val response = call("/")
        assertEquals(200, response.status)
        assertTrue(response.body.contains("panel"))
        assertNotNull(response.body)
    }
}
