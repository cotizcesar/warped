package com.warped.data.local.inference

import com.warped.data.remote.provider.ThinkStripFilter
import com.warped.domain.llm.LlmModelHelper
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.ProviderType
import com.warped.domain.model.StreamToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [LlmModelHelper] for the local LiteRT-LM backend. Wraps the existing [LiteRTLmProvider]
 * (which is the per-call streaming/conversation factory) and [EngineManager] (which owns
 * the single loaded model and mmap-only cache).
 *
 * Contract:
 *  - [initialize] dispatches `EngineManager.switchToLiteRT` on `Dispatchers.IO`. The
 *    switch is a no-op if the requested model is already loaded.
 *  - [runInference] delegates to `LiteRTLmProvider.chat`, which already runs the
 *    per-token collection on `Dispatchers.Default`. We re-`flowOn(Dispatchers.Default)`
 *    for clarity.
 *  - [resetConversation] delegates to `LiteRTLmProvider.resetConversation`.
 *  - [stopResponse] delegates to `LiteRTLmProvider.cancelActiveGeneration`, which
 *    halts native generation via `Conversation.cancelProcess()` while keeping the
 *    conversation reusable for the next turn. No sentinel Job: Stop must reach the
 *    native handle.
 *  - [cleanUp] resets the conversation and unloads the engine. After this, the helper
 *    is unusable until [initialize] is called again.
 */
@Singleton
class LiteRtLlmHelper @Inject constructor(
    private val liteRTLmProvider: LiteRTLmProvider,
    private val engineManager: EngineManager,
    private val llamaCppProvider: LlamaCppProvider,
) : LlmModelHelper {

    internal constructor(
        liteRTLmProvider: LiteRTLmProvider,
        engineManager: EngineManager,
    ) : this(liteRTLmProvider, engineManager, LlamaCppProvider(engineManager, InputSanitizer()))

    override val type: ProviderType = ProviderType.LITE_RT_LM

    @Volatile
    private var initializedModelPath: String? = null

    override suspend fun initialize(modelPath: String) {
        val active = engineManager.getActiveEngine()
        if (active?.modelPath == modelPath && engineManager.isEngineLoaded()) {
            initializedModelPath = modelPath
            Timber.d("LiteRtLlmHelper: model $modelPath already loaded, skipping initialize")
            return
        }
        Timber.d("LiteRtLlmHelper: initialize(modelPath=$modelPath) — dispatching to IO")
        withContext(Dispatchers.IO) {
            engineManager.switchToLiteRT(modelPath)
        }
        initializedModelPath = modelPath
        // Ensure BOTH providers drop stale conversation handles on any model switch.
        liteRTLmProvider.resetConversation()
        llamaCppProvider.resetConversation()
    }

    /** Proactively prefill the native conversation preface after model mount. */
    suspend fun warmUpConversation(
        parameters: com.warped.domain.model.GenerationParameters,
        systemPrompt: String? = null,
        webOverride: Boolean? = null,
        thinking: Boolean = false,
        historyKey: String? = null,
    ) {
        if (engineManager.getActiveEngine()?.type == EngineType.LLAMA_CPP) return
        liteRTLmProvider.warmUpConversation(
            parameters = parameters,
            systemPrompt = systemPrompt,
            webOverride = webOverride,
            thinking = thinking,
            historyKey = historyKey,
        )
    }

    override fun runInference(
        request: ChatRequest,
        enableThinking: Boolean,
    ): Flow<StreamToken> {
        val effectiveRequest = request.copy(
            parameters = request.parameters.copy(reasoningEnabled = enableThinking),
        )
        val isGguf = engineManager.getActiveEngine()?.type == EngineType.LLAMA_CPP ||
            initializedModelPath?.endsWith(".gguf", ignoreCase = true) == true
        if (isGguf) {
            return llamaCppProvider.chat(effectiveRequest)
        }
        val raw = liteRTLmProvider.chat(effectiveRequest)
        return raw
            .let { upstream ->
                if (enableThinking) upstream
                else flow {
                    val thinkFilter = ThinkStripFilter()
                    upstream.collect { token ->
                        when (token) {
                            is StreamToken.Delta -> {
                                val clean = thinkFilter.filterDelta(token.content)
                                if (clean.isNotEmpty()) emit(StreamToken.Delta(clean))
                            }
                            is StreamToken.Done -> {
                                val trailing = thinkFilter.flush()
                                if (trailing.isNotEmpty()) emit(StreamToken.Delta(trailing))
                                emit(StreamToken.Done(stats = token.stats, reasoning = null))
                            }
                            is StreamToken.Error -> emit(token)
                            is StreamToken.Thinking -> Unit
                            is StreamToken.ToolStatus -> emit(token)
                            is StreamToken.ToolCompleted -> emit(token)
                            is StreamToken.ToolsUnsupported -> emit(token)
                        }
                    }
                }
            }
            .flowOn(Dispatchers.Default)
    }

    override fun resetConversation() {
        liteRTLmProvider.resetConversation()
        llamaCppProvider.resetConversation()
    }

    override fun stopResponse() {
        // 46-01 RUNTIME-14: halt native generation, keep the conversation alive.
        // Never throws: Stop must be safe when idle.
        try {
            liteRTLmProvider.cancelActiveGeneration()
        } catch (e: Exception) {
            Timber.w(e, "LiteRtLlmHelper: cancelActiveGeneration failed")
        }
        try {
            llamaCppProvider.cancelActiveGeneration()
        } catch (e: Exception) {
            Timber.w(e, "LiteRtLlmHelper: llama.cpp cancelActiveGeneration failed")
        }
    }

    override fun cleanUp() {
        Timber.d("LiteRtLlmHelper: cleanUp — unloading engine and resetting state")
        stopResponse()
        liteRTLmProvider.resetConversation()
        llamaCppProvider.resetConversation()
        try {
            engineManager.unloadCurrent()
        } catch (e: Exception) {
            Timber.w(e, "LiteRtLlmHelper: engine unload during cleanUp failed")
        }
        initializedModelPath = null
    }

    private companion object {
        private val THINK_TAG_REGEX = Regex("(?is)<think>.*?</think>")
        fun stripThinkTags(s: String): String =
            if (!s.contains("<think>", ignoreCase = true)) s
            else THINK_TAG_REGEX.replace(s, "").trimStart()
    }
}
