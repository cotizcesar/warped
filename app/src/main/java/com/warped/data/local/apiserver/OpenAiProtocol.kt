package com.warped.data.local.apiserver

import com.warped.domain.model.ChatMessage
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.GenerationParameters
import com.warped.domain.model.Role
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.UUID

// ---------------------------------------------------------------------------
// Wire DTOs (OpenAI Chat Completions subset)
// ---------------------------------------------------------------------------

@Serializable
data class OaiChatRequest(
    val model: String? = null,
    val messages: List<OaiMessage> = emptyList(),
    val stream: Boolean = false,
    val temperature: Float? = null,
    @SerialName("top_p") val topP: Float? = null,
    @SerialName("top_k") val topK: Int? = null,
    @SerialName("max_tokens") val maxTokens: Int? = null,
    @SerialName("max_completion_tokens") val maxCompletionTokens: Int? = null,
    val seed: Int? = null,
    val n: Int? = null,
)

/** [content] is a string, an array of content parts, or null. */
@Serializable
data class OaiMessage(
    val role: String,
    val content: JsonElement? = null,
)

@Serializable
data class OaiModel(
    val id: String,
    @SerialName("object") val obj: String = "model",
    val created: Long,
    @SerialName("owned_by") val ownedBy: String = "warped",
)

@Serializable
data class OaiModelList(
    @SerialName("object") val obj: String = "list",
    val data: List<OaiModel>,
)

@Serializable
data class OaiAssistantMessage(val role: String = "assistant", val content: String)

@Serializable
data class OaiChoice(
    val index: Int = 0,
    val message: OaiAssistantMessage,
    @SerialName("finish_reason") val finishReason: String = "stop",
)

@Serializable
data class OaiUsage(
    @SerialName("prompt_tokens") val promptTokens: Int,
    @SerialName("completion_tokens") val completionTokens: Int,
    @SerialName("total_tokens") val totalTokens: Int,
)

@Serializable
data class OaiChatCompletion(
    val id: String,
    @SerialName("object") val obj: String = "chat.completion",
    val created: Long,
    val model: String,
    val choices: List<OaiChoice>,
    val usage: OaiUsage,
)

/** Streaming delta; unset fields are omitted on the wire (OpenAI sends `{}` on the final chunk). */
data class OaiDelta(val role: String? = null, val content: String? = null) {
    fun toJson(): JsonObject = buildJsonObject {
        role?.let { put("role", it) }
        content?.let { put("content", it) }
    }
}

@Serializable
data class OaiChunkChoice(
    val index: Int = 0,
    val delta: JsonObject,
    @SerialName("finish_reason") val finishReason: String? = null,
)

@Serializable
data class OaiChatChunk(
    val id: String,
    @SerialName("object") val obj: String = "chat.completion.chunk",
    val created: Long,
    val model: String,
    val choices: List<OaiChunkChoice>,
)

@Serializable
data class OaiErrorBody(
    val message: String,
    val type: String,
    val param: String? = null,
    val code: String? = null,
)

@Serializable
data class OaiError(val error: OaiErrorBody)

// ---------------------------------------------------------------------------
// Protocol helpers
// ---------------------------------------------------------------------------

/** Request validation failure → HTTP 400 with an OpenAI `invalid_request_error`. */
class OaiRequestException(message: String, val param: String? = null) : Exception(message)

object OpenAiProtocol {

    /** Prefix of every [ChatRequest.historyKey] the API server issues (see LiteRTLmProvider gate). */
    const val HISTORY_KEY_PREFIX = "local-api:"

    /** Output cap: phone-class models + a 4K context leave no room for more. */
    const val MAX_OUTPUT_TOKENS = 3072
    const val DEFAULT_OUTPUT_TOKENS = 1024
    const val CONTEXT_SIZE = 4096

    /**
     * Lenient on input (unknown OpenAI fields are ignored), explicit on
     * output: nulls such as `finish_reason: null` / `param: null` are
     * encoded like OpenAI does, for strict client SDK models.
     */
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
        encodeDefaults = true
        isLenient = false
    }

    fun isApiHistoryKey(key: String?): Boolean = key?.startsWith(HISTORY_KEY_PREFIX) == true

    fun newCompletionId(): String = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "")

    /** Parses a request body; malformed JSON / types become [OaiRequestException]. */
    fun parseChatRequest(body: ByteArray): OaiChatRequest {
        if (body.isEmpty()) throw OaiRequestException("Request body is empty; expected a JSON object")
        return try {
            json.decodeFromString(OaiChatRequest.serializer(), body.toString(Charsets.UTF_8))
        } catch (e: SerializationException) {
            throw OaiRequestException("Invalid JSON body: ${e.message?.lineSequence()?.firstOrNull() ?: "parse error"}")
        } catch (e: IllegalArgumentException) {
            throw OaiRequestException("Invalid JSON body: ${e.message?.lineSequence()?.firstOrNull() ?: "parse error"}")
        }
    }

    /**
     * Maps an OpenAI request onto Warped's stateless [ChatRequest]. Every call
     * gets a fresh [ChatRequest.historyKey] so the local provider builds a
     * new native conversation from exactly these messages — never reusing
     * (or clobbering the window state of) the in-app chat's conversation.
     * `webOverride = false` keeps the agentic web tools off for API turns.
     */
    fun toChatRequest(req: OaiChatRequest, historyId: String = UUID.randomUUID().toString()): ChatRequest {
        if (req.messages.isEmpty()) throw OaiRequestException("'messages' must be a non-empty array", "messages")
        if (req.n != null && req.n != 1) throw OaiRequestException("Only n=1 is supported", "n")
        val messages = req.messages.mapIndexed { i, m ->
            ChatMessage(role = mapRole(m.role, i), content = textContent(m.content, i))
        }
        val lastTurn = messages.lastOrNull { it.role != Role.SYSTEM }
        if (lastTurn == null || lastTurn.role != Role.USER) {
            throw OaiRequestException("The last non-system message must have role 'user'", "messages")
        }
        if (lastTurn.content.isBlank()) throw OaiRequestException("The last user message is empty", "messages")

        val defaults = GenerationParameters()
        req.temperature?.let { if (it.isNaN() || it < 0f || it > 2f) throw OaiRequestException("'temperature' must be between 0 and 2", "temperature") }
        req.topP?.let { if (it.isNaN() || it <= 0f || it > 1f) throw OaiRequestException("'top_p' must be in (0, 1]", "top_p") }
        req.topK?.let { if (it < 1) throw OaiRequestException("'top_k' must be >= 1", "top_k") }
        val requestedMax = req.maxCompletionTokens ?: req.maxTokens
        requestedMax?.let { if (it < 1) throw OaiRequestException("'max_tokens' must be >= 1", "max_tokens") }

        return ChatRequest(
            messages = messages,
            parameters = defaults.copy(
                temperature = req.temperature ?: defaults.temperature,
                topP = req.topP ?: defaults.topP,
                topK = req.topK?.coerceAtMost(100) ?: defaults.topK,
                maxTokens = (requestedMax ?: DEFAULT_OUTPUT_TOKENS).coerceAtMost(MAX_OUTPUT_TOKENS),
                contextSize = CONTEXT_SIZE,
                seed = req.seed ?: defaults.seed,
                reasoningEnabled = false,
            ),
            webOverride = false,
            historyKey = HISTORY_KEY_PREFIX + historyId,
        )
    }

    private fun mapRole(role: String, index: Int): Role = when (role.lowercase()) {
        "system", "developer" -> Role.SYSTEM
        "user" -> Role.USER
        "assistant" -> Role.ASSISTANT
        // Tool results replay as model-side history (same as legacy Role.TOOL rows).
        "tool", "function" -> Role.TOOL
        else -> throw OaiRequestException("Unsupported role '$role' in messages[$index]", "messages[$index].role")
    }

    /** Flattens string / text-part content; non-text parts are rejected explicitly. */
    private fun textContent(content: JsonElement?, index: Int): String = when (content) {
        null, JsonNull -> ""
        is JsonPrimitive -> if (content.isString) content.content
        else throw OaiRequestException("messages[$index].content must be a string or an array", "messages[$index].content")
        is JsonArray -> content.joinToString("\n") { part ->
            val obj = part as? JsonObject
                ?: throw OaiRequestException("messages[$index].content parts must be objects", "messages[$index].content")
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
            if (type != "text") {
                throw OaiRequestException(
                    "Content part type '${type ?: "unknown"}' is not supported; only text is accepted",
                    "messages[$index].content",
                )
            }
            (obj["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw OaiRequestException("Text part without 'text' in messages[$index]", "messages[$index].content")
        }
        is JsonObject -> throw OaiRequestException("messages[$index].content must be a string or an array", "messages[$index].content")
    }

    // --- Response encoding -------------------------------------------------

    fun modelList(modelId: String?, created: Long): String =
        json.encodeToString(
            OaiModelList.serializer(),
            OaiModelList(data = listOfNotNull(modelId?.let { OaiModel(id = it, created = created) })),
        )

    fun completion(id: String, created: Long, model: String, content: String, promptTokens: Int): String {
        val completionTokens = estimateTokens(content)
        return json.encodeToString(
            OaiChatCompletion.serializer(),
            OaiChatCompletion(
                id = id,
                created = created,
                model = model,
                choices = listOf(OaiChoice(message = OaiAssistantMessage(content = content))),
                usage = OaiUsage(promptTokens, completionTokens, promptTokens + completionTokens),
            ),
        )
    }

    /** One SSE event carrying a `chat.completion.chunk`. */
    fun sseChunk(id: String, created: Long, model: String, delta: OaiDelta, finishReason: String? = null): String =
        sseData(
            json.encodeToString(
                OaiChatChunk.serializer(),
                OaiChatChunk(
                    id = id,
                    created = created,
                    model = model,
                    choices = listOf(OaiChunkChoice(delta = delta.toJson(), finishReason = finishReason)),
                ),
            ),
        )

    fun sseData(payload: String): String = "data: $payload\n\n"

    const val SSE_DONE = "data: [DONE]\n\n"

    fun error(message: String, type: String, code: String? = null, param: String? = null): String =
        json.encodeToString(OaiError.serializer(), OaiError(OaiErrorBody(message, type, param, code)))

    /** OpenAI error `type` conventionally paired with an HTTP status. */
    fun errorTypeFor(status: Int): String = when (status) {
        401 -> "authentication_error"
        403 -> "permission_error"
        404 -> "not_found_error"
        429 -> "rate_limit_error"
        in 400..499 -> "invalid_request_error"
        else -> "server_error"
    }

    /** Rough token estimate (≈4 chars/token); the engine exposes no tokenizer counts. */
    fun estimateTokens(text: String): Int = if (text.isEmpty()) 0 else (text.length + 3) / 4

    fun estimatePromptTokens(request: ChatRequest): Int = request.messages.sumOf { estimateTokens(it.content) }
}
