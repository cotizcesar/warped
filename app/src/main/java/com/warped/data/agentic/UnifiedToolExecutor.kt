package com.warped.data.agentic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import com.warped.data.grounding.DuckDuckGoSearchRepository
import com.warped.data.grounding.MultiUrlFetcher
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.imagegen.ImageGenerationEngine
import com.warped.data.local.musicgen.MusicGenerationEngine
import com.warped.data.local.voicegen.VoiceGenerationEngine
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.mcp.McpRepository
import com.warped.domain.rag.RetrieveContextUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single shared tool executor used by ALL 5 agentic drivers:
 * LiteRT-LM, llama.cpp (GGUF), OpenAI-compatible endpoints, and Anthropic.
 *
 * Guarantees uniform security & reliability across every backend:
 * - Exact allowlist + MCP namespace dispatch via [LocalToolLoop.mapToolCallName].
 * - Fail-closed argument validation via [LocalToolLoop.validateArgs] before any I/O.
 * - Inline user confirmation via [ToolConfirmationGate] for all [ToolRiskLevel.ACTION] tools.
 * - Internet check ONLY for online tools; offline tools execute 100% locally.
 * - Multi-provider web search (DDG / SearXNG / Brave) via [MultiProviderWebSearchClient].
 * - Never throws on tool errors; always rethrows [CancellationException].
 */
@Singleton
class UnifiedToolExecutor internal constructor(
    private val ddg: DuckDuckGoSearchRepository,
    private val multiUrlFetcher: MultiUrlFetcher,
    private val webPageFetcher: WebPageFetcher,
    private val retrieveContextUseCase: RetrieveContextUseCase?,
    private val multiSearch: MultiProviderWebSearchClient?,
    private val memoryRepository: UserMemoryRepository?,
    private val chatHistorySearch: ChatHistorySearchTool?,
    private val androidSystemTools: AndroidSystemTools?,
    private val weatherClient: OpenMeteoWeatherClient?,
    private val mcpRepository: McpRepository?,
    private val imageGenerationEngine: ImageGenerationEngine?,
    private val confirmationGate: ToolConfirmationGate?,
    private val advancedPreferences: AdvancedPreferences?,
    @Suppress("UNUSED_PARAMETER") marker: Unit = Unit,
    private val voiceGenerationEngine: VoiceGenerationEngine? = null,
    private val musicGenerationEngine: MusicGenerationEngine? = null,
) {
    @Inject
    constructor(
        ddg: DuckDuckGoSearchRepository,
        multiUrlFetcher: MultiUrlFetcher,
        webPageFetcher: WebPageFetcher,
        retrieveContextUseCase: RetrieveContextUseCase,
        multiSearch: MultiProviderWebSearchClient,
        memoryRepository: UserMemoryRepository,
        chatHistorySearch: ChatHistorySearchTool,
        androidSystemTools: AndroidSystemTools,
        weatherClient: OpenMeteoWeatherClient,
        mcpRepository: McpRepository,
        imageGenerationEngine: ImageGenerationEngine,
        voiceGenerationEngine: VoiceGenerationEngine,
        musicGenerationEngine: MusicGenerationEngine,
        confirmationGate: ToolConfirmationGate,
        advancedPreferences: AdvancedPreferences,
    ) : this(
        ddg = ddg,
        multiUrlFetcher = multiUrlFetcher,
        webPageFetcher = webPageFetcher,
        retrieveContextUseCase = retrieveContextUseCase,
        multiSearch = multiSearch,
        memoryRepository = memoryRepository,
        chatHistorySearch = chatHistorySearch,
        androidSystemTools = androidSystemTools,
        weatherClient = weatherClient,
        mcpRepository = mcpRepository,
        imageGenerationEngine = imageGenerationEngine,
        voiceGenerationEngine = voiceGenerationEngine,
        musicGenerationEngine = musicGenerationEngine,
        confirmationGate = confirmationGate,
        advancedPreferences = advancedPreferences,
        marker = Unit,
    )

    internal constructor(
        ddg: DuckDuckGoSearchRepository,
        multiUrlFetcher: MultiUrlFetcher,
        webPageFetcher: WebPageFetcher,
        retrieveContextUseCase: RetrieveContextUseCase? = null,
    ) : this(
        ddg = ddg,
        multiUrlFetcher = multiUrlFetcher,
        webPageFetcher = webPageFetcher,
        retrieveContextUseCase = retrieveContextUseCase,
        multiSearch = null,
        memoryRepository = null,
        chatHistorySearch = null,
        androidSystemTools = null,
        weatherClient = null,
        mcpRepository = null,
        imageGenerationEngine = null,
        confirmationGate = null,
        advancedPreferences = null,
        marker = Unit,
    )

    /** Per-turn execution context supplied by each driver. */
    data class ExecutionContext(
        val contextSize: Int,
        val maxOutputTokens: Int = 1024,
        val documentBlock: String? = null,
        val webToolsAllowed: Boolean = true,
        val libraryAllowed: Boolean = false,
        val clipboardAllowed: Boolean = false,
        val logTag: String = "ToolExecutor",
        /** Optional callback invoked right before SD-Turbo unloads the local LLM. */
        val onBeforeImageGeneration: (() -> Unit)? = null,
    )

    suspend fun getEnabledMcpTools() = runCatching {
        mcpRepository?.getEnabledTools().orEmpty()
    }.getOrDefault(emptyList())

    fun isImageGenInstalled(): Boolean = runCatching {
        imageGenerationEngine?.isInstalled() == true
    }.getOrDefault(false)

    suspend fun isClipboardEnabled(): Boolean = runCatching {
        advancedPreferences?.clipboardToolsEnabled?.first() == true
    }.getOrDefault(false)

    suspend fun execute(
        toolName: String,
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        LocalToolLoop.validateArgs(toolName, args)?.let {
            return LocalToolLoop.ToolCallOutcome(it)
        }
        val canonical = LocalToolLoop.mapToolCallName(toolName)
            ?: return LocalToolLoop.ToolCallOutcome(LocalToolLoop.unknownToolMessage(toolName))

        // Enforce inline user confirmation for all ACTION tools when configured.
        if (LocalToolLoop.riskLevelFor(canonical) == ToolRiskLevel.ACTION) {
            val requireConfirm = runCatching {
                advancedPreferences?.requireToolConfirmation?.first() ?: true
            }.getOrDefault(true)
            val gate = confirmationGate
            if (requireConfirm && gate != null) {
                val displayTitle = LocalToolLoop.statusDisplay(canonical, args) ?: canonical
                val argsSummary = LocalToolLoop.formatArgsSummary(args)
                val approved = gate.requestApproval(canonical, displayTitle, argsSummary)
                if (!approved) {
                    return LocalToolLoop.ToolCallOutcome(LocalToolLoop.USER_DECLINED_STRING)
                }
            }
        }

        return try {
            when (canonical) {
                LocalToolLoop.TOOL_WEB_SEARCH -> executeWebSearch(args, ctx)
                LocalToolLoop.TOOL_WEB_FETCH -> executeWebFetch(args, ctx)
                LocalToolLoop.TOOL_GET_WEATHER -> executeWeather(args, ctx)
                LocalToolLoop.TOOL_READ_TEXT -> executeReadText(ctx)
                LocalToolLoop.TOOL_SEARCH_LIBRARY -> executeSearchLibrary(args, ctx)
                LocalToolLoop.TOOL_CALCULATE -> executeCalculate(args)
                LocalToolLoop.TOOL_GET_DATETIME -> executeGetDateTime(args)
                LocalToolLoop.TOOL_CONVERT_UNITS -> executeConvertUnits(args)
                LocalToolLoop.TOOL_MEMORY_SAVE -> executeMemorySave(args, ctx)
                LocalToolLoop.TOOL_MEMORY_SEARCH -> executeMemorySearch(args, ctx)
                LocalToolLoop.TOOL_GENERATE_IMAGE -> executeGenerateImage(args, ctx)
                LocalToolLoop.TOOL_GENERATE_VOICE -> executeGenerateVoice(args, ctx)
                LocalToolLoop.TOOL_GENERATE_MUSIC -> executeGenerateMusic(args, ctx)
                LocalToolLoop.TOOL_SEARCH_HISTORY -> executeSearchHistory(args, ctx)
                LocalToolLoop.TOOL_FORMAT_VALIDATE -> executeFormatValidate(args)
                LocalToolLoop.TOOL_DEVICE_STATUS -> executeDeviceStatus(args)
                LocalToolLoop.TOOL_SET_ALARM_TIMER -> executeAlarmTimer(args)
                LocalToolLoop.TOOL_CREATE_CALENDAR -> executeCalendar(args)
                LocalToolLoop.TOOL_OPEN_MAPS -> executeOpenMaps(args)
                LocalToolLoop.TOOL_DRAFT_EMAIL -> executeDraftEmail(args)
                LocalToolLoop.TOOL_READ_CLIPBOARD -> executeReadClipboard(ctx)
                LocalToolLoop.TOOL_COPY_CLIPBOARD -> executeCopyClipboard(args, ctx)
                else -> if (McpRepository.isMcpToolName(canonical)) {
                    executeMcpTool(canonical, args, ctx)
                } else {
                    LocalToolLoop.ToolCallOutcome(LocalToolLoop.unknownToolMessage(toolName))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "${ctx.logTag}: tool '$canonical' threw unexpected error")
            LocalToolLoop.ToolCallOutcome(
                LocalToolLoop.toolFailureMessage(e.message.orEmpty()),
                failed = true,
            )
        }
    }

    private fun hasValidatedInternet(): Boolean = try {
        webPageFetcher.hasValidatedInternet()
    } catch (_: Exception) {
        false
    }

    private suspend fun executeWebSearch(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        if (!ctx.webToolsAllowed || !hasValidatedInternet()) {
            return LocalToolLoop.ToolCallOutcome(LocalToolLoop.OFFLINE_STRING)
        }
        val query = (args["query"] as? String).orEmpty()
        return withContext(Dispatchers.IO) {
            try {
                if (multiSearch != null) {
                    multiSearch.search(query, ctx.contextSize)
                } else {
                    val outcome = ddg.search(
                        query = query,
                        maxResults = DuckDuckGoSearchRepository.DEFAULT_MAX_RESULTS,
                        contextSize = ctx.contextSize,
                        includeImages = true,
                    )
                    LocalToolLoop.ToolCallOutcome(
                        text = LocalToolLoop.mapSearchOutcome(outcome),
                        sources = LocalToolLoop.searchSources(outcome),
                        images = LocalToolLoop.searchImages(outcome),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: web_search failed")
                LocalToolLoop.ToolCallOutcome(
                    LocalToolLoop.toolFailureMessage(e.message.orEmpty()),
                    failed = true,
                )
            }
        }
    }

    private suspend fun executeWebFetch(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        if (!ctx.webToolsAllowed || !hasValidatedInternet()) {
            return LocalToolLoop.ToolCallOutcome(LocalToolLoop.OFFLINE_STRING)
        }
        val url = ((args["url"] as? String).orEmpty()).trim()
        return withContext(Dispatchers.IO) {
            try {
                val result = multiUrlFetcher.fetchAll(
                    urls = listOf(url),
                    contextSize = ctx.contextSize,
                    onProgress = null,
                )
                LocalToolLoop.ToolCallOutcome(
                    text = LocalToolLoop.mapFetchResult(result),
                    sources = LocalToolLoop.fetchSources(result),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: web_fetch failed")
                LocalToolLoop.ToolCallOutcome(
                    LocalToolLoop.toolFailureMessage(e.message.orEmpty()),
                    failed = true,
                )
            }
        }
    }

    private suspend fun executeWeather(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        if (!ctx.webToolsAllowed || !hasValidatedInternet()) {
            return LocalToolLoop.ToolCallOutcome(LocalToolLoop.OFFLINE_STRING)
        }
        val client = weatherClient
            ?: return LocalToolLoop.ToolCallOutcome("Weather service unavailable.", failed = true)
        val location = (args["location"] as? String).orEmpty()
        return try {
            LocalToolLoop.ToolCallOutcome(client.fetchWeather(location))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "${ctx.logTag}: get_weather failed")
            LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
        }
    }

    private fun executeReadText(ctx: ExecutionContext): LocalToolLoop.ToolCallOutcome {
        val block = ctx.documentBlock
        return if (block.isNullOrBlank()) {
            LocalToolLoop.ToolCallOutcome(LocalToolLoop.DOCUMENT_READ_FAILED_STRING)
        } else {
            LocalToolLoop.ToolCallOutcome(LocalToolLoop.mapDocumentResult(block))
        }
    }

    private suspend fun executeSearchLibrary(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val retriever = retrieveContextUseCase
        if (!ctx.libraryAllowed || retriever == null) {
            return LocalToolLoop.ToolCallOutcome(LocalToolLoop.LIBRARY_EMPTY_STRING)
        }
        val query = (args["query"] as? String)?.trim().orEmpty()
        if (query.isEmpty()) {
            return LocalToolLoop.ToolCallOutcome(LocalToolLoop.LIBRARY_EMPTY_STRING)
        }
        return withContext(Dispatchers.IO) {
            try {
                val result = retriever.retrieve(query, ctx.contextSize, ctx.maxOutputTokens)
                if (result == null) {
                    LocalToolLoop.ToolCallOutcome(LocalToolLoop.LIBRARY_EMPTY_STRING)
                } else {
                    LocalToolLoop.ToolCallOutcome(
                        text = result.block,
                        sources = result.sources,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: search_library failed")
                LocalToolLoop.ToolCallOutcome(
                    LocalToolLoop.toolFailureMessage(e.message.orEmpty()),
                    failed = true,
                )
            }
        }
    }

    private fun executeCalculate(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val expression = LocalToolLoop.asToolString(args["expression"])?.trim().orEmpty()
        return when (val eval = MathExpressionEvaluator.evaluate(expression)) {
            is MathExpressionEvaluator.EvalResult.Ok ->
                LocalToolLoop.ToolCallOutcome("$expression = ${eval.formatted}")
            is MathExpressionEvaluator.EvalResult.Error ->
                LocalToolLoop.ToolCallOutcome("Calculation error: ${eval.message}")
        }
    }

    private fun executeGetDateTime(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val requestedTz = LocalToolLoop.asToolString(args["timezone"])?.trim().orEmpty()
        val zone: ZoneId = if (requestedTz.isEmpty() || requestedTz.equals("local", ignoreCase = true)) {
            ZoneId.systemDefault()
        } else {
            runCatching { ZoneId.of(requestedTz) }.getOrElse {
                return LocalToolLoop.ToolCallOutcome(
                    "Unknown timezone '$requestedTz'. Use an IANA ID like 'UTC', 'America/New_York', or 'local'.",
                )
            }
        }
        val now = ZonedDateTime.now(zone)
        val formatted = now.format(DATETIME_FORMATTER)
        return LocalToolLoop.ToolCallOutcome("Current date and time: $formatted (${zone.id})")
    }

    private fun executeConvertUnits(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val v = LocalToolLoop.asToolString(args["value"]).orEmpty()
        val f = LocalToolLoop.asToolString(args["from_unit"]).orEmpty()
        val t = LocalToolLoop.asToolString(args["to_unit"]).orEmpty()
        return LocalToolLoop.ToolCallOutcome(UnitConverter.convert(v, f, t))
    }

    private suspend fun executeMemorySave(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val repo = memoryRepository ?: return LocalToolLoop.ToolCallOutcome("Memory store unavailable.")
        return withContext(Dispatchers.IO) {
            try {
                LocalToolLoop.ToolCallOutcome(
                    repo.save(
                        LocalToolLoop.asToolString(args["key"]).orEmpty(),
                        LocalToolLoop.asToolString(args["fact"]).orEmpty(),
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: memory_save failed")
                LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
            }
        }
    }

    private suspend fun executeMemorySearch(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val repo = memoryRepository ?: return LocalToolLoop.ToolCallOutcome("Memory store unavailable.")
        return withContext(Dispatchers.IO) {
            try {
                LocalToolLoop.ToolCallOutcome(repo.search(LocalToolLoop.asToolString(args["query"]).orEmpty()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: memory_search failed")
                LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
            }
        }
    }

    private suspend fun executeGenerateImage(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val engine = imageGenerationEngine
        if (engine == null || !engine.isInstalled()) {
            return LocalToolLoop.ToolCallOutcome("On-device image generator is not installed.")
        }
        val prompt = LocalToolLoop.asToolString(args["prompt"])?.trim().orEmpty()
        return withContext(Dispatchers.IO) {
            try {
                val quality = engine.preferredQuality()
                val file = engine.generate(
                    prompt = prompt,
                    seed = kotlin.random.Random.nextLong(1L, Int.MAX_VALUE.toLong()),
                    quality = quality,
                    onBeforeUnload = ctx.onBeforeImageGeneration,
                )
                val dataUrl = encodeCompressedImageDataUrl(file)
                LocalToolLoop.ToolCallOutcome(
                    text = "Image generated successfully and displayed to the user for prompt: \"$prompt\".",
                    generatedImageDataUrl = dataUrl,
                )
            } catch (e: CancellationException) {
                engine.cancel()
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: generate_image failed")
                LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
            }
        }
    }

    /** Re-encodes generated PNG as JPEG q90 (~60-100 KB) to avoid Room CursorWindow overflow. */
    private fun encodeCompressedImageDataUrl(file: java.io.File): String {
        val bmp = BitmapFactory.decodeFile(file.absolutePath)
        if (bmp != null) {
            try {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
                return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            } finally {
                bmp.recycle()
            }
        }
        return "data:image/png;base64," + Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    }

    fun isVoiceGenInstalled(): Boolean = voiceGenerationEngine?.isInstalled() == true
    fun isMusicGenInstalled(): Boolean = musicGenerationEngine?.isInstalled() == true

    private suspend fun executeGenerateVoice(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val engine = voiceGenerationEngine
        if (engine == null || !engine.isInstalled()) {
            return LocalToolLoop.ToolCallOutcome("On-device voice synthesizer is not installed.")
        }
        val text = LocalToolLoop.asToolString(args["text"])?.trim().orEmpty()
        val lang = LocalToolLoop.asToolString(args["language"])?.trim()?.takeIf { it.isNotEmpty() }
        val style = LocalToolLoop.asToolString(args["style"])?.trim()?.takeIf { it.isNotEmpty() }
        return withContext(Dispatchers.IO) {
            try {
                ctx.onBeforeImageGeneration?.invoke()
                val res = engine.synthesize(text = text, language = lang, voiceStyleId = style)
                LocalToolLoop.ToolCallOutcome(
                    text = "Voice audio clip generated successfully (${res.durationMs / 1000.0}s, ${res.bundle.displayName}) and attached to the chat.",
                    generatedAudioPath = res.file.absolutePath,
                    generatedAudioDurationMs = res.durationMs,
                )
            } catch (e: CancellationException) {
                engine.cancel()
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: generate_voice failed")
                LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
            }
        }
    }

    private suspend fun executeGenerateMusic(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val engine = musicGenerationEngine
        if (engine == null || !engine.isInstalled()) {
            return LocalToolLoop.ToolCallOutcome("On-device music generator is not installed.")
        }
        val prompt = LocalToolLoop.asToolString(args["prompt"])?.trim().orEmpty()
        val dur = LocalToolLoop.asToolString(args["duration_sec"])?.trim()?.toIntOrNull()
            ?: MusicGenerationEngine.DEFAULT_DURATION_SEC
        return withContext(Dispatchers.IO) {
            try {
                ctx.onBeforeImageGeneration?.invoke()
                val res = engine.generate(prompt = prompt, durationSec = dur)
                LocalToolLoop.ToolCallOutcome(
                    text = "Music clip generated successfully (${res.durationMs / 1000.0}s, ${res.bundle.displayName}) and attached to the chat.",
                    generatedAudioPath = res.file.absolutePath,
                    generatedAudioDurationMs = res.durationMs,
                )
            } catch (e: CancellationException) {
                engine.cancel()
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: generate_music failed")
                LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
            }
        }
    }

    private suspend fun executeSearchHistory(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val tool = chatHistorySearch ?: return LocalToolLoop.ToolCallOutcome("Chat history search unavailable.")
        return withContext(Dispatchers.IO) {
            try {
                LocalToolLoop.ToolCallOutcome(tool.search(LocalToolLoop.asToolString(args["query"]).orEmpty()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "${ctx.logTag}: search_chat_history failed")
                LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
            }
        }
    }

    private fun executeFormatValidate(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome =
        LocalToolLoop.ToolCallOutcome(
            DevFormatValidator.execute(
                LocalToolLoop.asToolString(args["operation"]).orEmpty(),
                LocalToolLoop.asToolString(args["payload"]).orEmpty(),
            ),
        )

    private fun executeDeviceStatus(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Device status unavailable.")
        return LocalToolLoop.ToolCallOutcome(sys.getDeviceStatus(LocalToolLoop.asToolString(args["scope"]).orEmpty()))
    }

    private fun executeAlarmTimer(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Android Clock integration unavailable.")
        return LocalToolLoop.ToolCallOutcome(
            sys.setAlarmOrTimer(
                LocalToolLoop.asToolString(args["kind"]).orEmpty(),
                LocalToolLoop.asToolString(args["value"]).orEmpty(),
                LocalToolLoop.asToolString(args["label"]).orEmpty(),
            ),
        )
    }

    private fun executeCalendar(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Android Calendar integration unavailable.")
        return LocalToolLoop.ToolCallOutcome(
            sys.createCalendarEvent(
                LocalToolLoop.asToolString(args["title"]).orEmpty(),
                LocalToolLoop.asToolString(args["start_iso"]).orEmpty(),
                LocalToolLoop.asToolString(args["end_iso"]).orEmpty(),
                LocalToolLoop.asToolString(args["location"]).orEmpty(),
            ),
        )
    }

    private fun executeOpenMaps(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Android Maps integration unavailable.")
        return LocalToolLoop.ToolCallOutcome(sys.openMaps(LocalToolLoop.asToolString(args["query"]).orEmpty()))
    }

    private fun executeDraftEmail(args: Map<String, Any?>): LocalToolLoop.ToolCallOutcome {
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Android Email integration unavailable.")
        return LocalToolLoop.ToolCallOutcome(
            sys.draftEmail(
                LocalToolLoop.asToolString(args["to"]).orEmpty(),
                LocalToolLoop.asToolString(args["subject"]).orEmpty(),
                LocalToolLoop.asToolString(args["body"]).orEmpty(),
            ),
        )
    }

    private suspend fun executeReadClipboard(ctx: ExecutionContext): LocalToolLoop.ToolCallOutcome {
        if (!ctx.clipboardAllowed) return LocalToolLoop.ToolCallOutcome("Clipboard tools are disabled in Settings.")
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Clipboard unavailable.")
        return LocalToolLoop.ToolCallOutcome(sys.readClipboard())
    }

    private suspend fun executeCopyClipboard(
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        if (!ctx.clipboardAllowed) return LocalToolLoop.ToolCallOutcome("Clipboard tools are disabled in Settings.")
        val sys = androidSystemTools ?: return LocalToolLoop.ToolCallOutcome("Clipboard unavailable.")
        return LocalToolLoop.ToolCallOutcome(sys.copyToClipboard(LocalToolLoop.asToolString(args["text"]).orEmpty()))
    }

    private suspend fun executeMcpTool(
        fullName: String,
        args: Map<String, Any?>,
        ctx: ExecutionContext,
    ): LocalToolLoop.ToolCallOutcome {
        val repo = mcpRepository ?: return LocalToolLoop.ToolCallOutcome("MCP client unavailable.", failed = true)
        return try {
            val res = repo.callResolvedTool(fullName, args)
            res.fold(
                onSuccess = { LocalToolLoop.ToolCallOutcome(it) },
                onFailure = {
                    Timber.w(it, "${ctx.logTag}: MCP tool $fullName failed")
                    LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(it.message.orEmpty()), failed = true)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LocalToolLoop.ToolCallOutcome(LocalToolLoop.toolFailureMessage(e.message.orEmpty()), failed = true)
        }
    }

    companion object {
        private val DATETIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd (EEEE) HH:mm:ss xxx", Locale.US)

        /** ≤200-char single-line transcript summary for ToolCompleted rows. */
        fun summarizeForTranscript(result: String): String =
            result.trim().replace(SUMMARY_WHITESPACE, " ").take(TRANSCRIPT_SUMMARY_MAX_CHARS)

        private const val TRANSCRIPT_SUMMARY_MAX_CHARS = 200
        private val SUMMARY_WHITESPACE = Regex("\\s+")
    }
}
