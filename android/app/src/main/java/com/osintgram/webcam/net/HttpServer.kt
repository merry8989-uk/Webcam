package com.osintgram.webcam.net

import com.osintgram.webcam.core.DiagnosticsLogger
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * A deliberately small HTTP/1.1 server: one request per connection, which is
 * all a video stream needs and much less to go wrong than a general-purpose
 * server. Streaming routes keep their connection open inside [handler].
 */
class HttpServer(
    private val requestedPort: Int,
    private val handler: (Request, OutputStream) -> Unit,
) {

    data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
    )

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val pool = Executors.newCachedThreadPool()

    @Volatile
    var running = false
        private set

    var boundPort: Int = requestedPort
        private set

    fun start(): Boolean {
        if (running) return true
        return try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(requestedPort))
            serverSocket = socket
            boundPort = socket.localPort
            running = true
            acceptThread = Thread({ acceptLoop(socket) }, "http-accept").apply { start() }
            DiagnosticsLogger.log("http", "listening on 0.0.0.0:$boundPort")
            true
        } catch (e: Exception) {
            DiagnosticsLogger.log("http", "bind $requestedPort failed: ${e.message}")
            false
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        pool.shutdownNow()
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (e: Exception) {
                break
            }
            runCatching { pool.execute { serve(client) } }
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            var line = readLine(input)
            while (!line.isNullOrEmpty()) line = readLine(input)
            socket.soTimeout = 0
            val out = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
            handler(parse(parts[0], parts[1]), out)
            out.flush()
        } catch (e: Exception) {
            // Client closed the stream or the socket died: nothing to report.
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun parse(method: String, target: String): Request {
        val path = target.substringBefore('?')
        val query = mutableMapOf<String, String>()
        val raw = target.substringAfter('?', "")
        if (raw.isNotEmpty()) {
            for (pair in raw.split('&')) {
                if (pair.isEmpty()) continue
                val key = pair.substringBefore('=')
                val value = pair.substringAfter('=', "")
                query[decode(key)] = decode(value)
            }
        }
        return Request(method, path, query)
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun readLine(input: InputStream): String? {
        val builder = StringBuilder()
        var byte = input.read()
        if (byte == -1) return null
        while (byte != -1 && byte != '\n'.code) {
            if (byte != '\r'.code) builder.append(byte.toChar())
            byte = input.read()
        }
        return builder.toString()
    }

    companion object {

        fun writeResponse(
            out: OutputStream,
            code: Int,
            contentType: String,
            body: ByteArray,
            extraHeaders: String = "",
        ) {
            val head = buildString {
                append("HTTP/1.1 $code ${reason(code)}\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${body.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n")
                append(extraHeaders)
                append("\r\n")
            }
            out.write(head.toByteArray())
            out.write(body)
            out.flush()
        }

        private fun reason(code: Int): String = when (code) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            else -> "OK"
        }
    }
}
