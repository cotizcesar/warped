package com.warped.data.local.inference

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.warped.data.remote.huggingface.isDownloadableModelPath
import com.warped.data.remote.huggingface.isGgufPath
import com.warped.data.remote.huggingface.parseDownloadableModelFiles
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.Runs
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LlamaCppHybridTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `EngineManager routes gguf files to LlamaCppEngine and unloads LiteRT-LM`() {
        val litert = mockk<LiteRTLmEngine>(relaxed = true)
        val llama = mockk<LlamaCppEngine>(relaxed = true)
        every { llama.init(any()) } just Runs
        val detector = mockk<BackendDetector>(relaxed = true)
        every { detector.probeBackend() } returns BackendType.CPU
        val manager = EngineManager(
            liteRTLmEngine = litert,
            backendDetector = detector,
            context = mockk<Context>(relaxed = true),
            cacheManager = mockk(relaxed = true),
            allowlist = mockk(relaxed = true),
            llamaCppEngine = llama,
        )

        val gguf = File(tempDir, "Qwen3.5-2B-UD-Q4_K_XL.gguf").apply { writeText("gguf") }
        manager.switchToLiteRT(gguf.absolutePath)

        assertThat(manager.getActiveEngine()?.type).isEqualTo(EngineType.LLAMA_CPP)
        assertThat(manager.getActiveEngine()?.modelPath).isEqualTo(gguf.absolutePath)
        verify(exactly = 1) { llama.init(gguf.absolutePath) }
        verify(exactly = 0) { litert.init(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `GgufThinkSplitter routes think blocks when enabled and strips when disabled`() {
        val enabled = GgufThinkSplitter(emitThinking = true)
        val thoughtBuf = StringBuilder()
        val textBuf = StringBuilder()
        for (chunk in listOf("<thi", "nk>step 1", " -> 45</th", "ink>The answer is 45.")) {
            val (th, tx) = enabled.feed(chunk)
            thoughtBuf.append(th)
            textBuf.append(tx)
        }
        val (fTh, fTx) = enabled.flush()
        thoughtBuf.append(fTh)
        textBuf.append(fTx)

        assertThat(thoughtBuf.toString()).isEqualTo("step 1 -> 45")
        assertThat(textBuf.toString()).isEqualTo("The answer is 45.")

        val disabled = GgufThinkSplitter(emitThinking = false)
        val hiddenThought = StringBuilder()
        val visibleText = StringBuilder()
        for (chunk in listOf("<think>secret</think>", "Final reply.")) {
            val (th, tx) = disabled.feed(chunk)
            hiddenThought.append(th)
            visibleText.append(tx)
        }
        val (dTh, dTx) = disabled.flush()
        hiddenThought.append(dTh)
        visibleText.append(dTx)

        assertThat(hiddenThought.toString()).isEmpty()
        assertThat(visibleText.toString()).isEqualTo("Final reply.")
    }

    @Test
    fun `extractGgufQuantization parses standard and Unsloth Dynamic 2_0 names`() {
        assertThat(extractGgufQuantization("Qwen3.5-2B-UD-Q4_K_XL.gguf")).isEqualTo("UD-Q4_K_XL")
        assertThat(extractGgufQuantization("Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf")).isEqualTo("Q4_K_M")
        assertThat(extractGgufQuantization("Qwen3.5-4B-IQ4_XS.gguf")).isEqualTo("IQ4_XS")
        assertThat(extractGgufQuantization("unknown.gguf")).isEqualTo("GGUF")
    }

    @Test
    fun `HF GGUF path filtering excludes mmproj and multi-part shards`() {
        assertThat(isGgufPath("Qwen3.5-2B-UD-Q4_K_XL.gguf")).isTrue()
        assertThat(isGgufPath("mmproj-BF16.gguf")).isFalse()
        assertThat(isGgufPath("UD-Q4_K_XL/model-00001-of-00003.gguf")).isFalse()
        assertThat(isDownloadableModelPath("gemma-4-E2B-it.litertlm")).isTrue()
        assertThat(isDownloadableModelPath("Qwen3-4B-Q4_K_M.gguf")).isTrue()

        val tree = """
            [
              {"type":"file","path":"mmproj-F16.gguf","size":500000000},
              {"type":"file","path":"Qwen3.5-2B-UD-Q4_K_XL.gguf","size":1339752704},
              {"type":"file","path":"big-00001-of-00002.gguf","size":4000000000},
              {"type":"file","path":"gemma-4-E2B-it.litertlm","size":2588147712}
            ]
        """.trimIndent()
        val parsed = parseDownloadableModelFiles(tree)
        assertThat(parsed.map { it.path }).containsExactly(
            "Qwen3.5-2B-UD-Q4_K_XL.gguf",
            "gemma-4-E2B-it.litertlm",
        ).inOrder()
    }
}
