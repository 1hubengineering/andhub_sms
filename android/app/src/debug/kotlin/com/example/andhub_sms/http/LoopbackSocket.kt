package com.example.andhub_sms.http

import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.concurrent.Executors
import org.json.JSONObject

internal const val LOOPBACK_PORT = 18765
internal const val LOOPBACK_AUTHORITY = "127.0.0.1:$LOOPBACK_PORT"
internal const val MCP_ENDPOINT = "/mcp/v1"
internal const val SEARCH_ENDPOINT = "/v1/messages/search"
private const val MAX_BODY_BYTES = 16_384
private const val MAX_RESPONSE_BYTES = 48 * 1024

/** A single bounded HTTP/1.1 request on each accepted connection. */
internal class LoopbackSocket(
    private val live: () -> Boolean,
    private val serve: (LocalRequest) -> LocalResponse,
) : AutoCloseable {
    private val listener = ServerSocket().apply {
        try {
            bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), LOOPBACK_PORT), 4)
        } catch (failure: IOException) {
            close()
            throw failure
        }
    }
    private val workers = Executors.newFixedThreadPool(2)
    private val connected = mutableSetOf<Socket>()
    private val ingress = MinuteBudget(120)

    val running: Boolean get() = !listener.isClosed && live()

    fun start() {
        Thread(::accept, "andhub-loopback").start()
    }

    private fun accept() {
        try {
            while (true) {
                val socket = listener.accept()
                synchronized(connected) {
                    if (!running) {
                        socket.close()
                        return
                    }
                    if (connected.size >= 2 || !ingress.admit()) {
                        socket.close()
                    } else {
                        connected.add(socket)
                        workers.execute { handle(socket) }
                    }
                }
            }
        } catch (_: IOException) {
            // Closing the listener interrupts accept.
        } finally {
            close()
        }
    }

    private fun handle(socket: Socket) {
        try {
            socket.use {
                it.soTimeout = 1_000
                val result = try {
                    val request = readRequest(BufferedInputStream(it.getInputStream()))
                    if (running) serve(request) else LocalResponse.paused()
                } catch (error: RequestError) {
                    error.response
                } catch (_: SocketTimeoutException) {
                    LocalResponse.error(408, "Request Timeout", "DEADLINE_EXCEEDED", "Request timed out.")
                } catch (_: RuntimeException) {
                    LocalResponse.error(500, "Internal Server Error", "INTERNAL_ERROR", "Request failed.")
                }
                if (running) result.write(it)
            }
        } catch (_: IOException) {
            // Disconnected or stopped. Do not log input or socket details.
        } catch (_: InterruptedException) {
            // Owner stop cancels the bounded policy work as well as socket IO.
            Thread.currentThread().interrupt()
        } finally {
            synchronized(connected) { connected.remove(socket) }
        }
    }

    override fun close() {
        synchronized(connected) {
            if (listener.isClosed) return
            runCatching { listener.close() }
            connected.forEach { runCatching { it.close() } }
            connected.clear()
            workers.shutdownNow()
        }
    }
}

internal class MinuteBudget(private val cap: Int) {
    private val times = ArrayDeque<Long>()

    @Synchronized fun admit(): Boolean {
        val now = System.nanoTime()
        while (times.isNotEmpty() && now - times.first >= 60_000_000_000L) times.removeFirst()
        if (times.size >= cap) return false
        times.addLast(now)
        return true
    }
}

internal class LocalRequest(
    val method: String,
    val target: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    val authorization: String? get() = headers["authorization"]
}

private class RequestError(val response: LocalResponse) : RuntimeException(null, null, false, false)

private val headerName = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
private val forwardedHeaders = setOf("forwarded", "via", "x-real-ip", "x-original-url", "x-rewrite-url")

private fun readRequest(input: BufferedInputStream): LocalRequest {
    val deadline = System.nanoTime() + 2_000_000_000L
    var remaining = 8_192
    fun nextByte(): Int {
        if (System.nanoTime() >= deadline) throw SocketTimeoutException()
        if (--remaining < 0) throw RequestError(LocalResponse.error(
            431, "Request Header Fields Too Large", "PAYLOAD_TOO_LARGE", "Request header too large.",
        ))
        return input.read()
    }
    fun line(): String {
        val value = StringBuilder()
        while (true) {
            when (val byte = nextByte()) {
                13 -> {
                    if (nextByte() != 10) throw RequestError(LocalResponse.invalid())
                    return value.toString()
                }
                in 32..126 -> value.append(byte.toChar())
                else -> throw RequestError(LocalResponse.invalid())
            }
        }
    }

    val request = line().split(' ', limit = 4)
    if (request.size != 3 || request[2] != "HTTP/1.1" || !request[1].startsWith('/') ||
        request[1].startsWith("//") || request[1].length > 2_048 || '#' in request[1] || '\\' in request[1]
    ) throw RequestError(LocalResponse.invalid())

    val headers = mutableMapOf<String, String>()
    while (true) {
        val raw = line()
        if (raw.isEmpty()) break
        val colon = raw.indexOf(':')
        if (colon <= 0 || headers.size >= 32) throw RequestError(LocalResponse.invalid())
        val name = raw.substring(0, colon)
        if (!headerName.matches(name) || headers.put(name.lowercase(), raw.substring(colon + 1).trim(' ')) != null) {
            throw RequestError(LocalResponse.invalid())
        }
    }
    if (headers["host"] != LOOPBACK_AUTHORITY || headers.keys.any {
            it in forwardedHeaders || it.startsWith("x-forwarded-") || it == "origin" || it == "cookie"
        }
    ) throw RequestError(LocalResponse.denied())
    val (method, target) = request
    val mcp = target == MCP_ENDPOINT
    if (method != "GET" && !(mcp && method in setOf("POST", "DELETE")) && !(target == SEARCH_ENDPOINT && method == "POST")) {
        throw RequestError(LocalResponse.methodNotAllowed(if (mcp) "POST" else "GET"))
    }
    if (headers.keys.any { it in setOf("transfer-encoding", "content-encoding", "expect", "upgrade") }) {
        throw RequestError(LocalResponse.invalid())
    }
    val rawLength = headers["content-length"]
    if (rawLength != null && !rawLength.matches(Regex("[0-9]+"))) throw RequestError(LocalResponse.invalid())
    val length = rawLength?.let { it.toLongOrNull() ?: Long.MAX_VALUE } ?: 0
    if (length > MAX_BODY_BYTES) {
        throw RequestError(LocalResponse.error(413, "Content Too Large", "PAYLOAD_TOO_LARGE", "Request body too large."))
    }
    if (method != "POST" && length != 0L) throw RequestError(LocalResponse.invalid())
    if (method == "POST" && rawLength == null) throw RequestError(LocalResponse.error(
        411, "Length Required", "INVALID_REQUEST", "A fixed content length is required.",
    ))
    val body = ByteArray(length.toInt())
    val bodyDeadline = System.nanoTime() + 2_000_000_000L
    var offset = 0
    while (offset < body.size) {
        if (System.nanoTime() >= bodyDeadline) throw SocketTimeoutException()
        val read = input.read(body, offset, body.size - offset)
        if (read < 0) throw RequestError(LocalResponse.invalid())
        offset += read
    }
    return LocalRequest(method, target, headers, body)
}

internal class LocalResponse(
    val status: Int,
    private val reason: String,
    val body: JSONObject?,
    private val extraHeaders: String = "",
) {
    fun write(socket: Socket) {
        val bytes = body?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        if (bytes.size > MAX_RESPONSE_BYTES) {
            error(500, "Internal Server Error", "INTERNAL_ERROR", "Response limit exceeded.").write(socket)
            return
        }
        val contentType = if (body != null) "Content-Type: application/json\r\n" else ""
        val head = "HTTP/1.1 $status $reason\r\nConnection: close\r\nCache-Control: no-store\r\n" +
            "${contentType}X-Content-Type-Options: nosniff\r\n" +
            "Content-Length: ${bytes.size}\r\n$extraHeaders\r\n"
        socket.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(bytes)
        }
    }

    companion object {
        fun ok(body: JSONObject) = LocalResponse(200, "OK", body)
        fun accepted() = LocalResponse(202, "Accepted", null)
        fun methodNotAllowed(allow: String) = error(
            405, "Method Not Allowed", "FEATURE_DISABLED", "Method unavailable.", "Allow: $allow\r\n",
        )
        fun invalid() = error(400, "Bad Request", "INVALID_REQUEST", "Invalid request.")
        fun denied() = error(403, "Forbidden", "ACCESS_DENIED", "Access denied.")
        fun paused() = error(503, "Service Unavailable", "SERVICE_PAUSED", "Preview is unavailable.")
        fun error(status: Int, reason: String, code: String, message: String, headers: String = "") = LocalResponse(
            status, reason, JSONObject().put("error", JSONObject().put("code", code)
                .put("message", message).put("retryable", status in setOf(408, 429, 503, 504))), headers,
        )
    }
}
