package com.warped.data.agentic

import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * Deterministic, 100% offline developer & data utility tool (`format_or_validate`).
 *
 * Supported operations:
 * - `json_format` / `json_validate`
 * - `base64_encode` / `base64_decode`
 * - `jwt_decode` (header + payload only, clearly marked unverified)
 * - `sha256`
 * - `url_encode` / `url_decode`
 * - `regex_test` (payload format: `pattern\n---\ntext`)
 * - `word_count`
 */
object DevFormatValidator {

    private const val MAX_PAYLOAD_CHARS = 32_768
    private const val MAX_OUTPUT_CHARS = 4_000
    private val prettyJson = Json { prettyPrint = true }

    fun execute(operationRaw: String, payload: String): String {
        if (payload.length > MAX_PAYLOAD_CHARS) {
            return "Payload too large (max $MAX_PAYLOAD_CHARS chars)."
        }
        val op = operationRaw.trim().lowercase(Locale.US)
        return try {
            when (op) {
                "json_validate" -> {
                    prettyJson.parseToJsonElement(payload)
                    "Valid JSON (${payload.length} chars)."
                }
                "json_format" -> {
                    val el = prettyJson.parseToJsonElement(payload)
                    prettyJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), el)
                        .take(MAX_OUTPUT_CHARS)
                }
                "base64_encode" -> {
                    Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
                        .take(MAX_OUTPUT_CHARS)
                }
                "base64_decode" -> {
                    val clean = payload.trim()
                    val decoded = runCatching { Base64.getDecoder().decode(clean) }
                        .getOrElse { Base64.getUrlDecoder().decode(clean) }
                    String(decoded, Charsets.UTF_8).take(MAX_OUTPUT_CHARS)
                }
                "jwt_decode" -> decodeJwt(payload.trim())
                "sha256" -> {
                    val digest = MessageDigest.getInstance("SHA-256")
                        .digest(payload.toByteArray(Charsets.UTF_8))
                    digest.joinToString("") { "%02x".format(it) }
                }
                "url_encode" -> URLEncoder.encode(payload, "UTF-8").take(MAX_OUTPUT_CHARS)
                "url_decode" -> URLDecoder.decode(payload, "UTF-8").take(MAX_OUTPUT_CHARS)
                "regex_test" -> testRegex(payload)
                "word_count" -> countStats(payload)
                else -> "Unsupported operation '$operationRaw'. Supported: json_validate, json_format, " +
                    "base64_encode, base64_decode, jwt_decode, sha256, url_encode, url_decode, regex_test, word_count."
            }
        } catch (e: Exception) {
            "Error ($op): ${e.message?.take(200) ?: "invalid input"}"
        }
    }

    private fun decodeJwt(token: String): String {
        val parts = token.split('.')
        if (parts.size < 2) return "Invalid JWT: expected at least 2 dot-separated segments."
        fun decodeSeg(seg: String): String {
            val padded = when (seg.length % 4) {
                2 -> "$seg=="
                3 -> "$seg="
                else -> seg
            }
            val raw = String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
            return runCatching {
                val el = prettyJson.parseToJsonElement(raw)
                prettyJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), el)
            }.getOrDefault(raw)
        }
        return "JWT Header:\n${decodeSeg(parts[0])}\n\nJWT Payload (signature NOT verified):\n${decodeSeg(parts[1])}"
            .take(MAX_OUTPUT_CHARS)
    }

    private class BoundedCharSequence(
        private val delegate: CharSequence,
        private val maxSteps: Int = 200_000,
    ) : CharSequence {
        private var steps = 0
        override val length: Int get() = delegate.length
        override fun get(index: Int): Char {
            if (++steps > maxSteps) throw IllegalStateException("Regex evaluation limit exceeded")
            return delegate[index]
        }
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            delegate.subSequence(startIndex, endIndex)
    }

    private fun testRegex(payload: String): String {
        val sepIdx = payload.indexOf("\n---\n")
        if (sepIdx < 0) {
            return "Invalid regex_test payload. Format as: <pattern>\\n---\\n<text>"
        }
        val pattern = payload.substring(0, sepIdx)
        val text = payload.substring(sepIdx + 5).take(4_096)
        if (pattern.length > 256) return "Regex pattern too long (max 256 chars)."
        val regex = Regex(pattern)
        val bounded = BoundedCharSequence(text)
        val matches = regex.findAll(bounded).take(20).toList()
        if (matches.isEmpty()) return "No matches for /$pattern/."
        val list = matches.mapIndexed { idx, m ->
            "${idx + 1}. \"${m.value.take(120)}\" (at ${m.range.first}..${m.range.last})"
        }.joinToString("\n")
        return "Found ${matches.size} match(es) for /$pattern/:\n$list".take(MAX_OUTPUT_CHARS)
    }

    private fun countStats(text: String): String {
        val chars = text.length
        val charsNoSpaces = text.count { !it.isWhitespace() }
        val words = text.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.size ?: 0
        val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
        return "Words: $words | Characters: $chars ($charsNoSpaces non-whitespace) | Lines: $lines"
    }
}
