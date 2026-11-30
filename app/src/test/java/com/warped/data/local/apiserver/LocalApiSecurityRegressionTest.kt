package com.warped.data.local.apiserver

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class LocalApiSecurityRegressionTest {

    @Test
    fun `rejects duplicate Host headers and malformed Host values`() {
        val parser = HttpRequestParser()
        val dupHost = "GET /v1/models HTTP/1.1\r\nHost: 127.0.0.1:8080\r\nHost: evil.com\r\n\r\n"
        val parsed = parser.parse(ByteArrayInputStream(dupHost.toByteArray(Charsets.ISO_8859_1)))
        assertThat(parsed).isInstanceOf(ParseResult.Error::class.java)
        assertThat((parsed as ParseResult.Error).status).isEqualTo(400)

        assertThat(ApiAccess.isAllowedHost("127.0.0.1:8080, evil.com", lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedHost("[::1]garbage", lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedHost("127.0.0.1:99999", lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedHost("127.0.0.1:abc", lanAccess = false)).isFalse()
    }

    @Test
    fun `blocks cross-site Origin and Sec-Fetch-Site and non-JSON Content-Type`() {
        assertThat(ApiAccess.isAllowedOrigin("https://evil.example", null, lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedOrigin(null, "cross-site", lanAccess = false)).isFalse()
        assertThat(ApiAccess.isAllowedOrigin("http://127.0.0.1:3000", "same-site", lanAccess = false)).isTrue()
        assertThat(ApiAccess.isAllowedOrigin(null, null, lanAccess = false)).isTrue()

        assertThat(ApiAccess.isJsonContentType("text/plain")).isFalse()
        assertThat(ApiAccess.isJsonContentType(null)).isFalse()
        assertThat(ApiAccess.isJsonContentType("application/json")).isTrue()
        assertThat(ApiAccess.isJsonContentType("application/json; charset=utf-8")).isTrue()
    }

    @Test
    fun `pre-body validation hook rejects unauthorized request before 100 Continue`() {
        var continued = false
        val raw = "POST /v1/chat/completions HTTP/1.1\r\nHost: 127.0.0.1:8080\r\nExpect: 100-continue\r\nContent-Length: 4\r\n\r\ntest"
        val res = HttpRequestParser().parse(
            input = ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1)),
            onExpectContinue = { continued = true },
            onHeadersParsed = { _, _, _, _ -> ParseResult.Error(401, "Unauthorized") },
        )
        assertThat(continued).isFalse()
        assertThat(res).isEqualTo(ParseResult.Error(401, "Unauthorized"))
    }
}
