package com.warped.data.local.apiserver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class HttpRequestParserTest {

    private fun parse(raw: String, parser: HttpRequestParser = HttpRequestParser(), onContinue: () -> Unit = {}) =
        parser.parse(ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1)), onContinue)

    private fun ok(raw: String, parser: HttpRequestParser = HttpRequestParser()): HttpRequest {
        val result = parse(raw, parser)
        assertThat(result).isInstanceOf(ParseResult.Ok::class.java)
        return (result as ParseResult.Ok).request
    }

    private fun status(raw: String, parser: HttpRequestParser = HttpRequestParser()): Int {
        val result = parse(raw, parser)
        assertThat(result).isInstanceOf(ParseResult.Error::class.java)
        return (result as ParseResult.Error).status
    }

    @Test
    fun `parses GET with query and lower-cased headers`() {
        val req = ok("GET /v1/models?x=1 HTTP/1.1\r\nHost: 127.0.0.1:8080\r\nAuthorization: Bearer k\r\n\r\n")
        assertThat(req.method).isEqualTo("GET")
        assertThat(req.path).isEqualTo("/v1/models")
        assertThat(req.query).isEqualTo("x=1")
        assertThat(req.header("HOST")).isEqualTo("127.0.0.1:8080")
        assertThat(req.header("authorization")).isEqualTo("Bearer k")
        assertThat(req.body).isEmpty()
    }

    @Test
    fun `parses POST body by Content-Length`() {
        val body = """{"a":"ñ"}"""
        val bytes = body.toByteArray(Charsets.UTF_8)
        val raw = "POST /v1/chat/completions HTTP/1.1\r\nContent-Length: ${bytes.size}\r\n\r\n"
        val input = ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1) + bytes)
        val req = (HttpRequestParser().parse(input) as ParseResult.Ok).request
        assertThat(req.body.toString(Charsets.UTF_8)).isEqualTo(body)
    }

    @Test
    fun `accepts bare LF line endings`() {
        val req = ok("GET / HTTP/1.0\nHost: localhost\n\n")
        assertThat(req.version).isEqualTo("HTTP/1.0")
        assertThat(req.header("host")).isEqualTo("localhost")
    }

    @Test
    fun `decodes chunked body and ignores trailers`() {
        val req = ok("POST /x HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n4\r\nWiki\r\n5;ext=1\r\npedia\r\n0\r\nX-Trailer: y\r\n\r\n")
        assertThat(req.body.toString(Charsets.UTF_8)).isEqualTo("Wikipedia")
    }

    @Test
    fun `empty stream is Closed`() {
        assertThat(parse("")).isEqualTo(ParseResult.Closed)
    }

    @Test
    fun `truncated request line is 400`() {
        assertThat(status("GET /v1")).isEqualTo(400)
    }

    @Test
    fun `malformed request lines are 400`() {
        assertThat(status("GARBAGE\r\n\r\n")).isEqualTo(400)
        assertThat(status("GET  /x HTTP/1.1\r\n\r\n")).isEqualTo(400)
        assertThat(status("get /x HTTP/1.1\r\n\r\n")).isEqualTo(400)
        assertThat(status("GET http://evil/x HTTP/1.1\r\n\r\n")).isEqualTo(400)
    }

    @Test
    fun `unsupported HTTP version is 505`() {
        assertThat(status("GET / HTTP/2.0\r\n\r\n")).isEqualTo(505)
    }

    @Test
    fun `malformed header is 400`() {
        assertThat(status("GET / HTTP/1.1\r\nNoColonHere\r\n\r\n")).isEqualTo(400)
        assertThat(status("GET / HTTP/1.1\r\nBad Name: x\r\n\r\n")).isEqualTo(400)
        assertThat(status("GET / HTTP/1.1\r\n: empty\r\n\r\n")).isEqualTo(400)
    }

    @Test
    fun `incomplete header block is 400`() {
        assertThat(status("GET / HTTP/1.1\r\nHost: x\r\n")).isEqualTo(400)
    }

    @Test
    fun `oversized header block is 431`() {
        val parser = HttpRequestParser(maxHeaderBytes = 64)
        assertThat(status("GET / HTTP/1.1\r\nX-Long: ${"a".repeat(100)}\r\n\r\n", parser)).isEqualTo(431)
    }

    @Test
    fun `too many headers is 431`() {
        val headers = (1..HttpRequestParser.MAX_HEADERS + 1).joinToString("") { "X-$it: v\r\n" }
        assertThat(status("GET / HTTP/1.1\r\n$headers\r\n")).isEqualTo(431)
    }

    @Test
    fun `oversized body is 413`() {
        val parser = HttpRequestParser(maxBodyBytes = 10)
        assertThat(status("POST / HTTP/1.1\r\nContent-Length: 11\r\n\r\n01234567890", parser)).isEqualTo(413)
        assertThat(status("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nb\r\n01234567890\r\n0\r\n\r\n", parser)).isEqualTo(413)
    }

    @Test
    fun `invalid or conflicting Content-Length is 400`() {
        assertThat(status("POST / HTTP/1.1\r\nContent-Length: -1\r\n\r\n")).isEqualTo(400)
        assertThat(status("POST / HTTP/1.1\r\nContent-Length: abc\r\n\r\n")).isEqualTo(400)
        assertThat(status("POST / HTTP/1.1\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\nabc")).isEqualTo(400)
    }

    @Test
    fun `body shorter than Content-Length is 400`() {
        assertThat(status("POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nabc")).isEqualTo(400)
    }

    @Test
    fun `Transfer-Encoding with Content-Length is 400 and unknown coding is 501`() {
        assertThat(status("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\nContent-Length: 3\r\n\r\nabc")).isEqualTo(400)
        assertThat(status("POST / HTTP/1.1\r\nTransfer-Encoding: gzip\r\n\r\n")).isEqualTo(501)
    }

    @Test
    fun `malformed chunked bodies are 400`() {
        assertThat(status("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nzz\r\n")).isEqualTo(400)
        assertThat(status("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n5\r\nab")).isEqualTo(400)
        assertThat(status("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nabXX\r\n0\r\n\r\n")).isEqualTo(400)
    }

    @Test
    fun `Expect 100-continue invokes the callback before the body`() {
        var called = false
        val result = parse("POST / HTTP/1.1\r\nExpect: 100-continue\r\nContent-Length: 2\r\n\r\nhi", onContinue = { called = true })
        assertThat(result).isInstanceOf(ParseResult.Ok::class.java)
        assertThat(called).isTrue()
    }
}
