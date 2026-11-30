package com.warped.data.local.apiserver

import com.warped.domain.model.ChatRequest
import com.warped.domain.model.StreamToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** What the API server needs from the inference side (faked in tests). */
interface ApiInferenceBackend {
    /** Id advertised by `/v1/models` (the selected local model), or null when none is selected. */
    fun currentModelId(): String?

    /**
     * Takes the engine for one API generation. False when the in-app chat is
     * generating (the server answers 503). Pairs with [release].
     */
    fun tryAcquire(): Boolean

    fun release()

    /** Streams one stateless generation; exactly one terminal Done or Error. */
    fun generate(request: ChatRequest): Flow<StreamToken>

    /** Cooperatively stops the in-flight generation (client went away / server stopping). */
    fun cancel()
}

/** Server configuration. [apiKey] non-null ⇒ every `/v1` call needs `Authorization: Bearer <key>`. */
data class LocalApiConfig(
    val port: Int,
    val lanAccess: Boolean,
    val apiKey: String?,
) {
    val bindHost: String get() = if (lanAccess) "0.0.0.0" else "127.0.0.1"
}

/** Host / auth checks, pure for unit testing. */
object ApiAccess {

    /**
     * DNS-rebinding guard: in loopback-only mode the `Host` header must name
     * the loopback interface with an optional valid numeric port (1..65535),
     * rejecting trailing garbage or folded multi-host values. LAN mode accepts
     * any host (the API key is the gate there).
     */
    fun isAllowedHost(host: String?, lanAccess: Boolean): Boolean {
        if (lanAccess || host == null) return true
        val trimmed = host.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() || it == ',' }) return false
        val (name, portPart) = if (trimmed.startsWith("[")) {
            val close = trimmed.indexOf(']')
            if (close <= 1) return false
            val rest = trimmed.substring(close + 1)
            val port = when {
                rest.isEmpty() -> null
                rest.startsWith(":") -> rest.substring(1)
                else -> return false
            }
            trimmed.substring(1, close).lowercase() to port
        } else {
            val colon = trimmed.indexOf(':')
            if (colon < 0) {
                trimmed.lowercase() to null
            } else {
                if (trimmed.indexOf(':', colon + 1) >= 0) return false
                trimmed.substring(0, colon).lowercase() to trimmed.substring(colon + 1)
            }
        }
        if (portPart != null) {
            val port = portPart.toIntOrNull() ?: return false
            if (port !in 1..65535) return false
        }
        return name == "127.0.0.1" || name == "localhost" || name == "::1"
    }

    /**
     * Browser CSRF guard: blocks cross-site browser requests (including
     * CORS-safelisted `text/plain` simple POSTs from webpages) while allowing
     * non-browser clients (curl, Python, local apps) that send no Origin/Sec-Fetch-Site.
     */
    fun isAllowedOrigin(origin: String?, secFetchSite: String?, lanAccess: Boolean): Boolean {
        if (secFetchSite != null && secFetchSite.equals("cross-site", ignoreCase = true)) {
            return false
        }
        if (origin.isNullOrBlank()) return true
        if (lanAccess) return true
        val lower = origin.trim().lowercase()
        val afterScheme = when {
            lower.startsWith("http://") -> lower.removePrefix("http://")
            lower.startsWith("https://") -> lower.removePrefix("https://")
            else -> return false
        }
        val authority = afterScheme.substringBefore('/')
        return isAllowedHost(authority, lanAccess = false)
    }

    fun isJsonContentType(contentType: String?): Boolean {
        if (contentType.isNullOrBlank()) return false
        val mediaType = contentType.substringBefore(';').trim().lowercase()
        return mediaType == "application/json" || mediaType.endsWith("+json")
    }

    /** Constant-time Bearer check. A null [expectedKey] means no auth is required. */
    fun isAuthorized(authorization: String?, expectedKey: String?): Boolean {
        if (expectedKey == null) return true
        if (authorization == null) return false
        val scheme = authorization.substringBefore(' ')
        if (!scheme.equals("Bearer", ignoreCase = true)) return false
        val presented = authorization.substringAfter(' ', "").trim()
        return MessageDigest.isEqual(presented.toByteArray(Charsets.UTF_8), expectedKey.toByteArray(Charsets.UTF_8))
    }
}

/**
 * Dependency-free OpenAI-compatible HTTP/1.1 server on [ServerSocket].
 *
 * One request per connection (`Connection: close`), bounded parsing
 * ([HttpRequestParser]), a read timeout for slow/idle clients, at most
 * [MAX_CONNECTIONS] concurrent connections and ONE generation at a time
 * (a second concurrent completion gets 429; an in-app generation gets 503).
 */
class LocalApiServer(
    private val backend: ApiInferenceBackend,
    private val config: LocalApiConfig,
    private val readTimeoutMs: Int = READ_TIMEOUT_MS,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val parser = HttpRequestParser()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeConnections = AtomicInteger(0)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val generating = AtomicBoolean(false)
    private val stopped = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    /** Binds and starts accepting. Returns the bound port (useful with port 0). Throws on bind failure. */
    fun start(): Int {
        val socket = ServerSocket()
        try {
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(InetAddress.getByName(config.bindHost), config.port), BACKLOG)
        } catch (e: IOException) {
            runCatching { socket.close() }
            throw e
        }
        serverSocket = socket
        Thread({ acceptLoop(socket) }, "warped-local-api").apply { isDaemon = true }.start()
        Timber.i("LocalApiServer: listening on %s:%d", config.bindHost, socket.localPort)
        return socket.localPort
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        runCatching { serverSocket?.close() }
        sockets.forEach { runCatching { it.close() } }
        if (generating.get()) runCatching { backend.cancel() }
        scope.cancel()
        Timber.i("LocalApiServer: stopped")
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!stopped.get()) {
            val conn = try {
                server.accept()
            } catch (e: SocketException) {
                if (!stopped.get()) Timber.w(e, "LocalApiServer: accept failed")
                break
            } catch (e: IOException) {
                Timber.w(e, "LocalApiServer: accept failed")
                continue
            }
            if (activeConnections.incrementAndGet() > MAX_CONNECTIONS) {
                activeConnections.decrementAndGet()
                conn.use {
                    runCatching {
                        it.soTimeout = 1_000
                        writeError(it.getOutputStream(), 503, "Too many concurrent connections", "server_overloaded")
                    }
                }
                continue
            }
            sockets += conn
            if (stopped.get()) {
                sockets -= conn
                activeConnections.decrementAndGet()
                runCatching { conn.close() }
                break
            }
            val job = scope.launch {
                try {
                    handle(conn)
                } finally {
                    sockets -= conn
                    activeConnections.decrementAndGet()
                    runCatching { conn.close() }
                }
            }
            if (job.isCancelled && stopped.get()) {
                sockets -= conn
                activeConnections.decrementAndGet()
                runCatching { conn.close() }
                break
            }
        }
    }

    /** Enforces a wall-clock total request-read deadline (anti-Slowloris). */
    private class DeadlineInputStream(
        private val socket: Socket,
        private val delegate: java.io.InputStream,
        private val deadlineNanos: Long,
    ) : java.io.InputStream() {
        private fun applyRemainingTimeout() {
            val remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0L) throw SocketTimeoutException("Total request read deadline exceeded")
            socket.soTimeout = remainingMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }

        override fun read(): Int {
            applyRemainingTimeout()
            return delegate.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            applyRemainingTimeout()
            return delegate.read(b, off, len)
        }
    }

    private suspend fun handle(socket: Socket) {
        var headersSent = false
        try {
            socket.soTimeout = readTimeoutMs
            socket.tcpNoDelay = true
            val deadlineNanos = System.nanoTime() + readTimeoutMs.toLong() * 1_000_000L
            val input = BufferedInputStream(DeadlineInputStream(socket, socket.getInputStream(), deadlineNanos))
            val out = BufferedOutputStream(socket.getOutputStream())
            val parsed = try {
                parser.parse(
                    input = input,
                    onExpectContinue = {
                        out.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                        out.flush()
                    },
                    onHeadersParsed = { method, rawPath, version, headers ->
                        validatePreBodyHeaders(method, rawPath, version, headers)
                    },
                )
            } catch (e: SocketTimeoutException) {
                headersSent = true
                writeError(out, 408, "Timed out reading the request", "request_timeout")
                return
            }
            when (parsed) {
                is ParseResult.Closed -> Unit
                is ParseResult.Error -> {
                    headersSent = true
                    val code = when (parsed.status) {
                        401 -> "invalid_api_key"
                        403 -> "forbidden"
                        415 -> "unsupported_media_type"
                        else -> "bad_request"
                    }
                    writeError(out, parsed.status, parsed.message, code)
                }
                is ParseResult.Ok -> route(parsed.request, out) { headersSent = true }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Timber.d(e, "LocalApiServer: connection I/O ended")
        } catch (e: Exception) {
            Timber.w(e, "LocalApiServer: request handling failed")
            if (!headersSent) {
                runCatching { writeError(socket.getOutputStream(), 500, "Internal server error", "internal_error") }
            }
        }
    }

    private fun validatePreBodyHeaders(
        method: String,
        rawPath: String,
        version: String,
        headers: Map<String, String>,
    ): ParseResult.Error? {
        val host = headers["host"]
        if (version == "HTTP/1.1" && host == null) {
            return ParseResult.Error(400, "Missing Host header")
        }
        if (!ApiAccess.isAllowedHost(host, config.lanAccess)) {
            return ParseResult.Error(403, "Host not allowed")
        }
        if (!ApiAccess.isAllowedOrigin(headers["origin"], headers["sec-fetch-site"], config.lanAccess)) {
            return ParseResult.Error(403, "Cross-origin requests are not allowed")
        }
        val path = rawPath.trimEnd('/').ifEmpty { "/" }
        val isChatCompletions = path == "/v1/chat/completions" || path == "/chat/completions"
        val isProtected = isChatCompletions ||
            path == "/v1/models" || path == "/models" ||
            path.startsWith("/v1/models/") || path.startsWith("/models/")
        if (isProtected && !ApiAccess.isAuthorized(headers["authorization"], config.apiKey)) {
            return ParseResult.Error(
                401,
                "Missing or invalid API key. Send 'Authorization: Bearer <key>' with the key shown in Warped › Settings.",
            )
        }
        if (isChatCompletions && method == "POST" && !ApiAccess.isJsonContentType(headers["content-type"])) {
            return ParseResult.Error(415, "Content-Type must be application/json")
        }
        return null
    }

    internal suspend fun route(req: HttpRequest, out: OutputStream, onHeadersSent: () -> Unit = {}) {
        if (!ApiAccess.isAllowedHost(req.header("host"), config.lanAccess)) {
            onHeadersSent()
            writeError(out, 403, "Host not allowed", "host_not_allowed")
            return
        }
        if (!ApiAccess.isAllowedOrigin(req.header("origin"), req.header("sec-fetch-site"), config.lanAccess)) {
            onHeadersSent()
            writeError(out, 403, "Cross-origin requests are not allowed", "origin_not_allowed")
            return
        }
        val path = req.path.trimEnd('/').ifEmpty { "/" }
        when {
            path == "/" || path == "/health" -> {
                if (req.method != "GET" && req.method != "HEAD") {
                    onHeadersSent()
                    return methodNotAllowed(out, "GET, HEAD")
                }
                onHeadersSent()
                writeJson(out, 200, """{"status":"ok"}""", includeBody = req.method != "HEAD")
            }
            path == "/v1/models" || path == "/models" -> {
                if (req.method != "GET") {
                    onHeadersSent()
                    return methodNotAllowed(out, "GET")
                }
                if (!authorize(req, out, onHeadersSent)) return
                onHeadersSent()
                writeJson(out, 200, OpenAiProtocol.modelList(backend.currentModelId(), nowSeconds()))
            }
            path.startsWith("/v1/models/") || path.startsWith("/models/") -> {
                if (req.method != "GET") {
                    onHeadersSent()
                    return methodNotAllowed(out, "GET")
                }
                if (!authorize(req, out, onHeadersSent)) return
                val rawSegment = path.substringAfter("/models/")
                val wanted = decodePathSegment(rawSegment)
                if (wanted == null) {
                    onHeadersSent()
                    writeError(out, 400, "Malformed model id encoding", "bad_request", "model")
                    return
                }
                val model = backend.currentModelId()
                onHeadersSent()
                if (model == null || model != wanted) {
                    writeError(out, 404, "The model '$wanted' does not exist", "model_not_found", "model")
                } else {
                    writeJson(out, 200, OpenAiProtocol.json.encodeToString(OaiModel.serializer(), OaiModel(id = model, created = nowSeconds())))
                }
            }
            path == "/v1/chat/completions" || path == "/chat/completions" -> {
                if (req.method != "POST") {
                    onHeadersSent()
                    return methodNotAllowed(out, "POST")
                }
                if (!authorize(req, out, onHeadersSent)) return
                if (!ApiAccess.isJsonContentType(req.header("content-type"))) {
                    onHeadersSent()
                    writeError(out, 415, "Content-Type must be application/json", "unsupported_media_type")
                    return
                }
                chatCompletions(req, out, onHeadersSent)
            }
            else -> {
                onHeadersSent()
                writeError(out, 404, "Unknown endpoint ${req.method} ${req.path}", "not_found")
            }
        }
    }

    private fun decodePathSegment(segment: String): String? = runCatching {
        // RFC 3986 path percent-decoding: preserve literal '+' (unlike application/x-www-form-urlencoded).
        java.net.URLDecoder.decode(segment.replace("+", "%2B"), "UTF-8")
    }.getOrNull()

    private fun authorize(req: HttpRequest, out: OutputStream, onHeadersSent: () -> Unit): Boolean {
        if (ApiAccess.isAuthorized(req.header("authorization"), config.apiKey)) return true
        onHeadersSent()
        writeError(
            out, 401,
            "Missing or invalid API key. Send 'Authorization: Bearer <key>' with the key shown in Warped › Settings.",
            "invalid_api_key",
        )
        return false
    }

    private suspend fun chatCompletions(req: HttpRequest, out: OutputStream, onHeadersSent: () -> Unit) {
        val (oai, chatRequest) = try {
            val parsed = OpenAiProtocol.parseChatRequest(req.body)
            parsed to OpenAiProtocol.toChatRequest(parsed)
        } catch (e: OaiRequestException) {
            onHeadersSent()
            writeError(out, 400, e.message ?: "Invalid request", "invalid_request", e.param)
            return
        }
        val model = backend.currentModelId()
        if (model == null) {
            onHeadersSent()
            writeError(
                out, 503,
                "No on-device model is selected in Warped. Open the app and pick a local model first.",
                "model_not_loaded",
            )
            return
        }
        if (!generating.compareAndSet(false, true)) {
            onHeadersSent()
            writeError(out, 429, "Another request is already generating; retry shortly.", "server_busy", retryAfter = 2)
            return
        }
        try {
            if (!backend.tryAcquire()) {
                onHeadersSent()
                writeError(out, 503, "Warped is generating a reply in the app; retry when it finishes.", "app_busy", retryAfter = 5)
                return
            }
            try {
                if (oai.stream) streamCompletion(chatRequest, model, out, onHeadersSent)
                else blockingCompletion(chatRequest, model, out, onHeadersSent)
            } finally {
                backend.release()
            }
        } finally {
            generating.set(false)
        }
    }

    private suspend fun blockingCompletion(request: ChatRequest, model: String, out: OutputStream, onHeadersSent: () -> Unit) {
        val text = StringBuilder()
        var error: String? = null
        var finished = false
        try {
            backend.generate(request).collect { token ->
                when (token) {
                    is StreamToken.Delta -> text.append(token.content)
                    is StreamToken.Error -> error = token.message
                    else -> Unit
                }
            }
            finished = true
        } finally {
            if (!finished) runCatching { backend.cancel() }
        }
        val failure = error
        onHeadersSent()
        if (failure != null) {
            writeError(out, 500, failure, "engine_error")
            return
        }
        writeJson(
            out, 200,
            OpenAiProtocol.completion(
                id = OpenAiProtocol.newCompletionId(),
                created = nowSeconds(),
                model = model,
                content = text.toString(),
                promptTokens = OpenAiProtocol.estimatePromptTokens(request),
            ),
        )
    }

    private suspend fun streamCompletion(request: ChatRequest, model: String, out: OutputStream, onHeadersSent: () -> Unit) {
        val id = OpenAiProtocol.newCompletionId()
        val created = nowSeconds()
        onHeadersSent()
        writeHead(
            out, 200, "text/event-stream",
            mapOf("Cache-Control" to "no-cache", "X-Accel-Buffering" to "no"),
            contentLength = null,
        )
        fun send(event: String) {
            out.write(event.toByteArray(Charsets.UTF_8))
            out.flush()
        }
        send(OpenAiProtocol.sseChunk(id, created, model, OaiDelta(role = "assistant", content = "")))
        var finished = false
        try {
            var failed = false
            backend.generate(request).collect { token ->
                when (token) {
                    is StreamToken.Delta -> if (token.content.isNotEmpty()) {
                        send(OpenAiProtocol.sseChunk(id, created, model, OaiDelta(content = token.content)))
                    }
                    is StreamToken.Error -> {
                        failed = true
                        send(OpenAiProtocol.sseData(OpenAiProtocol.error(token.message, "server_error", "engine_error")))
                    }
                    else -> Unit
                }
            }
            if (!failed) send(OpenAiProtocol.sseChunk(id, created, model, OaiDelta(), finishReason = "stop"))
            send(OpenAiProtocol.SSE_DONE)
            finished = true
        } finally {
            // Client disconnected (write IOException) or server stopping:
            // halt the native generation instead of decoding into the void.
            if (!finished) runCatching { backend.cancel() }
        }
    }

    private fun methodNotAllowed(out: OutputStream, allow: String) =
        writeError(out, 405, "Method not allowed", "method_not_allowed", extraHeaders = mapOf("Allow" to allow))

    private fun writeJson(out: OutputStream, status: Int, body: String, includeBody: Boolean = true) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        writeHead(out, status, "application/json", emptyMap(), bytes.size)
        if (includeBody) out.write(bytes)
        out.flush()
    }

    private fun writeError(
        out: OutputStream,
        status: Int,
        message: String,
        code: String,
        param: String? = null,
        retryAfter: Int? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val body = OpenAiProtocol.error(message, OpenAiProtocol.errorTypeFor(status), code, param).toByteArray(Charsets.UTF_8)
        val headers = if (retryAfter != null) extraHeaders + ("Retry-After" to retryAfter.toString()) else extraHeaders
        writeHead(out, status, "application/json", headers, body.size)
        out.write(body)
        out.flush()
    }

    private fun writeHead(
        out: OutputStream,
        status: Int,
        contentType: String,
        extraHeaders: Map<String, String>,
        contentLength: Int?,
    ) {
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n")
            append("Content-Type: ").append(contentType).append("; charset=utf-8\r\n")
            if (contentLength != null) append("Content-Length: ").append(contentLength).append("\r\n")
            append("Connection: close\r\n")
            append("Server: Warped\r\n")
            extraHeaders.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
            append("\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1))
    }

    private fun reason(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        408 -> "Request Timeout"
        413 -> "Content Too Large"
        415 -> "Unsupported Media Type"
        429 -> "Too Many Requests"
        431 -> "Request Header Fields Too Large"
        501 -> "Not Implemented"
        503 -> "Service Unavailable"
        505 -> "HTTP Version Not Supported"
        else -> if (status >= 500) "Internal Server Error" else "Error"
    }

    companion object {
        const val DEFAULT_PORT = 8080
        const val READ_TIMEOUT_MS = 15_000
        const val MAX_CONNECTIONS = 8
        private const val BACKLOG = 16
    }
}
