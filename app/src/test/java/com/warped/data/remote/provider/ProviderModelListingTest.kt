package com.warped.data.remote.provider

import com.google.common.truth.Truth.assertThat
import com.sun.net.httpserver.HttpServer
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Wire-level checks of model listing against a loopback JDK HttpServer:
 * the exact path (no `/v1` doubling for versioned bases), the auth
 * headers, and both Anthropic response shapes (Claude API + LM Studio).
 * The key below is a fixed placeholder, never a real credential.
 */
class ProviderModelListingTest {

    private data class Seen(val path: String, val query: String?, val headers: Map<String, String?>)

    private lateinit var server: HttpServer
    private val seen = CopyOnWriteArrayList<Seen>()
    private val routes = mutableMapOf<String, (String?) -> Pair<Int, String>>()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @BeforeEach
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path
            val query = ex.requestURI.rawQuery
            seen += Seen(
                path,
                query,
                listOf("Authorization", "x-api-key", "anthropic-version")
                    .associateWith { ex.requestHeaders.getFirst(it) },
            )
            val (code, body) = routes[path]?.invoke(query) ?: (404 to "")
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.start()
    }

    @AfterEach
    fun stop() = server.stop(0)

    @Test
    fun `openai provider lists under a versioned base without doubling v1`() = runTest {
        routes["/v1beta/openai/models"] = { 200 to """{"object":"list","data":[{"id":"a"},{"id":"b"}]}""" }
        val provider = OpenAIProvider(
            baseUrl = "$base/v1beta/openai/",
            modelId = "x",
            endpointId = 1,
            apiKey = PLACEHOLDER_KEY,
            inputSanitizer = mockk(relaxed = true),
        )
        val models = provider.listModels().getOrThrow()
        assertThat(models.map { it.id }).containsExactly("a", "b").inOrder()
        assertThat(seen.single().path).isEqualTo("/v1beta/openai/models")
        assertThat(seen.single().headers["Authorization"]).isEqualTo("Bearer $PLACEHOLDER_KEY")
    }

    @Test
    fun `openai provider keeps v1 insertion for plain hosts`() = runTest {
        routes["/v1/models"] = { 200 to """{"data":[{"id":"m"}]}""" }
        val provider = OpenAIProvider(
            baseUrl = "$base/",
            modelId = "x",
            endpointId = 1,
            inputSanitizer = mockk(relaxed = true),
        )
        assertThat(provider.listModels().getOrThrow().map { it.id }).containsExactly("m")
        assertThat(seen.single().headers["Authorization"]).isNull()
    }

    @Test
    fun `openai provider surfaces the http status`() = runTest {
        routes["/v1/models"] = { 401 to """{"error":{"message":"no"}}""" }
        val provider = OpenAIProvider(baseUrl = base, modelId = "x", endpointId = 1, inputSanitizer = mockk(relaxed = true))
        val error = provider.listModels().exceptionOrNull()
        assertThat(error).isInstanceOf(RemoteHttpException::class.java)
        assertThat((error as RemoteHttpException).code).isEqualTo(401)
    }

    @Test
    fun `anthropic provider lists the claude api shape with pagination and headers`() = runTest {
        routes["/v1/models"] = { query ->
            if (query.orEmpty().contains("after_id=m2")) {
                200 to """{"data":[{"type":"model","id":"m3","display_name":"Model 3"}],"has_more":false,"first_id":"m3","last_id":"m3"}"""
            } else {
                200 to """{"data":[{"type":"model","id":"m1","display_name":"Model 1","capabilities":null},{"type":"model","id":"m2","display_name":"Model 2"}],"has_more":true,"first_id":"m1","last_id":"m2"}"""
            }
        }
        val provider = AnthropicProvider(
            baseUrl = "$base/",
            modelId = "x",
            apiKey = PLACEHOLDER_KEY,
            inputSanitizer = mockk(relaxed = true),
        )
        val models = provider.listModels().getOrThrow()
        assertThat(models.map { it.id }).containsExactly("m1", "m2", "m3").inOrder()
        assertThat(models.first().name).isEqualTo("Model 1")
        assertThat(seen).hasSize(2)
        assertThat(seen[0].query).contains("limit=1000")
        seen.forEach {
            assertThat(it.path).isEqualTo("/v1/models")
            assertThat(it.headers["x-api-key"]).isEqualTo(PLACEHOLDER_KEY)
            assertThat(it.headers["anthropic-version"]).isEqualTo("2023-06-01")
        }
    }

    @Test
    fun `anthropic provider lists lm studio's openai-style shape without a key`() = runTest {
        routes["/v1/models"] = { 200 to """{"object":"list","data":[{"id":"qwen3-8b","object":"model","owned_by":"organization_owner"}]}""" }
        val provider = AnthropicProvider(baseUrl = base, modelId = "x", apiKey = null, inputSanitizer = mockk(relaxed = true))
        val models = provider.listModels().getOrThrow()
        assertThat(models.map { it.id }).containsExactly("qwen3-8b")
        assertThat(models.single().name).isEqualTo("qwen3-8b")
        assertThat(seen.single().headers["x-api-key"]).isNull()
    }

    @Test
    fun `custom provider honours a versioned base`() = runTest {
        routes["/api/v1/models"] = { 200 to """{"data":[{"id":"c"}]}""" }
        val provider = CustomProvider(baseUrl = "$base/api/v1", modelId = "x")
        assertThat(provider.listModels().getOrThrow().map { it.id }).containsExactly("c")
        assertThat(seen.single().path).isEqualTo("/api/v1/models")
    }

    private companion object {
        const val PLACEHOLDER_KEY = "test-placeholder-not-a-key"
    }
}
