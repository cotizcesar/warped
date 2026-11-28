package com.warped.data.local.apiserver

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** One parsed HTTP/1.x request. Header names are lower-cased; [body] is fully read. */
class HttpRequest(
    val method: String,
    val path: String,
    val query: String?,
    val version: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    fun header(name: String): String? = headers[name.lowercase()]
}

/** Outcome of reading one request off a connection. */
sealed interface ParseResult {
    data class Ok(val request: HttpRequest) : ParseResult

    /** Malformed / unsupported request: answer [status] and close. */
    data class Error(val status: Int, val message: String) : ParseResult

    /** The peer closed the connection before sending a single byte. */
    data object Closed : ParseResult
}

/**
 * Minimal, defensive HTTP/1.1 request parser for the local API server.
 *
 * Deliberately small (no Ktor — banned by scripts/audit-dependencies.sh) but
 * strict where it matters: bounded request line + header block
 * ([maxHeaderBytes], [MAX_HEADERS]), bounded body ([maxBodyBytes]),
 * `Content-Length` or `Transfer-Encoding: chunked` bodies only, and an
 * explicit error status for every malformed shape instead of an exception.
 * Socket read timeouts surface as [java.net.SocketTimeoutException] to the
 * caller (it answers 408).
 */
class HttpRequestParser(
    private val maxHeaderBytes: Int = DEFAULT_MAX_HEADER_BYTES,
    private val maxBodyBytes: Int = DEFAULT_MAX_BODY_BYTES,
) {

    /**
     * Reads one request from [input]. [onExpectContinue] is invoked (before
     * the body is read) when the client sent `Expect: 100-continue`, so the
     * caller can write the interim `100 Continue` response — curl does this
     * for bodies over 1 KB and otherwise stalls a second.
     */
    fun parse(input: InputStream, onExpectContinue: () -> Unit = {}): ParseResult {
        val budget = intArrayOf(maxHeaderBytes)
        val requestLine = when (val line = readLine(input, budget)) {
            is Line.Eof -> return if (line.empty) ParseResult.Closed else ParseResult.Error(400, "Incomplete request line")
            is Line.TooLong -> return ParseResult.Error(431, "Request header block too large")
            is Line.Text -> line.value
        }
        val parts = requestLine.split(' ')
        if (parts.size != 3 || parts.any { it.isEmpty() }) {
            return ParseResult.Error(400, "Malformed request line")
        }
        val (method, target, version) = parts
        if (!method.all { it in 'A'..'Z' }) return ParseResult.Error(400, "Malformed method")
        if (!version.startsWith("HTTP/1.")) return ParseResult.Error(505, "HTTP version not supported")
        if (!target.startsWith("/")) return ParseResult.Error(400, "Request target must be an absolute path")

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val text = when (val line = readLine(input, budget)) {
                is Line.Eof -> return ParseResult.Error(400, "Incomplete header block")
                is Line.TooLong -> return ParseResult.Error(431, "Request header block too large")
                is Line.Text -> line.value
            }
            if (text.isEmpty()) break
            if (headers.size >= MAX_HEADERS) return ParseResult.Error(431, "Too many headers")
            val colon = text.indexOf(':')
            if (colon <= 0) return ParseResult.Error(400, "Malformed header line")
            val name = text.substring(0, colon)
            if (!name.all { it.isTokenChar() }) return ParseResult.Error(400, "Malformed header name")
            val key = name.lowercase()
            val value = text.substring(colon + 1).trim()
            val previous = headers[key]
            if (previous != null) {
                // A repeated Content-Length that disagrees is a smuggling
                // vector (RFC 9112 §6.3); other repeats fold with a comma.
                if (key == "content-length" && previous != value) {
                    return ParseResult.Error(400, "Conflicting Content-Length headers")
                }
                if (key != "content-length") headers[key] = "$previous, $value"
            } else {
                headers[key] = value
            }
        }

        val transferEncoding = headers["transfer-encoding"]
        val contentLength = headers["content-length"]
        if (transferEncoding != null && contentLength != null) {
            return ParseResult.Error(400, "Both Transfer-Encoding and Content-Length present")
        }
        if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true) onExpectContinue()

        val body: ByteArray = when {
            transferEncoding != null -> {
                if (!transferEncoding.equals("chunked", ignoreCase = true)) {
                    return ParseResult.Error(501, "Unsupported Transfer-Encoding")
                }
                when (val chunked = readChunked(input)) {
                    is Body.Ok -> chunked.bytes
                    is Body.Fail -> return ParseResult.Error(chunked.status, chunked.message)
                }
            }
            contentLength != null -> {
                if (contentLength.isEmpty() || !contentLength.all { it in '0'..'9' } || contentLength.length > 10) {
                    return ParseResult.Error(400, "Invalid Content-Length")
                }
                val length = contentLength.toLong()
                if (length > maxBodyBytes) return ParseResult.Error(413, "Request body too large")
                val bytes = readFully(input, length.toInt())
                if (bytes.size != length.toInt()) return ParseResult.Error(400, "Request body shorter than Content-Length")
                bytes
            }
            else -> ByteArray(0)
        }

        val queryIndex = target.indexOf('?')
        val path = if (queryIndex >= 0) target.substring(0, queryIndex) else target
        val query = if (queryIndex >= 0) target.substring(queryIndex + 1) else null
        return ParseResult.Ok(HttpRequest(method, path, query, version, headers, body))
    }

    private fun readChunked(input: InputStream): Body {
        val out = ByteArrayOutputStream()
        // Chunk-size lines and trailers draw on their own small budget.
        val lineBudget = intArrayOf(maxHeaderBytes)
        while (true) {
            val sizeLine = when (val line = readLine(input, lineBudget)) {
                is Line.Text -> line.value
                else -> return Body.Fail(400, "Malformed chunked body")
            }
            val hex = sizeLine.substringBefore(';').trim()
            if (hex.isEmpty() || hex.length > 8 || !hex.all { it.isHexDigit() }) {
                return Body.Fail(400, "Malformed chunk size")
            }
            val size = hex.toLong(16)
            if (size == 0L) {
                // Drain (and ignore) trailers up to the terminating blank line.
                while (true) {
                    when (val trailer = readLine(input, lineBudget)) {
                        is Line.Text -> if (trailer.value.isEmpty()) return Body.Ok(out.toByteArray())
                        else -> return Body.Fail(400, "Malformed chunked trailer")
                    }
                }
            }
            if (out.size() + size > maxBodyBytes) return Body.Fail(413, "Request body too large")
            val chunk = readFully(input, size.toInt())
            if (chunk.size != size.toInt()) return Body.Fail(400, "Truncated chunk")
            out.write(chunk)
            when (val crlf = readLine(input, lineBudget)) {
                is Line.Text -> if (crlf.value.isNotEmpty()) return Body.Fail(400, "Missing chunk terminator")
                else -> return Body.Fail(400, "Missing chunk terminator")
            }
        }
    }

    private sealed interface Line {
        data class Text(val value: String) : Line
        data class Eof(val empty: Boolean) : Line
        data object TooLong : Line
    }

    private sealed interface Body {
        class Ok(val bytes: ByteArray) : Body
        data class Fail(val status: Int, val message: String) : Body
    }

    /**
     * Reads one line terminated by LF (a preceding CR is dropped), drawing on
     * the shared [budget] so the whole header block is bounded, not each line.
     * Header bytes are decoded as ISO-8859-1 (RFC 9110 §5.5).
     */
    private fun readLine(input: InputStream, budget: IntArray): Line {
        val buf = ByteArrayOutputStream(128)
        while (true) {
            val b = try {
                input.read()
            } catch (e: IOException) {
                if (e is java.net.SocketTimeoutException) throw e
                -1
            }
            if (b == -1) return Line.Eof(empty = buf.size() == 0)
            if (--budget[0] < 0) return Line.TooLong
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val end = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return Line.Text(String(bytes, 0, end, Charsets.ISO_8859_1))
            }
            buf.write(b)
        }
    }

    private fun Char.isTokenChar(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this in "!#$%&'*+-.^_`|~"

    /** Reads up to [n] bytes, stopping early at EOF (InputStream.readNBytes is API 33+). */
    private fun readFully(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val read = input.read(buf, off, n - off)
            if (read < 0) break
            off += read
        }
        return if (off == n) buf else buf.copyOf(off)
    }

    private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    companion object {
        const val DEFAULT_MAX_HEADER_BYTES = 16 * 1024
        const val DEFAULT_MAX_BODY_BYTES = 4 * 1024 * 1024
        const val MAX_HEADERS = 100
    }
}
