package com.warped.data.remote.provider

import com.google.common.truth.Truth.assertThat
import com.warped.data.local.security.ApiKeyStore
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.ConnectionStatus
import com.warped.domain.model.Endpoint
import com.warped.domain.model.ModelInfo
import com.warped.domain.model.ProviderType
import com.warped.domain.model.Role
import com.warped.domain.model.StreamToken
import com.warped.domain.provider.LlmProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class RemoteProviderHelperTest {

    private class FakeProvider(private val tokens: List<StreamToken>) : LlmProvider {
        override val type = ProviderType.OPENAI
        var calls = 0
        override fun chat(request: ChatRequest): Flow<StreamToken> { calls++; return flowOf(*tokens.toTypedArray()) }
        override suspend fun listModels(): Result<List<ModelInfo>> = Result.success(emptyList())
        override suspend fun testConnection(): Result<ConnectionStatus> = Result.success(ConnectionStatus.Connected)
    }

    @Test
    fun `streams the provider chat tokens through the helper surface`() = runTest {
        val fake = FakeProvider(listOf(StreamToken.Delta("Hola"), StreamToken.Done()))
        val helper = RemoteProviderHelper(ProviderType.OPENAI) { fake }
        val request = ChatRequest(messages = listOf(ChatMessage(role = Role.USER, content = "hi")))

        helper.initialize("gpt-x") // no-op, must not throw
        val out = helper.runInference(request).toList()

        assertThat(out).containsExactly(StreamToken.Delta("Hola"), StreamToken.Done()).inOrder()
        assertThat(fake.calls).isEqualTo(1)
        helper.stopResponse() // idle stop is safe
        helper.cleanUp()
    }

    @Test
    fun `router resolves OpenAI, Anthropic, Ollama and Custom instead of throwing`() {
        val keys = mockk<ApiKeyStore> { every { getKey(any()) } returns null }
        val router = ProviderRouter(
            apiKeyStore = keys,
            inputSanitizer = mockk(relaxed = true),
            liteRTLmProvider = { mockk() },
            liteRtLmHelper = { mockk() },
            lmStudioHelper = { mockk() },
        )
        listOf(ProviderType.OPENAI, ProviderType.ANTHROPIC, ProviderType.OLLAMA, ProviderType.CUSTOM).forEach { t ->
            val helper = router.resolveHelper(Endpoint(id = 1, name = "e", url = "http://10.0.0.2:1234", apiType = t), "m")
            assertThat(helper).isInstanceOf(RemoteProviderHelper::class.java)
            assertThat(helper.type).isEqualTo(t)
        }
    }
}
