package com.osintgram.webcam.net

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * A small HTTP/1.1 server with the limits a camera service needs: bounded
 * request parsing, a bounded worker pool, a connection cap, tracked sockets
 * that are closed on stop, and a stop/start cycle that can be repeated.
 *
 * Deliberately not a general-purpose server — one request per connection,
 * which is all a video stream needs and much less to get wrong.
 */
class HttpServer(
    private val requestedPort: Int,
    private val maxWorkers: Int = DEFAULT_MAX_WORKERS,
    private val maxConnections: Int = DEFAULT_MAX_CONNECTIONS,
    private val logger: (String) -> Unit = {},
) {

    data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: String,
    )

    fun interface Handler {
        fun handle(request: Request, out: OutputStream)
    }

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var pool: ThreadPoolExecutor? = null
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val active = AtomicInteger(0)

    @Volatile
    var handler: Handler? = null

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
            pool = ThreadPoolExecutor(
                maxWorkers,
                maxWorkers,
                30L,
                TimeUnit.SECONDS,
                ArrayBlockingQueue(maxWorkers * 2),
            )
            running = true
            acceptThread = Thread({ acceptLoop(socket) }, "http-accept").apply {
                isDaemon = true
                start()
            }
            logger("listening on 0.0.0.0:$boundPort")
            true
        } catch (error: Exception) {
            logger("bind $requestedPort failed: ${error.javaClass.simpleName}")
            closeQuietly(serverSocket)
            serverSocket = null
            false
        }
    }

    /** Stops accepting, closes live sockets (which ends streams) and drains the pool. */
    fun stop() {
        running = false
        closeQuietly(serverSocket)
        serverSocket = null
        acceptThread = null
        for (socket in sockets.toList()) closeQuietly(socket)
        sockets.clear()
        pool?.shutdownNow()
        pool = null
        active.set(0)
    }

    val connectionCount: Int get() = active.get()

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (error: Exception) {
                break
            }
            if (active.get() >= maxConnections) {
                rejectBusy(client)
                continue
            }
            val executor = pool
            if (executor == null) {
                closeQuietly(client)
                continue
            }
            try {
                executor.execute { serve(client) }
            } catch (error: RejectedExecutionException) {
                rejectBusy(client)
            }
        }
    }

    private fun rejectBusy(client: Socket) {
        runCatching {
            client.getOutputStream().use { out ->
                writeResponse(out, 503, "application/json", errorJson("SERVER_BUSY", "Too many connections."))
            }
        }
        closeQuietly(client)
    }

    private fun serve(socket: Socket) {
        sockets += socket
        active.incrementAndGet()
        try {
            socket.soTimeout = HEADER_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val request = parse(input) ?: return
            socket.soTimeout = 0
            val out = BufferedOutputStream(socket.getOutputStream(), OUTPUT_BUFFER)
            val target = handler
            if (target == null) {
                writeResponse(out, 503, "application/json", errorJson("SERVER_STOPPED", "Server is not ready."))
            } else {
                target.handle(request, out)
                out.flush()
            }
        } catch (error: Exception) {
            // Client hung up, stream cancelled, or a write failed mid-frame.
            // Nothing useful to tell a disconnected peer.
        } finally {
            active.decrementAndGet()
            sockets -= socket
            closeQuietly(socket)
        }
    }

    private fun parse(input: InputStream): Request? {
        val requestLine = readLine(input, MAX_REQUEST_LINE) ?: return null
        val parts = requestLine.split(" ")
        if (parts.size < 3) return null
        val method = parts[0].uppercase()
        if (method !in ALLOWED_METHODS) return null
        val target = parts[1]

        val headers = mutableMapOf<String, String>()
        var headerBytes = 0
        while (true) {
            val line = readLine(input, MAX_HEADER_LINE) ?: return null
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > MAX_HEADER_BYTES || headers.size > MAX_HEADERS) return null
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }

        val body = readBody(input, headers["content-length"])
        return Request(method, target.substringBefore('?'), queryOf(target), headers, body)
    }

    private fun readBody(input: InputStream, contentLength: String?): String {
        val length = contentLength?.toIntOrNull() ?: return ""
        if (length <= 0 || length > MAX_BODY_BYTES) return ""
        val buffer = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(buffer, read, length - read)
            if (count <= 0) break
            read += count
        }
        return String(buffer, 0, read, Charsets.UTF_8)
    }

    private fun queryOf(target: String): Map<String, String> {
        val raw = target.substringAfter('?', "")
        if (raw.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            if (pair.isEmpty()) continue
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            result[key] = value
        }
        return result
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    private fun readLine(input: InputStream, limit: Int): String? {
        val builder = StringBuilder()
        var byte = input.read()
        if (byte == -1) return null
        while (byte != -1 && byte != '\n'.code) {
            if (builder.length >= limit) return null
            if (byte != '\r'.code) builder.append(byte.toChar())
            byte = input.read()
        }
        return builder.toString()
    }

    private fun closeQuietly(socket: ServerSocket?) = runCatching { socket?.close() }

    private fun closeQuietly(socket: Socket?) = runCatching { socket?.close() }

    companion object {
        const val DEFAULT_MAX_WORKERS = 12
        const val DEFAULT_MAX_CONNECTIONS = 24
        private const val MAX_REQUEST_LINE = 2048
        private const val MAX_HEADER_LINE = 2048
        private const val MAX_HEADER_BYTES = 8192
        private const val MAX_HEADERS = 64
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val HEADER_TIMEOUT_MS = 10_000
        private const val OUTPUT_BUFFER = 64 * 1024
        private val ALLOWED_METHODS = setOf("GET", "POST", "PATCH", "DELETE", "OPTIONS")

        fun errorJson(code: String, message: String, requestId: String = ""): ByteArray =
            buildString {
                append("{\"error\":{\"code\":\"")
                append(code)
                append("\",\"message\":\"")
                append(message.replace("\"", "'"))
                append('"')
                if (requestId.isNotEmpty()) {
                    append(",\"requestId\":\"").append(requestId).append('"')
                }
                append("}}")
            }.toByteArray()

        fun writeResponse(
            out: OutputStream,
            status: Int,
            contentType: String,
            body: ByteArray,
            extraHeaders: List<String> = emptyList(),
        ) {
            val head = buildString {
                append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Referrer-Policy: no-referrer\r\n")
                append("Connection: close\r\n")
                for (header in extraHeaders) append(header).append("\r\n")
                append("\r\n")
            }
            out.write(head.toByteArray())
            out.write(body)
            out.flush()
        }

        fun writeError(out: OutputStream, status: Int, code: String, message: String) {
            writeResponse(out, status, "application/json", errorJson(code, message))
        }

        fun reason(status: Int): String = when (status) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            429 -> "Too Many Requests"
            500 -> "Internal Server Error"
            503 -> "Service Unavailable"
            else -> "OK"
        }
    }
}
