package com.warped.data.local.inference

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.Keep
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

data class LlamaGenerationStats(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val error: String? = null,
    val promptTokens: Int = 0,
    val cachedTokens: Int = 0,
    val generatedTokens: Int = 0,
    val prefillMs: Long = 0L,
    val decodeMs: Long = 0L,
    val supportsThinking: Boolean = false,
)

data class LlamaModelCapabilities(
    val desc: String = "",
    val nParams: Long = 0L,
    val nCtxTrain: Int = 0,
    val nCtx: Int = 0,
    val supportsThinking: Boolean = false,
    val supportsTools: Boolean = false,
    val supportsToolCalls: Boolean = false,
)

data class LlamaToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

data class LlamaChatTurnResult(
    val ok: Boolean,
    val cancelled: Boolean = false,
    val error: String? = null,
    val promptTokens: Int = 0,
    val cachedTokens: Int = 0,
    val generatedTokens: Int = 0,
    val prefillMs: Long = 0L,
    val decodeMs: Long = 0L,
    val content: String = "",
    val reasoning: String = "",
    val toolCalls: List<LlamaToolCall> = emptyList(),
)

@Keep
interface LlamaChatStreamCallback {
    @Keep
    fun onContent(delta: String)
    @Keep
    fun onReasoning(delta: String)
}

@Keep
fun interface LlamaTokenCallback {
    @Keep
    fun onToken(piece: String)
}

/**
 * Native llama.cpp inference engine for quantized `.gguf` models.
 *
 * Uses ARMv8.2+/KleidiAI dynamic CPU backend variants (`GGML_BACKEND_DL=ON`),
 * mmap weight loading (sub-second cold init, zero shader cache bloat),
 * Q8_0 KV cache quantization (50% less KV RAM), embedded Jinja chat templates
 * (`enable_thinking` support), and automatic multi-turn KV prefix reuse.
 */
@Keep
@Singleton
class LlamaCppEngine @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    companion object {
        @Volatile
        private var nativeLoaded = false

        private const val MID_RAM_BYTES = 5L * 1024L * 1024L * 1024L
        private const val LOW_RAM_CTX = 1024
        private const val MID_RAM_CTX = 2048
        private const val STANDARD_CTX = 4096

        internal fun resolveContextSize(lowRam: Boolean, totalMemBytes: Long): Int = when {
            lowRam -> LOW_RAM_CTX
            totalMemBytes in 1 until MID_RAM_BYTES -> MID_RAM_CTX
            else -> STANDARD_CTX
        }
    }

    @Volatile
    private var handle: Long = 0L

    @Volatile
    private var loadedModelPath: String? = null

    @Synchronized
    private fun ensureNativeLoaded() {
        if (nativeLoaded) return
        try {
            System.loadLibrary("warped_llama")
            nativeInitBackend(context.applicationInfo.nativeLibraryDir)
            nativeLoaded = true
        } catch (e: UnsatisfiedLinkError) {
            Timber.e(e, "LlamaCppEngine: failed to load libwarped_llama.so")
            throw IllegalStateException("Native llama.cpp library unavailable", e)
        }
    }

    @Synchronized
    fun isInitialized(): Boolean = handle != 0L

    fun getModelPath(): String? = loadedModelPath

    @Synchronized
    fun init(modelPath: String) {
        require(handle == 0L) { "LlamaCppEngine is already initialized. Call close() first." }
        ensureNativeLoaded()

        val lowRam = LowRamDevice.isLowRam(context)
        val totalMemBytes = runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }.totalMem
        }.getOrDefault(0L)

        val nCtx = resolveContextSize(lowRam, totalMemBytes)
        val decodeThreads = CpuTopology.optimalLlmCpuThreads(lowRam)
        val batchThreads = (decodeThreads + 2).coerceAtMost(Runtime.getRuntime().availableProcessors().coerceAtLeast(2))

        Timber.d(
            "LlamaCppEngine: loading %s (nCtx=%d, decodeThreads=%d, batchThreads=%d, kvQ8=true)",
            modelPath.substringAfterLast('/'), nCtx, decodeThreads, batchThreads,
        )
        val h = nativeLoadModel(modelPath, nCtx, decodeThreads, batchThreads, true)
        if (h == 0L) {
            throw IllegalStateException("Failed to load GGUF model: ${modelPath.substringAfterLast('/')}")
        }
        handle = h
        loadedModelPath = modelPath
    }

    fun getCapabilities(): LlamaModelCapabilities {
        val h = handle
        if (h == 0L) return LlamaModelCapabilities()
        return runCatching {
            val obj = JSONObject(nativeGetCapabilitiesJson(h))
            LlamaModelCapabilities(
                desc = obj.optString("desc", ""),
                nParams = obj.optLong("nParams", 0L),
                nCtxTrain = obj.optInt("nCtxTrain", 0),
                nCtx = obj.optInt("nCtx", 0),
                supportsThinking = obj.optBoolean("supportsThinking", false),
                supportsTools = obj.optBoolean("supportsTools", false),
                supportsToolCalls = obj.optBoolean("supportsToolCalls", false),
            )
        }.getOrDefault(LlamaModelCapabilities())
    }

    fun generate(
        roles: Array<String>,
        contents: Array<String>,
        enableThinking: Boolean,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        callback: LlamaTokenCallback,
    ): LlamaGenerationStats {
        val h = handle
        if (h == 0L) return LlamaGenerationStats(ok = false, error = "Engine not initialized")
        val raw = nativeFormatAndGenerate(
            handle = h,
            roles = roles,
            contents = contents,
            enableThinking = enableThinking,
            maxTokens = maxTokens,
            temperature = temperature,
            topK = topK,
            topP = topP,
            repeatPenalty = repeatPenalty,
            callback = callback,
        )
        return runCatching {
            val obj = JSONObject(raw)
            LlamaGenerationStats(
                ok = obj.optBoolean("ok", false),
                cancelled = obj.optBoolean("cancelled", false),
                error = obj.optString("error").takeIf { it.isNotEmpty() },
                promptTokens = obj.optInt("promptTokens", 0),
                cachedTokens = obj.optInt("cachedTokens", 0),
                generatedTokens = obj.optInt("generatedTokens", 0),
                prefillMs = obj.optLong("prefillMs", 0L),
                decodeMs = obj.optLong("decodeMs", 0L),
                supportsThinking = obj.optBoolean("supportsThinking", false),
            )
        }.getOrElse {
            LlamaGenerationStats(ok = false, error = "Invalid native response: $raw")
        }
    }

    fun chatWithTools(
        messagesJson: String,
        toolsJson: String,
        enableThinking: Boolean,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        callback: LlamaChatStreamCallback,
    ): LlamaChatTurnResult {
        val h = handle
        if (h == 0L) return LlamaChatTurnResult(ok = false, error = "Engine not initialized")
        val raw = nativeChatWithTools(
            handle = h,
            messagesJson = messagesJson,
            toolsJson = toolsJson,
            enableThinking = enableThinking,
            maxTokens = maxTokens,
            temperature = temperature,
            topK = topK,
            topP = topP,
            repeatPenalty = repeatPenalty,
            callback = callback,
        )
        return parseChatTurnResult(raw)
    }

    internal fun parseChatTurnResult(raw: String): LlamaChatTurnResult = runCatching {
        val obj = JSONObject(raw)
        val callsArr = obj.optJSONArray("toolCalls")
        val calls = buildList {
            if (callsArr != null) {
                for (i in 0 until callsArr.length()) {
                    val item = callsArr.optJSONObject(i) ?: continue
                    val name = item.optString("name", "")
                    if (name.isBlank()) continue
                    add(
                        LlamaToolCall(
                            id = item.optString("id", "call_$i").ifBlank { "call_$i" },
                            name = name,
                            argumentsJson = item.optString("arguments", "{}"),
                        ),
                    )
                }
            }
        }
        LlamaChatTurnResult(
            ok = obj.optBoolean("ok", false),
            cancelled = obj.optBoolean("cancelled", false),
            error = obj.optString("error").takeIf { it.isNotEmpty() },
            promptTokens = obj.optInt("promptTokens", 0),
            cachedTokens = obj.optInt("cachedTokens", 0),
            generatedTokens = obj.optInt("generatedTokens", 0),
            prefillMs = obj.optLong("prefillMs", 0L),
            decodeMs = obj.optLong("decodeMs", 0L),
            content = obj.optString("content", ""),
            reasoning = obj.optString("reasoning", ""),
            toolCalls = calls,
        )
    }.getOrElse {
        LlamaChatTurnResult(ok = false, error = "Invalid native tool response: $raw")
    }

    fun cancelGeneration() {
        val h = handle
        if (h != 0L) {
            nativeCancel(h)
        }
    }

    fun resetContext() {
        val h = handle
        if (h != 0L) {
            nativeResetContext(h)
        }
    }

    @Synchronized
    fun close() {
        val h = handle
        handle = 0L
        loadedModelPath = null
        if (h != 0L) {
            try {
                nativeUnload(h)
            } catch (e: Exception) {
                Timber.w(e, "LlamaCppEngine: error during nativeUnload")
            }
        }
    }

    private external fun nativeInitBackend(nativeLibDir: String)
    private external fun nativeLoadModel(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        nThreadsBatch: Int,
        kvQ8: Boolean,
    ): Long

    private external fun nativeGetCapabilitiesJson(handle: Long): String
    private external fun nativeFormatAndGenerate(
        handle: Long,
        roles: Array<String>,
        contents: Array<String>,
        enableThinking: Boolean,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        callback: LlamaTokenCallback,
    ): String

    private external fun nativeChatWithTools(
        handle: Long,
        messagesJson: String,
        toolsJson: String,
        enableThinking: Boolean,
        maxTokens: Int,
        temperature: Float,
        topK: Int,
        topP: Float,
        repeatPenalty: Float,
        callback: LlamaChatStreamCallback,
    ): String

    private external fun nativeCancel(handle: Long)
    private external fun nativeResetContext(handle: Long)
    private external fun nativeUnload(handle: Long)
}
