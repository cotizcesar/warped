package com.warped.data.local.apiserver

import com.warped.data.local.generation.GenerationKeepAlive
import com.warped.data.local.inference.EngineManager
import com.warped.di.LlmHelperQualifiers
import com.warped.domain.llm.LlmModelHelper
import com.warped.domain.model.ActiveModelSelection
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.StreamToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Production [ApiInferenceBackend]: the on-device model the user selected
 * in Warped, run through the same local path as the in-app chat
 * ([LlmModelHelper] → LiteRTLmProvider → [EngineManager]'s single engine).
 *
 * Busy policy: an in-app turn (keep-alive ref-count or a native generation
 * in flight) makes [tryAcquire] fail; while an API request holds the engine,
 * the provider rejects in-app turns (see [EngineManager.tryBeginApiGeneration]).
 */
@Singleton
class LocalModelApiBackend @Inject constructor(
    @param:Named(LlmHelperQualifiers.LITE_RT_LM) private val helper: LlmModelHelper,
    private val engineManager: EngineManager,
    private val selection: ActiveModelSelection,
    private val keepAlive: GenerationKeepAlive,
) : ApiInferenceBackend {

    /** Engine-supported local model path (.litertlm / .task / .gguf) the user selected, if any. */
    private fun selectedModelPath(): String? =
        selection.localSelection.value.modelId?.takeIf {
            it.endsWith(".litertlm", ignoreCase = true) ||
                it.endsWith(".task", ignoreCase = true) ||
                it.endsWith(".gguf", ignoreCase = true)
        }

    override fun currentModelId(): String? = selectedModelPath()?.substringAfterLast('/')

    override fun tryAcquire(): Boolean {
        if (keepAlive.isActive) return false
        if (!engineManager.tryBeginApiGeneration()) return false
        // Re-check after taking the flag: an in-app turn that began in between
        // will see the flag and back off, but don't start under its feet either.
        if (keepAlive.isActive) {
            engineManager.endApiGeneration()
            return false
        }
        return true
    }

    override fun release() {
        engineManager.endApiGeneration()
    }

    override fun generate(request: ChatRequest): Flow<StreamToken> = flow {
        val path = selectedModelPath()
        if (path == null) {
            emit(StreamToken.Error("No on-device model is selected in Warped."))
            return@flow
        }
        try {
            // No-op when the selected model is already mounted.
            helper.initialize(path)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "LocalModelApiBackend: model load failed")
            emit(StreamToken.Error("Failed to load the on-device model: ${e.message ?: "unknown error"}"))
            return@flow
        }
        emitAll(helper.runInference(request, enableThinking = false))
    }.onCompletion { cause ->
        // Cancel active native decoding BEFORE resetting/closing the conversation
        // to avoid native use-after-close / deadlock on client disconnect.
        if (cause != null) runCatching { helper.stopResponse() }
        // Stateless API: drop the request's native conversation (frees its KV
        // cache); the in-app chat rebuilds its own from its historyKey anyway.
        runCatching { helper.resetConversation() }
    }

    override fun cancel() {
        helper.stopResponse()
    }
}
