package com.warped.data.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

@Serializable
data class McpToolDescriptor(
    val name: String,
    val description: String = "",
    val inputSchemaJson: String = """{"type":"object","properties":{}}""",
)

/**
 * Lightweight MCP (Model Context Protocol) JSON-RPC 2.0 client over HTTP / Streamable HTTP.
 *
 * Supports:
 * - `initialize` handshake + `notifications/initialized` notification (protocolVersion 2024-11-05)
 * - `Mcp-Session-Id` header tracking
 * - `tools/list` dynamic tool discovery
 * - `tools/call` remote tool invocation with recursive JSON encoding for nested objects/arrays
 * - Both direct `application/json` responses and `text/event-stream` SSE-wrapped responses
 * - Cooperative coroutine cancellation (`call.cancel()`).
 */
@Singleton
class McpClient @Inject constructor() {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val idSeq = AtomicLong(1L)

    suspend fun discoverTools(serverUrl: String, authHeader: String?): Result<List<McpToolDescriptor>> =
        withContext(Dispatchers.IO) {
            try {
                val sessionId = initializeSession(serverUrl, authHeader)
                val reqId = idSeq.getAndIncrement()
                val body = rpcRequest(
                    id = reqId,
                    method = "tools/list",
                    params = buildJsonObject { },
                )
                val respObj = postRpc(serverUrl, authHeader, sessionId, body, expectedId = reqId).first
                val toolsArr = respObj["result"]?.jsonObject?.get("tools")?.jsonArray
                    ?: throw IllegalStateException("MCP server returned no tools array")
                val tools = toolsArr.mapNotNull { el ->
                    val obj = el as? JsonObject ?: return@mapNotNull null
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (name.isEmpty()) return@mapNotNull null
                    val desc = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val schema = (obj["inputSchema"] as? JsonObject)?.toString()
                        ?: """{"type":"object","properties":{}}"""
                    McpToolDescriptor(name = name, description = desc, inputSchemaJson = schema)
                }
                Result.success(tools)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun callTool(
        serverUrl: String,
        authHeader: String?,
        toolName: String,
        arguments: Map<String, Any?>,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val sessionId = initializeSession(serverUrl, authHeader)
            val argsObj = buildJsonObject {
                for ((k, v) in arguments) {
                    if (v != null) put(k, anyToJsonElement(v))
                }
            }
            val reqId = idSeq.getAndIncrement()
            val body = rpcRequest(
                id = reqId,
                method = "tools/call",
                params = buildJsonObject {
                    put("name", toolName)
                    put("arguments", argsObj)
                },
            )
            val respObj = postRpc(serverUrl, authHeader, sessionId, body, expectedId = reqId).first
            val resultObj = respObj["result"] as? JsonObject
            val isError = resultObj?.get("isError")?.jsonPrimitive?.booleanOrNull == true
            val text = extractCallResultText(respObj)
            if (isError) Result.failure(IllegalStateException(text)) else Result.success(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun initializeSession(serverUrl: String, authHeader: String?): String? {
        val initId = idSeq.getAndIncrement()
        val initBody = rpcRequest(
            id = initId,
            method = "initialize",
            params = buildJsonObject {
                put("protocolVersion", "2024-11-05")
                putJsonObject("capabilities") {}
                putJsonObject("clientInfo") {
                    put("name", "Warped")
                    put("version", "1.0")
                }
            },
        )
        val sessionId = try {
            postRpc(serverUrl, authHeader, null, initBody, expectedId = initId).second
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        // MCP spec requires sending `notifications/initialized` before tools/list or tools/call.
        val notifBody = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
        }.toString()
        try {
            postNotification(serverUrl, authHeader, sessionId, notifBody)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Non-fatal for lenient servers
        }
        return sessionId
    }

    private fun rpcRequest(id: Long, method: String, params: JsonObject): String = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
        put("params", params)
    }.toString()

    private suspend fun postNotification(
        serverUrl: String,
        authHeader: String?,
        sessionId: String?,
        jsonBody: String,
    ) {
        val call = client.newCall(buildPostRequest(serverUrl, authHeader, sessionId, jsonBody))
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { /* 202/204/200 empty body is expected */ }
        } finally {
            handle?.dispose()
        }
    }

    private suspend fun postRpc(
        serverUrl: String,
        authHeader: String?,
        sessionId: String?,
        jsonBody: String,
        expectedId: Long? = null,
    ): Pair<JsonObject, String?> {
        val call = client.newCall(buildPostRequest(serverUrl, authHeader, sessionId, jsonBody))
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("MCP HTTP ${resp.code}: ${resp.message}")
                }
                val returnedSession = resp.header("Mcp-Session-Id") ?: sessionId
                val raw = resp.body?.source()?.use { src ->
                    src.request(MAX_RESPONSE_BYTES)
                    src.buffer.clone().readUtf8(minOf(src.buffer.size, MAX_RESPONSE_BYTES))
                }.orEmpty()
                val parsed = parseRpcPayload(raw, expectedId)
                    ?: throw IllegalStateException("Invalid JSON-RPC response from MCP server")
                (parsed["error"] as? JsonObject)?.let { err ->
                    val msg = err["message"]?.jsonPrimitive?.contentOrNull ?: err.toString()
                    throw IllegalStateException("MCP error: $msg")
                }
                return parsed to returnedSession
            }
        } finally {
            handle?.dispose()
        }
    }

    private fun buildPostRequest(
        serverUrl: String,
        authHeader: String?,
        sessionId: String?,
        jsonBody: String,
    ): Request {
        val reqBuilder = Request.Builder()
            .url(serverUrl)
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            .post(jsonBody.toRequestBody("application/json".toMediaType()))
        if (!authHeader.isNullOrBlank()) {
            reqBuilder.header("Authorization", authHeader.trim())
        }
        if (!sessionId.isNullOrBlank()) {
            reqBuilder.header("Mcp-Session-Id", sessionId)
        }
        return reqBuilder.build()
    }

    internal fun parseRpcPayload(raw: String, expectedId: Long? = null): JsonObject? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            return runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
        }
        val candidates = trimmed.lines()
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.startsWith("{") }
            .mapNotNull { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
        if (candidates.isEmpty()) return null
        if (expectedId != null) {
            candidates.lastOrNull { it["id"]?.jsonPrimitive?.longOrNull == expectedId }?.let { return it }
        }
        return candidates.lastOrNull()
    }

    internal fun extractCallResultText(respObj: JsonObject): String {
        val result = respObj["result"] as? JsonObject ?: return respObj.toString().take(4000)
        val contentArr = result["content"] as? JsonArray
        if (contentArr != null && contentArr.isNotEmpty()) {
            val joined = contentArr.mapNotNull { part ->
                val obj = part as? JsonObject ?: return@mapNotNull null
                obj["text"]?.jsonPrimitive?.contentOrNull
                    ?: obj["data"]?.jsonPrimitive?.contentOrNull
            }.joinToString("\n")
            if (joined.isNotBlank()) return joined.take(4000)
        }
        return result.toString().take(4000)
    }

    private fun anyToJsonElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        is Boolean -> JsonPrimitive(value)
        is Number -> JsonPrimitive(value)
        is String -> JsonPrimitive(value)
        is Map<*, *> -> JsonObject(
            value.entries.mapNotNull { (k, v) ->
                val key = k?.toString() ?: return@mapNotNull null
                key to anyToJsonElement(v)
            }.toMap(),
        )
        is Iterable<*> -> JsonArray(value.map { anyToJsonElement(it) })
        else -> JsonPrimitive(value.toString())
    }

    private companion object {
        const val MAX_RESPONSE_BYTES = 512L * 1024L
    }
}
