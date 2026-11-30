package com.warped.data.remote.provider

import com.warped.domain.llm.LlmModelHelper
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.ProviderType
import com.warped.domain.model.StreamToken
import com.warped.domain.provider.LlmProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import timber.log.Timber

/**
 * Adapts a stateless OpenAI-compatible / Anthropic / Ollama / Custom
 * [LlmProvider] to the unified [LlmModelHelper] chat surface.
 *
 * The Endpoints form offers these provider types, but the chat path only
 * resolved LM Studio — every send on such an endpoint threw from
 * [ProviderRouter.resolveHelper]. Their `chat()` implementations (SSE
 * streaming, image carry, tool loop) already exist; this adapter wires them.
 *
 * Stateless: a fresh provider is built per turn via [providerFactory] (picks
 * up key rotation and keeps per-turn Call handles isolated). There is no
 * server-side model to load or unload, so [initialize]/[cleanUp] are no-ops
 * and history travels with every request.
 */
class RemoteProviderHelper(
    override val type: ProviderType,
    private val providerFactory: () -> LlmProvider,
) : LlmModelHelper {

    @Volatile
    private var active: LlmProvider? = null

    override suspend fun initialize(modelPath: String) = Unit

    override fun runInference(request: ChatRequest, enableThinking: Boolean): Flow<StreamToken> = flow {
        val provider = providerFactory()
        active = provider
        val effectiveRequest = request.copy(
            parameters = request.parameters.copy(reasoningEnabled = enableThinking),
        )
        try {
            if (enableThinking) {
                provider.chat(effectiveRequest).collect { emit(it) }
            } else {
                val thinkFilter = ThinkStripFilter()
                provider.chat(effectiveRequest).collect { token ->
                    when (token) {
                        is StreamToken.Delta -> {
                            val clean = thinkFilter.filterDelta(token.content)
                            if (clean.isNotEmpty()) emit(StreamToken.Delta(clean))
                        }
                        is StreamToken.Done -> {
                            emit(StreamToken.Done(stats = token.stats, reasoning = null))
                        }
                        is StreamToken.Thinking -> Unit
                        else -> emit(token)
                    }
                }
            }
        } finally {
            if (active === provider) active = null
        }
    }

    override fun resetConversation() = Unit

    override fun stopResponse() {
        val provider = active ?: return
        try {
            when (provider) {
                is OpenAIProvider -> provider.cancelChat()
                is AnthropicProvider -> provider.cancelChat()
                is OllamaProvider -> provider.cancelChat()
                is CustomProvider -> provider.cancelChat()
            }
        } catch (e: Exception) {
            Timber.w(e, "RemoteProviderHelper: cancel failed")
        }
    }

    override fun cleanUp() {
        stopResponse()
    }
}
