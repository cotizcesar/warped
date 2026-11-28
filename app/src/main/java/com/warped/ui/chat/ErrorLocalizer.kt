package com.warped.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.warped.R

/**
 * Turns the technical English error strings produced by providers/engines
 * (no resource access in the data layer) into localized, actionable copy.
 * Classification is pure and unit-tested; the technical detail is kept.
 */
object ErrorLocalizer {

    sealed interface Kind {
        data object ConnectionFailed : Kind
        data object ConnectionLost : Kind
        data object Unauthorized : Kind
        data object RateLimited : Kind
        data object NotFound : Kind
        data object ServerError : Kind
        data class Http(val code: Int) : Kind
        data object EmptyResponse : Kind
        data object EngineRecovery : Kind
        data object EngineNotLoaded : Kind
        data object EngineLoadFailed : Kind
        data object NativeError : Kind
        data object Unknown : Kind
    }

    data class Classified(val kind: Kind, val detail: String?)

    private val HTTP = Regex("""^HTTP (\d{3})\s*:?\s*(.*)""", RegexOption.DOT_MATCHES_ALL)

    fun classify(raw: String): Classified {
        val msg = raw.trim()
        HTTP.find(msg)?.let { m ->
            val code = m.groupValues[1].toInt()
            val detail = m.groupValues[2].trim().take(300).ifEmpty { null }
            val kind = when (code) {
                401, 403 -> Kind.Unauthorized
                404 -> Kind.NotFound
                429 -> Kind.RateLimited
                in 500..599 -> Kind.ServerError
                else -> Kind.Http(code)
            }
            return Classified(kind, detail)
        }
        fun after(prefix: String) = msg.removePrefix(prefix).trim().take(300).ifEmpty { null }
        return when {
            msg.startsWith("Connection failed:") -> Classified(Kind.ConnectionFailed, after("Connection failed:"))
            msg.startsWith("Failed to load LM Studio model:") -> Classified(Kind.ConnectionFailed, after("Failed to load LM Studio model:"))
            msg.startsWith("Connection lost:") -> Classified(Kind.ConnectionLost, after("Connection lost:"))
            msg.startsWith("No content in response") || msg == "Empty response" -> Classified(Kind.EmptyResponse, null)
            msg.startsWith("Engine failed to recover") -> Classified(Kind.EngineRecovery, null)
            msg.startsWith("No LiteRT-LM engine is loaded") -> Classified(Kind.EngineNotLoaded, null)
            msg.startsWith("Failed to load LiteRT-LM engine:") -> Classified(Kind.EngineLoadFailed, after("Failed to load LiteRT-LM engine:"))
            msg.startsWith("LiteRT-LM native error:") -> Classified(Kind.NativeError, after("LiteRT-LM native error:"))
            msg.startsWith("Chat error:") -> Classified(Kind.Unknown, after("Chat error:"))
            else -> Classified(Kind.Unknown, msg.ifEmpty { null })
        }
    }

    @Composable
    fun localized(raw: String): String {
        val c = classify(raw)
        val base = when (val k = c.kind) {
            Kind.ConnectionFailed -> stringResource(R.string.err_connection_failed)
            Kind.ConnectionLost -> stringResource(R.string.err_connection_lost)
            Kind.Unauthorized -> stringResource(R.string.err_unauthorized)
            Kind.RateLimited -> stringResource(R.string.err_rate_limited)
            Kind.NotFound -> stringResource(R.string.err_not_found)
            Kind.ServerError -> stringResource(R.string.err_server)
            is Kind.Http -> stringResource(R.string.err_http_fmt, k.code)
            Kind.EmptyResponse -> stringResource(R.string.err_empty_response)
            Kind.EngineRecovery -> stringResource(R.string.err_engine_recovery)
            Kind.EngineNotLoaded -> stringResource(R.string.err_engine_not_loaded)
            Kind.EngineLoadFailed -> stringResource(R.string.err_engine_load_failed)
            Kind.NativeError -> stringResource(R.string.err_native)
            Kind.Unknown -> return c.detail ?: stringResource(R.string.err_unknown)
        }
        return if (c.detail != null) "$base\n${c.detail}" else base
    }
}
