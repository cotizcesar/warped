package com.warped.data.local.inference

import com.warped.data.agentic.LocalToolLoop
import com.warped.data.agentic.ToolAvailability
import com.warped.data.agentic.ToolCapabilityResolver
import com.warped.data.agentic.ToolRegistry
import com.warped.data.agentic.UnifiedToolExecutor
import com.warped.data.agentic.parseToolArgs
import com.warped.data.grounding.GroundingPrecedence
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.apiserver.OpenAiProtocol
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.domain.model.ActiveModelSelection
import com.warped.data.remote.dto.OpenAiCompletedToolCall
import com.warped.data.remote.dto.OpenAiFunctionCall
import com.warped.data.remote.dto.OpenAiMessage
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.Role
import com.warped.domain.model.StreamToken
import com.warped.domain.model.TurnStats
import com.warped.domain.rag.RetrieveContextUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Streaming chat provider backed by [LlamaCppEngine] (native llama.cpp for `.gguf` models).
 *
 * Supports BOTH:
 * - Plain streaming turns for non-tool-capable `.gguf` models (zero tool schemas or hints).
 * - Native model-driven agentic tool loops via `common_chat_session` (`chatWithTools`)
 *   ONLY for `.gguf` models verified as tool-capable by [ToolCapabilityResolver].
 *
 * Emits the exact same [StreamToken] contract as [LiteRTLmProvider] so ChatViewModel,
 * Live Voice (Hands-Free), BenchmarkWorker, and the local API server work identically
 * across both `.litertlm` and `.gguf` models.
 */
@Singleton
class LlamaCppProvider private constructor(
    private val engineManager: EngineManager,
    private val inputSanitizer: InputSanitizer,
    private val unifiedToolExecutor: UnifiedToolExecutor?,
    private val allowlist: ModelAllowlistRepository?,
    private val advancedPreferences: AdvancedPreferences?,
    private val webPageFetcher: WebPageFetcher?,
    private val retrieveContextUseCase: RetrieveContextUseCase?,
    private val activeModelSelection: ActiveModelSelection?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
    @Inject
    constructor(
        engineManager: EngineManager,
        inputSanitizer: InputSanitizer,
        unifiedToolExecutor: UnifiedToolExecutor,
        allowlist: ModelAllowlistRepository,
        advancedPreferences: AdvancedPreferences,
        webPageFetcher: WebPageFetcher,
        retrieveContextUseCase: RetrieveContextUseCase,
        activeModelSelection: ActiveModelSelection,
    ) : this(
        engineManager = engineManager,
        inputSanitizer = inputSanitizer,
        unifiedToolExecutor = unifiedToolExecutor,
        allowlist = allowlist,
        advancedPreferences = advancedPreferences,
        webPageFetcher = webPageFetcher,
        retrieveContextUseCase = retrieveContextUseCase,
        activeModelSelection = activeModelSelection,
        marker = Unit,
    )

    /** Secondary constructor for unit tests exercising plain chat without tool dependencies. */
    internal constructor(
        engineManager: EngineManager,
        inputSanitizer: InputSanitizer,
    ) : this(
        engineManager = engineManager,
        inputSanitizer = inputSanitizer,
        unifiedToolExecutor = null,
        allowlist = null,
        advancedPreferences = null,
        webPageFetcher = null,
        retrieveContextUseCase = null,
        activeModelSelection = null,
        marker = Unit,
    )

    /** Secondary constructor for unit tests exercising the tool loop with mocked dependencies. */
    internal constructor(
        engineManager: EngineManager,
        inputSanitizer: InputSanitizer,
        unifiedToolExecutor: UnifiedToolExecutor,
        allowlist: ModelAllowlistRepository,
        advancedPreferences: AdvancedPreferences,
        webPageFetcher: WebPageFetcher,
    ) : this(
        engineManager = engineManager,
        inputSanitizer = inputSanitizer,
        unifiedToolExecutor = unifiedToolExecutor,
        allowlist = allowlist,
        advancedPreferences = advancedPreferences,
        webPageFetcher = webPageFetcher,
        retrieveContextUseCase = null,
        activeModelSelection = null,
        marker = Unit,
    )

    companion object {
        private val wireJson = Json { encodeDefaults = false }
    }

    @Volatile
    private var lastHistoryKey: String? = null

    fun cancelActiveGeneration() {
        try {
            engineManager.getLlamaCppEngine()?.cancelGeneration()
        } catch (e: Exception) {
            Timber.w(e, "LlamaCppProvider: cancelGeneration failed")
        }
    }

    fun resetConversation() {
        lastHistoryKey = null
        try {
            engineManager.getLlamaCppEngine()?.resetContext()
        } catch (e: Exception) {
            Timber.w(e, "LlamaCppProvider: resetContext failed")
        }
    }

    fun chat(request: ChatRequest): Flow<StreamToken> = channelFlow {
        val isApiTurn = OpenAiProtocol.isApiHistoryKey(request.historyKey)
        val job = launch(Dispatchers.Default) {
            engineManager.beginGeneration()
            try {
                if (!isApiTurn && engineManager.isApiGenerationActive()) {
                    send(StreamToken.Error("Local API server is currently using the model. Try again in a moment."))
                    return@launch
                }

                var engine = engineManager.getLlamaCppEngine()
                if (engine == null || !engine.isInitialized()) {
                    val selectedPath = activeModelSelection?.localSelection?.value?.modelId
                        ?: activeModelSelection?.activeModel?.value?.modelId
                    if (selectedPath != null && selectedPath.endsWith(".gguf", ignoreCase = true)) {
                        try {
                            engineManager.switchToLiteRT(selectedPath)
                            engine = engineManager.getLlamaCppEngine()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            send(StreamToken.Error("Failed to load GGUF model: ${e.message ?: "unknown error"}"))
                            return@launch
                        }
                    }
                }
                if (engine == null || !engine.isInitialized()) {
                    send(StreamToken.Error("GGUF engine not initialized"))
                    return@launch
                }

                if (request.historyKey != null && request.historyKey != lastHistoryKey) {
                    engine.resetContext()
                    lastHistoryKey = request.historyKey
                }

                val modelPath = runCatching { engineManager.getActiveEngine()?.modelPath }.getOrNull()
                    ?: engine.getModelPath()
                val caps = runCatching { engine.getCapabilities() }.getOrNull()
                val toolCapable = unifiedToolExecutor != null && allowlist != null && runCatching {
                    ToolCapabilityResolver.localModelSupportsTools(
                        modelPath = modelPath,
                        allowlist = allowlist,
                        llamaCapabilities = caps,
                    )
                }.getOrDefault(false)

                if (toolCapable) {
                    val effectiveCtx = caps?.nCtx?.takeIf { it > 0 } ?: request.parameters.contextSize
                    val availability = computeToolAvailability(request, effectiveCtx)
                    if (availability.hasAnyTool) {
                        Timber.d(
                            "LlamaCppProvider: native tool loop armed (model=%s, tools=%s)",
                            modelPath?.substringAfterLast('/'),
                            ToolRegistry.activeSpecs(availability).joinToString(",") { it.name },
                        )
                        runToolLoop(engine, request, availability)
                        return@launch
                    }
                }
                runPlainTurn(engine, request)
            } catch (e: CancellationException) {
                engineManager.getLlamaCppEngine()?.cancelGeneration()
                throw e
            } catch (e: Exception) {
                Timber.e(e, "LlamaCppProvider: generation failed")
                send(StreamToken.Error("Chat error: ${e.message ?: "Unknown error"}"))
            } finally {
                engineManager.endGeneration()
                close()
            }
        }

        awaitClose {
            engineManager.getLlamaCppEngine()?.cancelGeneration()
            job.cancel()
        }
    }.flowOn(Dispatchers.Default)

    private suspend fun computeToolAvailability(request: ChatRequest, effectiveCtx: Int): ToolAvailability {
        val globalWeb = runCatching { advancedPreferences?.webGroundingEnabled?.first() == true }.getOrDefault(false)
        val online = runCatching { webPageFetcher?.hasValidatedInternet() == true }.getOrDefault(false)
        val webEnabled = GroundingPrecedence.shouldGround(request.webOverride, globalWeb) && online
        val libraryEnabled = runCatching { retrieveContextUseCase?.enabled?.first() == true }.getOrDefault(false)
        val fullToolsetFits = effectiveCtx >= 4096
        val imageGenOn = fullToolsetFits && runCatching { unifiedToolExecutor?.isImageGenInstalled() == true }.getOrDefault(false)
        val voiceGenOn = fullToolsetFits && runCatching { unifiedToolExecutor?.isVoiceGenInstalled() == true }.getOrDefault(false)
        val musicGenOn = fullToolsetFits && runCatching { unifiedToolExecutor?.isMusicGenInstalled() == true }.getOrDefault(false)
        val clipboardOn = fullToolsetFits && runCatching { unifiedToolExecutor?.isClipboardEnabled() == true }.getOrDefault(false)
        val mcpTools = if (online && fullToolsetFits) {
            runCatching { unifiedToolExecutor?.getEnabledMcpTools().orEmpty() }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        return ToolAvailability(
            webToolsEnabled = webEnabled,
            hasAttachedDocument = !request.documentBlock.isNullOrBlank(),
            libraryEnabled = libraryEnabled,
            offlineToolsEnabled = true,
            extendedOfflineToolsEnabled = fullToolsetFits,
            androidActionsEnabled = fullToolsetFits,
            imageGenAvailable = imageGenOn,
            voiceGenAvailable = voiceGenOn,
            musicGenAvailable = musicGenOn,
            clipboardEnabled = clipboardOn,
            mcpTools = mcpTools,
        )
    }

    private suspend fun ProducerScope<StreamToken>.runPlainTurn(
        engine: LlamaCppEngine,
        request: ChatRequest,
    ) {
        val (roles, contents) = buildRoleContentArrays(request)
        val params = request.parameters
        val enableThinking = params.reasoningEnabled
        val maxTokens = params.maxTokens.coerceIn(64, 4096)
        val turnStats = TurnStats()

        val splitter = GgufThinkSplitter(emitThinking = enableThinking)
        val stats = engine.generate(
            roles = roles,
            contents = contents,
            enableThinking = enableThinking,
            maxTokens = maxTokens,
            temperature = params.temperature,
            topK = params.topK,
            topP = params.topP,
            repeatPenalty = params.repeatPenalty,
            callback = LlamaTokenCallback { piece ->
                if (piece.isEmpty()) return@LlamaTokenCallback
                val (thoughtDelta, textDelta) = splitter.feed(piece)
                if (thoughtDelta.isNotEmpty() && enableThinking) {
                    trySend(StreamToken.Thinking(thoughtDelta))
                }
                if (textDelta.isNotEmpty()) {
                    turnStats.onDelta(textDelta)
                    trySend(StreamToken.Delta(textDelta))
                }
            },
        )

        val (tailThought, tailText) = splitter.flush()
        if (tailThought.isNotEmpty() && enableThinking) {
            trySend(StreamToken.Thinking(tailThought))
        }
        if (tailText.isNotEmpty()) {
            turnStats.onDelta(tailText)
            trySend(StreamToken.Delta(tailText))
        }

        if (!stats.ok) {
            send(StreamToken.Error(stats.error ?: "GGUF inference failed"))
        } else {
            val finalReasoning = if (enableThinking) {
                splitter.accumulatedThought().takeIf { it.isNotBlank() }
            } else {
                null
            }
            send(StreamToken.Done(stats = turnStats.format(), reasoning = finalReasoning))
        }
    }

    internal suspend fun ProducerScope<StreamToken>.runToolLoop(
        engine: LlamaCppEngine,
        request: ChatRequest,
        availability: ToolAvailability,
    ) {
        val params = request.parameters
        val enableThinking = params.reasoningEnabled
        val maxTokens = params.maxTokens.coerceIn(64, 4096)
        val turnStats = TurnStats()
        val thoughtAcc = StringBuilder()

        val roundMessages = buildInitialOpenAiMessages(request, availability).toMutableList()
        var toolsJson = ToolRegistry.openAiToolsJson(availability)
        var callsUsed = 0
        var capFed = false

        while (true) {
            coroutineContext.ensureActive()
            val messagesJson = wireJson.encodeToString(
                ListSerializer(OpenAiMessage.serializer()),
                roundMessages,
            )

            var roundContentChars = 0
            val result = engine.chatWithTools(
                messagesJson = messagesJson,
                toolsJson = toolsJson,
                enableThinking = enableThinking,
                maxTokens = maxTokens,
                temperature = params.temperature,
                topK = params.topK,
                topP = params.topP,
                repeatPenalty = params.repeatPenalty,
                callback = object : LlamaChatStreamCallback {
                    override fun onContent(delta: String) {
                        val clean = if (!enableThinking && delta.contains("</think>", ignoreCase = true)) {
                            delta.replace("</think>", "", ignoreCase = true)
                        } else {
                            delta
                        }
                        if (clean.isEmpty()) return
                        roundContentChars += clean.length
                        turnStats.onDelta(clean)
                        trySend(StreamToken.Delta(clean))
                    }

                    override fun onReasoning(delta: String) {
                        if (delta.isEmpty()) return
                        thoughtAcc.append(delta)
                        if (enableThinking) {
                            trySend(StreamToken.Thinking(delta))
                        }
                    }
                },
            )

            if (!result.ok) {
                send(StreamToken.Error(result.error ?: "GGUF tool inference failed"))
                return
            }
            if (result.cancelled) {
                return
            }

            if (result.toolCalls.isEmpty()) {
                // Safety net: if native parser buffered text until finish without streaming
                if (roundContentChars == 0 && result.content.isNotBlank()) {
                    turnStats.onDelta(result.content)
                    send(StreamToken.Delta(result.content))
                } else if (turnStats.tokens == 0 && thoughtAcc.isNotBlank()) {
                    val fallback = thoughtAcc.toString().trim()
                    turnStats.onDelta(fallback)
                    send(StreamToken.Delta(fallback))
                }
                val finalReasoning = if (enableThinking) {
                    thoughtAcc.toString().trim().ifEmpty { result.reasoning.trim() }.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                send(StreamToken.Done(stats = turnStats.format(), reasoning = finalReasoning))
                return
            }

            if (capFed) {
                Timber.w("LlamaCppProvider: model requested tools after cap — finishing with gathered context")
                val finalReasoning = if (enableThinking) {
                    thoughtAcc.toString().trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                send(StreamToken.Done(stats = turnStats.format(), reasoning = finalReasoning))
                return
            }

            val assistantEcho = mutableListOf<OpenAiCompletedToolCall>()
            val toolResults = mutableListOf<OpenAiMessage>()
            val execCtx = UnifiedToolExecutor.ExecutionContext(
                contextSize = params.contextSize,
                maxOutputTokens = maxTokens,
                documentBlock = request.documentBlock,
                webToolsAllowed = availability.webToolsEnabled,
                libraryAllowed = availability.libraryEnabled,
                clipboardAllowed = availability.clipboardEnabled,
                logTag = "LlamaCpp",
                onBeforeImageGeneration = {
                    lastHistoryKey = null
                },
            )

            for (call in result.toolCalls) {
                coroutineContext.ensureActive()
                val toolResultText: String
                if (LocalToolLoop.isCapReached(callsUsed)) {
                    toolResultText = LocalToolLoop.CAP_REACHED_STRING
                    capFed = true
                } else {
                    callsUsed++
                    val argsMap = parseToolArgs(call.argumentsJson)
                    val shortCircuit = if (argsMap == null) {
                        LocalToolLoop.toolFailureMessage(call.argumentsJson)
                    } else {
                        LocalToolLoop.validateArgs(call.name, argsMap)
                    }
                    toolResultText = if (shortCircuit != null) {
                        shortCircuit
                    } else {
                        val canonical = LocalToolLoop.mapToolCallName(call.name) ?: call.name
                        val display = LocalToolLoop.statusDisplay(canonical, argsMap!!) ?: canonical
                        send(StreamToken.ToolStatus(display))
                        try {
                            val outcome = unifiedToolExecutor?.execute(canonical, argsMap, execCtx)
                                ?: LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage("Tool executor unavailable"), failed = true)
                            val record = com.warped.domain.model.ToolCallRecord(
                                toolName = canonical,
                                displayTitle = display,
                                argumentsSummary = LocalToolLoop.formatArgsSummary(argsMap),
                                resultSummary = UnifiedToolExecutor.summarizeForTranscript(outcome.text),
                                failed = outcome.failed,
                                generatedImageDataUrl = outcome.generatedImageDataUrl,
                                generatedAudioPath = outcome.generatedAudioPath,
                                generatedAudioDurationMs = outcome.generatedAudioDurationMs,
                            )
                            send(
                                StreamToken.ToolCompleted(
                                    toolId = "llama:${call.name}#$callsUsed",
                                    summary = UnifiedToolExecutor.summarizeForTranscript(outcome.text),
                                    errorReason = if (outcome.failed) {
                                        LocalToolLoop.failureNote(canonical)
                                    } else {
                                        null
                                    },
                                    sources = outcome.sources,
                                    images = outcome.images,
                                    record = record,
                                ),
                            )
                            val isCreativeMediaCall = canonical == LocalToolLoop.TOOL_GENERATE_IMAGE ||
                                canonical == LocalToolLoop.TOOL_GENERATE_VOICE ||
                                canonical == LocalToolLoop.TOOL_GENERATE_MUSIC
                            if (outcome.generatedImageDataUrl != null ||
                                outcome.generatedAudioPath != null ||
                                (isCreativeMediaCall && !engine.isInitialized())
                            ) {
                                send(StreamToken.Delta(outcome.text))
                                val finalReasoning = if (enableThinking) {
                                    thoughtAcc.toString().trim().takeIf { it.isNotEmpty() }
                                } else null
                                send(StreamToken.Done(stats = turnStats.format(), reasoning = finalReasoning))
                                return
                            }
                            outcome.text
                        } finally {
                            send(StreamToken.ToolStatus(null))
                        }
                    }
                }
                assistantEcho += OpenAiCompletedToolCall(
                    id = call.id,
                    function = OpenAiFunctionCall(
                        name = call.name,
                        arguments = call.argumentsJson,
                    ),
                )
                toolResults += OpenAiMessage(
                    role = "tool",
                    content = toolResultText,
                    toolCallId = call.id,
                )
            }

            if (capFed) toolsJson = ""
            roundMessages += OpenAiMessage(
                role = "assistant",
                content = result.content,
                toolCalls = assistantEcho,
            )
            roundMessages += toolResults
        }
    }

    internal fun buildInitialOpenAiMessages(
        request: ChatRequest,
        availability: ToolAvailability,
    ): List<OpenAiMessage> {
        val userSystemParts = mutableListOf<String>()
        val conversationMsgs = mutableListOf<OpenAiMessage>()

        for (msg in request.messages) {
            val cleaned = inputSanitizer.sanitize(msg.content).trim()
            if (cleaned.isEmpty()) continue
            when (msg.role) {
                Role.SYSTEM -> userSystemParts += cleaned
                Role.USER -> mergeOrAdd(conversationMsgs, "user", cleaned)
                Role.ASSISTANT -> mergeOrAdd(conversationMsgs, "assistant", cleaned)
                Role.TOOL -> mergeOrAdd(conversationMsgs, "user", cleaned)
            }
        }

        val hint = ToolRegistry.buildSystemHint(availability)
        val systemContent = buildString {
            append(LiteRTLmProvider.IDENTITY_LINE)
            if (hint.isNotEmpty()) {
                append(' ')
                append(hint)
            }
            val customSys = userSystemParts.joinToString("\n").trim()
            if (customSys.isNotEmpty()) {
                append("\nThe user set these instructions for this chat. They take priority over any guidance above and must always be followed: ")
                append(customSys)
            }
        }

        return listOf(OpenAiMessage(role = "system", content = systemContent)) + conversationMsgs
    }

    private fun mergeOrAdd(list: MutableList<OpenAiMessage>, role: String, content: String) {
        if (list.isNotEmpty() && list.last().role == role && list.last().toolCalls == null) {
            val prev = list.removeAt(list.lastIndex)
            list += prev.copy(content = "${prev.content.orEmpty()}\n\n$content")
        } else {
            list += OpenAiMessage(role = role, content = content)
        }
    }

    internal fun buildRoleContentArrays(request: ChatRequest): Pair<Array<String>, Array<String>> {
        val roles = mutableListOf<String>()
        val contents = mutableListOf<String>()

        for (msg in request.messages) {
            val cleaned = inputSanitizer.sanitize(msg.content).trim()
            if (cleaned.isEmpty()) continue
            val role = when (msg.role) {
                Role.SYSTEM -> "system"
                Role.USER -> "user"
                Role.ASSISTANT -> "assistant"
                Role.TOOL -> "tool"
            }
            if (roles.isNotEmpty() && roles.last() == role) {
                contents[contents.lastIndex] = contents.last() + "\n\n" + cleaned
            } else {
                roles += role
                contents += cleaned
            }
        }

        return roles.toTypedArray() to contents.toTypedArray()
    }
}

/**
 * Streaming splitter for `<think>...</think>` and Gemma 4 `<|thought|>...<|/thought|>`
 * reasoning blocks emitted in-band by GGUF chat templates.
 */
internal class GgufThinkSplitter(private val emitThinking: Boolean) {
    private val openTags = listOf("<think>", "<|thought|>", "<|channel>thought\n")
    private val closeTags = listOf("</think>", "<|/thought|>", "<channel|>")
    private val maxTagLen = (openTags + closeTags).maxOf { it.length }

    private var inThink = false
    private val pending = StringBuilder()
    private val thoughtAcc = StringBuilder()

    fun feed(chunk: String): Pair<String, String> {
        pending.append(chunk)
        val outThought = StringBuilder()
        val outText = StringBuilder()

        while (true) {
            val buf = pending.toString()
            if (!inThink) {
                val match = findEarliest(buf, openTags)
                if (match != null) {
                    if (match.first > 0) outText.append(buf, 0, match.first)
                    pending.delete(0, match.first + match.second.length)
                    inThink = true
                    continue
                }
                val safe = (buf.length - (maxTagLen - 1)).coerceAtLeast(0)
                if (safe > 0) {
                    outText.append(buf, 0, safe)
                    pending.delete(0, safe)
                }
                break
            } else {
                val match = findEarliest(buf, closeTags)
                if (match != null) {
                    val thoughtPart = buf.substring(0, match.first)
                    if (thoughtPart.isNotEmpty()) {
                        thoughtAcc.append(thoughtPart)
                        if (emitThinking) outThought.append(thoughtPart)
                    }
                    pending.delete(0, match.first + match.second.length)
                    inThink = false
                    continue
                }
                val safe = (buf.length - (maxTagLen - 1)).coerceAtLeast(0)
                if (safe > 0) {
                    val thoughtPart = buf.substring(0, safe)
                    thoughtAcc.append(thoughtPart)
                    if (emitThinking) outThought.append(thoughtPart)
                    pending.delete(0, safe)
                }
                break
            }
        }
        return outThought.toString() to outText.toString()
    }

    fun flush(): Pair<String, String> {
        val rem = pending.toString()
        pending.clear()
        if (rem.isEmpty()) return "" to ""
        return if (inThink) {
            thoughtAcc.append(rem)
            (if (emitThinking) rem else "") to ""
        } else {
            "" to rem
        }
    }

    fun accumulatedThought(): String = thoughtAcc.toString().trim()

    private fun findEarliest(text: String, tags: List<String>): Pair<Int, String>? {
        var bestIdx = Int.MAX_VALUE
        var bestTag: String? = null
        for (tag in tags) {
            val idx = text.indexOf(tag, ignoreCase = true)
            if (idx in 0 until bestIdx) {
                bestIdx = idx
                bestTag = tag
            }
        }
        return bestTag?.let { bestIdx to it }
    }
}
