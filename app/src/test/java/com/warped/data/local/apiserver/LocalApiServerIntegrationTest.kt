package com.warped.data.local.apiserver

import com.google.common.truth.Truth.assertThat
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.StreamToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext

/** Starts the real server on a random loopback port with a fake backend and drives it over HTTP. */
@Tag("slow")
class LocalApiServerIntegrationTest {

    private class FakeBackend : ApiInferenceBackend {
        @Volatile var modelId: String? = "gemma-test.litertlm"
        @Volatile var acquire = true
        @Volatile var tokens: List<StreamToken> = listOf(StreamToken.Delta("Hel"), StreamToken.Delta("lo"), StreamToken.Done())
        @Volatile var gate: CompletableDeferred<Unit>? = null
        @Volatile var endless = false
        @Volatile var lastRequest: ChatRequest? = null
        val started = CountDownLatch(1)
        val cancels = AtomicInteger(0)
        val releases = AtomicInteger(0)

        override fun currentModelId() = modelId
        override fun tryAcquire() = acquire
        override fun release() { releases.incrementAndGet() }
        override fun cancel() { cancels.incrementAndGet() }
        override fun generate(request: ChatRequest): Flow<StreamToken> = flow {
            lastRequest = request
            started.countDown()
            gate?.await()
            if (endless) {
                while (coroutineContext.isActive) {
                    emit(StreamToken.Delta("x"))
                    delay(5)
                }
            }
            tokens.forEach { emit(it) }
        }
    }

    private val backend = FakeBackend()
    private var server: LocalApiServer? = null
    private val client = OkHttpClient.Builder().readTimeout(10, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    private val json = "application/json".toMediaType()

    private fun start(config: LocalApiConfig = LocalApiConfig(port = 0, lanAccess = false, apiKey = null)): Int {
        val s = LocalApiServer(backend, config, readTimeoutMs = 2_000)
        server = s
        return s.start()
    }

    @AfterEach
    fun tearDown() {
        server?.stop()
    }

    private fun get(port: Int, path: String, auth: String? = null): Response =
        client.newCall(
            Request.Builder().url("http://127.0.0.1:$port$path").apply { auth?.let { header("Authorization", it) } }.build(),
        ).execute()

    private fun post(port: Int, body: String, auth: String? = null, path: String = "/v1/chat/completions"): Response =
        client.newCall(
            Request.Builder()
                .url("http://127.0.0.1:$port$path")
                .post(body.toRequestBody(json))
                .apply { auth?.let { header("Authorization", it) } }
                .build(),
        ).execute()

    private fun errorCode(response: Response): String? =
        Json.parseToJsonElement(response.body!!.string()).jsonObject["error"]!!.jsonObject["code"]?.jsonPrimitive?.content

    private val hello = """{"model":"any","messages":[{"role":"user","content":"Hi"}]}"""
    private val helloStream = """{"model":"any","stream":true,"messages":[{"role":"user","content":"Hi"}]}"""

    @Test
    fun `lists the selected model`() {
        val port = start()
        get(port, "/v1/models").use { r ->
            assertThat(r.code).isEqualTo(200)
            val data = Json.parseToJsonElement(r.body!!.string()).jsonObject["data"]!!.jsonArray
            assertThat(data.map { it.jsonObject["id"]!!.jsonPrimitive.content }).containsExactly("gemma-test.litertlm")
        }
        get(port, "/v1/models/gemma-test.litertlm").use { assertThat(it.code).isEqualTo(200) }
        get(port, "/v1/models/other").use { assertThat(it.code).isEqualTo(404) }
    }

    @Test
    fun `non-streaming completion returns chat_completion`() {
        val port = start()
        post(port, hello).use { r ->
            assertThat(r.code).isEqualTo(200)
            val obj = Json.parseToJsonElement(r.body!!.string()).jsonObject
            assertThat(obj["object"]!!.jsonPrimitive.content).isEqualTo("chat.completion")
            assertThat(obj["model"]!!.jsonPrimitive.content).isEqualTo("gemma-test.litertlm")
            val message = obj["choices"]!!.jsonArray[0].jsonObject["message"]!!.jsonObject
            assertThat(message["content"]!!.jsonPrimitive.content).isEqualTo("Hello")
            assertThat(message["role"]!!.jsonPrimitive.content).isEqualTo("assistant")
        }
        assertThat(OpenAiProtocol.isApiHistoryKey(backend.lastRequest!!.historyKey)).isTrue()
        assertThat(awaitReleases(1)).isEqualTo(1)
    }

    @Test
    fun `streaming completion emits SSE deltas and DONE`() {
        val port = start()
        post(port, helloStream).use { r ->
            assertThat(r.code).isEqualTo(200)
            assertThat(r.header("Content-Type")).startsWith("text/event-stream")
            val events = r.body!!.string().split("\n\n").filter { it.isNotBlank() }
            assertThat(events.all { it.startsWith("data: ") }).isTrue()
            assertThat(events.last()).isEqualTo("data: [DONE]")
            val chunks = events.dropLast(1).map { Json.parseToJsonElement(it.removePrefix("data: ")).jsonObject }
            val deltas = chunks.map { it["choices"]!!.jsonArray[0].jsonObject["delta"]!!.jsonObject }
            assertThat(deltas.first()["role"]!!.jsonPrimitive.content).isEqualTo("assistant")
            val text = deltas.mapNotNull { it["content"]?.jsonPrimitive?.content }.joinToString("")
            assertThat(text).isEqualTo("Hello")
            val finish = chunks.last()["choices"]!!.jsonArray[0].jsonObject["finish_reason"]!!.jsonPrimitive.content
            assertThat(finish).isEqualTo("stop")
        }
    }

    @Test
    fun `engine error surfaces as OpenAI error JSON`() {
        backend.tokens = listOf(StreamToken.Error("boom"))
        val port = start()
        post(port, hello).use { r ->
            assertThat(r.code).isEqualTo(500)
            assertThat(errorCode(r)).isEqualTo("engine_error")
        }
    }

    @Test
    fun `LAN mode requires the bearer key`() {
        val port = start(LocalApiConfig(port = 0, lanAccess = true, apiKey = "wpd-secret"))
        get(port, "/v1/models").use { r ->
            assertThat(r.code).isEqualTo(401)
            assertThat(errorCode(r)).isEqualTo("invalid_api_key")
        }
        post(port, hello, auth = "Bearer wrong").use { assertThat(it.code).isEqualTo(401) }
        get(port, "/v1/models", auth = "Bearer wpd-secret").use { assertThat(it.code).isEqualTo(200) }
    }

    @Test
    fun `rejects foreign Host header in loopback mode`() {
        val port = start()
        client.newCall(Request.Builder().url("http://127.0.0.1:$port/v1/models").header("Host", "evil.example").build())
            .execute().use { assertThat(it.code).isEqualTo(403) }
    }

    @Test
    fun `second concurrent completion gets 429`() {
        backend.gate = CompletableDeferred()
        val port = start()
        var firstCode = 0
        val first = thread { post(port, hello).use { firstCode = it.code } }
        assertThat(backend.started.await(5, TimeUnit.SECONDS)).isTrue()
        post(port, hello).use { r ->
            assertThat(r.code).isEqualTo(429)
            assertThat(r.header("Retry-After")).isEqualTo("2")
            assertThat(errorCode(r)).isEqualTo("server_busy")
        }
        backend.gate!!.complete(Unit)
        first.join(5_000)
        assertThat(firstCode).isEqualTo(200)
    }

    @Test
    fun `in-app generation makes the API answer 503`() {
        backend.acquire = false
        val port = start()
        post(port, hello).use { r ->
            assertThat(r.code).isEqualTo(503)
            assertThat(errorCode(r)).isEqualTo("app_busy")
        }
        assertThat(backend.lastRequest).isNull()
    }

    @Test
    fun `no selected model is 503 and an empty model list`() {
        backend.modelId = null
        val port = start()
        post(port, hello).use { r ->
            assertThat(r.code).isEqualTo(503)
            assertThat(errorCode(r)).isEqualTo("model_not_loaded")
        }
        get(port, "/v1/models").use { r ->
            assertThat(Json.parseToJsonElement(r.body!!.string()).jsonObject["data"]!!.jsonArray).isEmpty()
        }
    }

    @Test
    fun `bad requests get 400, 404 and 405`() {
        val port = start()
        post(port, "{not json").use { r ->
            assertThat(r.code).isEqualTo(400)
            assertThat(errorCode(r)).isEqualTo("invalid_request")
        }
        post(port, """{"messages":[]}""").use { assertThat(it.code).isEqualTo(400) }
        get(port, "/v1/nope").use { assertThat(it.code).isEqualTo(404) }
        get(port, "/v1/chat/completions").use { r ->
            assertThat(r.code).isEqualTo(405)
            assertThat(r.header("Allow")).isEqualTo("POST")
        }
        // Base URL without /v1 also works (some clients strip it).
        post(port, hello, path = "/chat/completions").use { assertThat(it.code).isEqualTo(200) }
    }

    @Test
    fun `malformed raw request gets 400 and idle client gets 408`() {
        val port = start()
        Socket("127.0.0.1", port).use { s ->
            s.getOutputStream().write("NONSENSE\r\n\r\n".toByteArray())
            val reply = s.getInputStream().bufferedReader().readLine()
            assertThat(reply).isEqualTo("HTTP/1.1 400 Bad Request")
        }
        Socket("127.0.0.1", port).use { s ->
            s.getOutputStream().write("GET /v1/models HTTP/1.1\r\n".toByteArray())
            s.soTimeout = 5_000
            val reply = s.getInputStream().bufferedReader().readLine()
            assertThat(reply).isEqualTo("HTTP/1.1 408 Request Timeout")
        }
    }

    @Test
    fun `client disconnect mid-stream cancels the generation`() {
        backend.endless = true
        val port = start()
        val response = post(port, helloStream)
        val source = response.body!!.source()
        assertThat(source.readUtf8Line()).startsWith("data: ")
        response.close()
        val deadline = System.currentTimeMillis() + 5_000
        while (backend.releases.get() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertThat(backend.cancels.get()).isAtLeast(1)
        assertThat(awaitReleases(1)).isEqualTo(1)
        // The engine is released so the next request is served.
        backend.endless = false
        runBlocking { delay(50) }
        post(port, hello).use { assertThat(it.code).isEqualTo(200) }
    }

    /**
     * The server releases the engine right AFTER the response is written, so
     * a client can finish reading first; wait (bounded) for the release.
     */
    private fun awaitReleases(expected: Int, timeoutMs: Long = 2_000): Int {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (backend.releases.get() < expected && System.currentTimeMillis() < deadline) Thread.sleep(10)
        return backend.releases.get()
    }
}
