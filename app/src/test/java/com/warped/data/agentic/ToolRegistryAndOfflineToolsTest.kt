package com.warped.data.agentic

import com.google.common.truth.Truth.assertThat
import com.warped.data.grounding.DuckDuckGoSearchRepository
import com.warped.data.grounding.MultiUrlFetcher
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.inference.ActiveEngine
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.EngineType
import com.warped.data.local.inference.InputSanitizer
import com.warped.data.local.inference.LlamaChatStreamCallback
import com.warped.data.local.inference.LlamaChatTurnResult
import com.warped.data.local.inference.LlamaCppEngine
import com.warped.data.local.inference.LlamaCppProvider
import com.warped.data.local.inference.LlamaGenerationStats
import com.warped.data.local.inference.LlamaModelCapabilities
import com.warped.data.local.inference.LlamaTokenCallback
import com.warped.data.local.inference.LlamaToolCall
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.repository.AllowlistCapabilities
import com.warped.data.repository.AllowlistedModel
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.GroundedSourceStatus
import com.warped.domain.model.ProviderType
import com.warped.domain.model.Role
import com.warped.domain.model.StreamToken
import com.warped.domain.rag.LibraryContext
import com.warped.domain.rag.RetrieveContextUseCase
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Test

class ToolRegistryAndOfflineToolsTest {

    // ------------------------------------------------------------------
    // MathExpressionEvaluator
    // ------------------------------------------------------------------

    @Test
    fun `math evaluator computes arithmetic, precedence, powers, and functions accurately`() {
        fun ok(expr: String): String {
            val res = MathExpressionEvaluator.evaluate(expr)
            assertThat(res).isInstanceOf(MathExpressionEvaluator.EvalResult.Ok::class.java)
            return (res as MathExpressionEvaluator.EvalResult.Ok).formatted
        }

        assertThat(ok("(1742 * 39) + sqrt(144)")).isEqualTo("67950")
        assertThat(ok("2 + 3 * 4")).isEqualTo("14")
        assertThat(ok("2^3^2")).isEqualTo("512")
        assertThat(ok("2(3 + 4)")).isEqualTo("14")
        assertThat(ok("50% * 200")).isEqualTo("100")
        assertThat(ok("abs(-42) + round(3.6) + min(10, 4, 7)")).isEqualTo("50")
        assertThat(ok("log10(1000) + pow(2, 5)")).isEqualTo("35")
    }

    @Test
    fun `math evaluator rejects division by zero, bad syntax, and oversized inputs`() {
        assertThat(MathExpressionEvaluator.evaluate("10 / 0"))
            .isInstanceOf(MathExpressionEvaluator.EvalResult.Error::class.java)
        assertThat(MathExpressionEvaluator.evaluate("sqrt(-1)"))
            .isInstanceOf(MathExpressionEvaluator.EvalResult.Error::class.java)
        assertThat(MathExpressionEvaluator.evaluate("evil()"))
            .isInstanceOf(MathExpressionEvaluator.EvalResult.Error::class.java)
        assertThat(MathExpressionEvaluator.evaluate("1+".repeat(200)))
            .isInstanceOf(MathExpressionEvaluator.EvalResult.Error::class.java)
    }

    // ------------------------------------------------------------------
    // ToolRegistry dynamic per-turn filtering
    // ------------------------------------------------------------------

    @Test
    fun `dynamic tool registry omits read_text_file without attachment and web tools when offline`() {
        val offlineOnly = ToolAvailability(
            webToolsEnabled = false,
            hasAttachedDocument = false,
            libraryEnabled = false,
            offlineToolsEnabled = true,
        )
        assertThat(ToolRegistry.activeSpecs(offlineOnly).map { it.name })
            .containsExactly(LocalToolLoop.TOOL_CALCULATE, LocalToolLoop.TOOL_GET_DATETIME)
            .inOrder()
        val offlineHint = ToolRegistry.buildSystemHint(offlineOnly)
        assertThat(offlineHint).doesNotContain("web_search")
        assertThat(offlineHint).doesNotContain("read_text_file")
        assertThat(offlineHint).contains("calculate")
        assertThat(offlineHint).contains("get_current_datetime")

        val fullOnline = ToolAvailability(
            webToolsEnabled = true,
            hasAttachedDocument = true,
            libraryEnabled = true,
            offlineToolsEnabled = true,
        )
        assertThat(ToolRegistry.activeSpecs(fullOnline).map { it.name })
            .containsExactly(
                LocalToolLoop.TOOL_WEB_SEARCH,
                LocalToolLoop.TOOL_WEB_FETCH,
                LocalToolLoop.TOOL_READ_TEXT,
                LocalToolLoop.TOOL_SEARCH_LIBRARY,
                LocalToolLoop.TOOL_CALCULATE,
                LocalToolLoop.TOOL_GET_DATETIME,
            )
            .inOrder()

        val encoded = ToolRegistry.openAiToolsJson(fullOnline)
        val arr = Json.parseToJsonElement(encoded).jsonArray
        assertThat(arr).hasSize(6)
        assertThat(arr.all { it.jsonObject["type"]?.jsonPrimitive?.content == "function" }).isTrue()
    }

    // ------------------------------------------------------------------
    // ToolCapabilityResolver — strict "only capable models call tools"
    // ------------------------------------------------------------------

    @Test
    fun `capability resolver gates allowlisted, unlisted gguf, unlisted litertlm, and remote strictly`() {
        val allowlist = mockk<ModelAllowlistRepository>()
        every { allowlist.findByModelFile("gemma-4-E2B-it.litertlm") } returns AllowlistedModel(
            name = "gemma-4-E2B-it",
            displayName = "Gemma 4 E2B",
            modelFile = "gemma-4-E2B-it.litertlm",
            sizeInBytes = 1L,
            capabilities = AllowlistCapabilities(supportsFunctionCalling = true),
        )
        every { allowlist.findByModelFile("gemma-3-1b-it.litertlm") } returns AllowlistedModel(
            name = "gemma-3-1b-it",
            displayName = "Gemma 3 1B",
            modelFile = "gemma-3-1b-it.litertlm",
            sizeInBytes = 1L,
            capabilities = AllowlistCapabilities(supportsFunctionCalling = false),
        )
        every { allowlist.findByModelFile("custom-unlisted.litertlm") } returns null
        every { allowlist.findByModelFile("custom-tool.gguf") } returns null
        every { allowlist.findByModelFile("custom-plain.gguf") } returns null

        // Allowlisted capable → true
        assertThat(
            ToolCapabilityResolver.localModelSupportsTools("/m/gemma-4-E2B-it.litertlm", allowlist),
        ).isTrue()
        // Allowlisted incapable → false
        assertThat(
            ToolCapabilityResolver.localModelSupportsTools("/m/gemma-3-1b-it.litertlm", allowlist),
        ).isFalse()
        // Unlisted .litertlm → fail closed
        assertThat(
            ToolCapabilityResolver.localModelSupportsTools("/m/custom-unlisted.litertlm", allowlist),
        ).isFalse()
        // Unlisted .gguf with native Jinja supportsToolCalls=true → true
        assertThat(
            ToolCapabilityResolver.localModelSupportsTools(
                "/m/custom-tool.gguf",
                allowlist,
                LlamaModelCapabilities(supportsTools = true, supportsToolCalls = true),
            ),
        ).isTrue()
        // Unlisted .gguf without native Jinja tool support → false
        assertThat(
            ToolCapabilityResolver.localModelSupportsTools(
                "/m/custom-plain.gguf",
                allowlist,
                LlamaModelCapabilities(supportsTools = false, supportsToolCalls = false),
            ),
        ).isFalse()

        // Remote matrix
        assertThat(ToolCapabilityResolver.remoteProviderSupportsTools(ProviderType.OPENAI)).isTrue()
        assertThat(ToolCapabilityResolver.remoteProviderSupportsTools(ProviderType.ANTHROPIC)).isTrue()
        assertThat(ToolCapabilityResolver.remoteProviderSupportsTools(ProviderType.OLLAMA)).isTrue()
        assertThat(ToolCapabilityResolver.remoteProviderSupportsTools(ProviderType.LITE_RT_LM)).isFalse()
    }

    // ------------------------------------------------------------------
    // UnifiedToolExecutor offline & online behavior
    // ------------------------------------------------------------------

    @Test
    fun `unified executor runs calculate, datetime, and library offline without internet`() = runTest {
        val ddg = mockk<DuckDuckGoSearchRepository>()
        val multi = mockk<MultiUrlFetcher>()
        val net = mockk<WebPageFetcher>()
        val retriever = mockk<RetrieveContextUseCase>()
        every { net.hasValidatedInternet() } returns false
        coEvery { retriever.retrieve("warped", 4096, 1024) } returns LibraryContext(
            block = "[L1] Warped notes excerpt",
            sources = listOf(GroundedSource("doc:[L1] notes.md #1", "Warped notes excerpt", GroundedSourceStatus.OK)),
        )

        val executor = UnifiedToolExecutor(ddg, multi, net, retriever)
        val ctx = UnifiedToolExecutor.ExecutionContext(
            contextSize = 4096,
            maxOutputTokens = 1024,
            webToolsAllowed = false,
            libraryAllowed = true,
        )

        val calc = executor.execute(LocalToolLoop.TOOL_CALCULATE, mapOf("expression" to "17 + 28"), ctx)
        assertThat(calc.text).isEqualTo("17 + 28 = 45")
        assertThat(calc.failed).isFalse()

        val dt = executor.execute(LocalToolLoop.TOOL_GET_DATETIME, mapOf("timezone" to "UTC"), ctx)
        assertThat(dt.text).contains("UTC")
        assertThat(dt.failed).isFalse()

        val badTz = executor.execute(LocalToolLoop.TOOL_GET_DATETIME, mapOf("timezone" to "Mars/Olympus"), ctx)
        assertThat(badTz.text).contains("Unknown timezone")

        val lib = executor.execute(LocalToolLoop.TOOL_SEARCH_LIBRARY, mapOf("query" to "warped"), ctx)
        assertThat(lib.text).contains("[L1]")
        assertThat(lib.sources).hasSize(1)

        val webOffline = executor.execute(LocalToolLoop.TOOL_WEB_SEARCH, mapOf("query" to "news"), ctx)
        assertThat(webOffline.text).isEqualTo(LocalToolLoop.OFFLINE_STRING)
        coVerify(exactly = 0) { ddg.search(any(), any(), any(), any()) }
    }

    // ------------------------------------------------------------------
    // LlamaCppProvider native tool loop vs incapable model gating
    // ------------------------------------------------------------------

    @Test
    fun `LlamaCppProvider runs native tool loop ONLY for capable models and plain path for incapable`() = runTest {
        val engine = mockk<LlamaCppEngine>(relaxed = true)
        val engineManager = mockk<EngineManager>(relaxed = true)
        val ddg = mockk<DuckDuckGoSearchRepository>(relaxed = true)
        val multi = mockk<MultiUrlFetcher>(relaxed = true)
        val net = mockk<WebPageFetcher>()
        val allowlist = mockk<ModelAllowlistRepository>()
        val prefs = mockk<AdvancedPreferences>()
        val executor = UnifiedToolExecutor(ddg, multi, net)

        every { engine.isInitialized() } returns true
        every { engineManager.getLlamaCppEngine() } returns engine
        every { engineManager.isApiGenerationActive() } returns false
        every { engineManager.beginGeneration() } just Runs
        every { engineManager.endGeneration() } just Runs
        every { net.hasValidatedInternet() } returns false
        every { prefs.webGroundingEnabled } returns flowOf(true)

        val provider = LlamaCppProvider(
            engineManager = engineManager,
            inputSanitizer = InputSanitizer(),
            unifiedToolExecutor = executor,
            allowlist = allowlist,
            advancedPreferences = prefs,
            webPageFetcher = net,
        )

        // 1. Incapable model: NEVER calls chatWithTools
        every { engineManager.getActiveEngine() } returns ActiveEngine(EngineType.LLAMA_CPP, "/m/plain.gguf")
        every { allowlist.findByModelFile("plain.gguf") } returns AllowlistedModel(
            name = "plain",
            displayName = "Plain",
            modelFile = "plain.gguf",
            sizeInBytes = 1L,
            capabilities = AllowlistCapabilities(supportsFunctionCalling = false),
        )
        every {
            engine.generate(any(), any(), any(), any(), any(), any(), any(), any(), any())
        } answers {
            arg<LlamaTokenCallback>(8).onToken("plain reply")
            LlamaGenerationStats(ok = true, generatedTokens = 2)
        }

        val plainTokens = provider.chat(
            ChatRequest(messages = listOf(ChatMessage(role = Role.USER, content = "2+2?"))),
        ).toList()
        assertThat(plainTokens.filterIsInstance<StreamToken.Delta>().joinToString("") { it.content })
            .isEqualTo("plain reply")
        verify(exactly = 0) { engine.chatWithTools(any(), any(), any(), any(), any(), any(), any(), any(), any()) }

        // 2. Capable model: calls chatWithTools -> executes calculate -> round 2 returns final answer
        every { engineManager.getActiveEngine() } returns ActiveEngine(EngineType.LLAMA_CPP, "/m/qwen3-4b.gguf")
        every { allowlist.findByModelFile("qwen3-4b.gguf") } returns AllowlistedModel(
            name = "qwen3-4b",
            displayName = "Qwen3 4B",
            modelFile = "qwen3-4b.gguf",
            sizeInBytes = 1L,
            capabilities = AllowlistCapabilities(supportsFunctionCalling = true),
        )
        var round = 0
        every {
            engine.chatWithTools(any(), any(), any(), any(), any(), any(), any(), any(), any())
        } answers {
            round++
            val cb = arg<LlamaChatStreamCallback>(8)
            if (round == 1) {
                LlamaChatTurnResult(
                    ok = true,
                    toolCalls = listOf(
                        LlamaToolCall(id = "call_0", name = "calculate", argumentsJson = """{"expression":"17+28"}"""),
                    ),
                )
            } else {
                val msgsJson = arg<String>(0)
                assertThat(msgsJson).contains("17+28 = 45")
                cb.onContent("The answer is 45.")
                LlamaChatTurnResult(ok = true, content = "The answer is 45.")
            }
        }

        val toolTokens = provider.chat(
            ChatRequest(messages = listOf(ChatMessage(role = Role.USER, content = "What is 17+28?"))),
        ).toList()

        assertThat(toolTokens.filterIsInstance<StreamToken.ToolStatus>().map { it.toolName })
            .containsExactly("Calculating 17+28…", null).inOrder()
        assertThat(toolTokens.filterIsInstance<StreamToken.Delta>().joinToString("") { it.content })
            .isEqualTo("The answer is 45.")
        assertThat(toolTokens.last()).isInstanceOf(StreamToken.Done::class.java)
    }
}
