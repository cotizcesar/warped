package com.warped.data.repository

import android.content.Context
import android.content.res.AssetManager
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

/**
 * Curated hybrid allowlist asset + repository verification (13 LiteRT-LM + 8 GGUF/Unsloth).
 */
class ModelAllowlistTest {

    private fun shippedAssetText(): String =
        java.io.File("src/main/assets/model_allowlist.json").readText()

    private fun repositoryBackedBy(raw: String): ModelAllowlistRepository {
        val assets = mockk<AssetManager>()
        every { assets.open("model_allowlist.json") } returns ByteArrayInputStream(raw.toByteArray())
        val context = mockk<Context>()
        every { context.assets } returns assets
        return ModelAllowlistRepository(context)
    }

    @Test
    fun `shipped asset parses with expected hybrid entries`() {
        val models = parseModelAllowlist(shippedAssetText())

        assertThat(models).hasSize(21)
        val byName = models.associateBy { it.name }

        val e2b = byName.getValue("gemma-4-E2B-it")
        assertThat(e2b.displayName).isEqualTo("Gemma 4 E2B IT")
        assertThat(e2b.modelFile).isEqualTo("gemma-4-E2B-it.litertlm")
        assertThat(e2b.sizeInBytes).isEqualTo(2588147712L)
        assertThat(e2b.repo).isEqualTo("warped-community/gemma-4-E2B-it-litert-lm")
        assertThat(e2b.preferredBackend).isEqualTo("cpu")

        val compact = byName.getValue("gemma-4-E2B-it-compact")
        assertThat(compact.modelFile).isEqualTo("gemma-4-E2B-it-compact.litertlm")
        assertThat(compact.sizeInBytes).isEqualTo(1746183768L)
        assertThat(compact.preferredBackend).isEqualTo("cpu")

        val qwen35 = byName.getValue("qwen3.5-2b-unsloth-gguf")
        assertThat(qwen35.repo).isEqualTo("unsloth/Qwen3.5-2B-GGUF")
        assertThat(qwen35.modelFile).isEqualTo("Qwen3.5-2B-UD-Q4_K_XL.gguf")
        assertThat(qwen35.sizeInBytes).isEqualTo(1339752704L)
        assertThat(qwen35.capabilities.supportsThinking).isTrue()

        val coder3b = byName.getValue("qwen2.5-coder-3b-unsloth-gguf")
        assertThat(coder3b.repo).isEqualTo("unsloth/Qwen2.5-Coder-3B-Instruct-GGUF")
        assertThat(coder3b.modelFile).isEqualTo("Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf")
        assertThat(coder3b.sizeInBytes).isEqualTo(1929902496L)

        val qwen8b = byName.getValue("qwen3-8b-unsloth-gguf")
        assertThat(qwen8b.repo).isEqualTo("unsloth/Qwen3-8B-GGUF")
        assertThat(qwen8b.modelFile).isEqualTo("Qwen3-8B-UD-Q2_K_XL.gguf")
        assertThat(qwen8b.sizeInBytes).isEqualTo(3501975360L)
    }

    @Test
    fun `shipped asset catalog order is locked`() {
        val models = parseModelAllowlist(shippedAssetText())

        assertThat(models.map { it.name }).containsExactly(
            "gemma-4-E2B-it",
            "gemma-4-E2B-it-compact",
            "gemma-4-E4B-it",
            "qwen3.5-2b-unsloth-gguf",
            "qwen2.5-coder-3b-unsloth-gguf",
            "qwen3-4b-unsloth-gguf",
            "lfm3-omni-2b",
            "gemma-3-1b-it",
            "lfm2-700m",
            "lfm2.5-1.2b-instruct-int4",
            "qwen2.5-coder-1.5b",
            "gemma-4-E2B-it-gpu",
            "qwen3.5-4b-unsloth-gguf",
            "llama-3.2-3b-unsloth-gguf",
            "smolllm3-3b-gguf",
            "phi-4-mini-unsloth-gguf",
            "qwen3-8b-unsloth-gguf",
            "ministral-3-3b",
            "qwen3.5-0.8b-mixed48",
            "gemma-3-270m-it",
            "lfm2.5-230m",
        ).inOrder()
    }

    @Test
    fun `every shipped entry has unique modelFile, verified repo, ramNote, blurb, and backend`() {
        val models = parseModelAllowlist(shippedAssetText())

        assertThat(models.map { it.modelFile }.toSet()).hasSize(models.size)
        val litertCount = models.count { it.modelFile.endsWith(".litertlm") }
        val ggufCount = models.count { it.modelFile.endsWith(".gguf") }
        assertThat(litertCount).isEqualTo(13)
        assertThat(ggufCount).isEqualTo(8)

        for (model in models) {
            assertThat(model.repo).isNotNull()
            assertThat(model.repoSlug).contains("/")
            assertThat(model.modelFile.endsWith(".litertlm") || model.modelFile.endsWith(".gguf")).isTrue()
            assertThat(model.sizeInBytes).isGreaterThan(0L)
            assertThat(model.ramNote).isNotEmpty()
            assertThat(model.blurb).isNotEmpty()
            assertThat(model.preferredBackend).isIn(listOf("cpu", "gpu"))
            assertThat(model.comingSoon).isFalse()
            assertThat(model.capabilities.text).isTrue()
            assertThat(model.capabilities.extendedContext).isFalse()
            assertThat(model.capabilities.mtpSupport).isFalse()
        }
    }

    @Test
    fun `repository exposes capability queries for both LiteRT-LM and GGUF`() {
        val repo = repositoryBackedBy(shippedAssetText())

        assertThat(repo.models).hasSize(21)
        assertThat(repo.findByModelFile("gemma-4-E4B-it.litertlm")?.name)
            .isEqualTo("gemma-4-E4B-it")
        assertThat(repo.findByModelFile("Qwen3.5-2B-UD-Q4_K_XL.gguf")?.name)
            .isEqualTo("qwen3.5-2b-unsloth-gguf")
        assertThat(repo.supportsThinking("gemma-4-E2B-it")).isTrue()
        assertThat(repo.supportsThinking("qwen3.5-2b-unsloth-gguf")).isTrue()
        assertThat(repo.supportsThinking("qwen3-4b-unsloth-gguf")).isTrue()
        assertThat(repo.supportsThinking("qwen2.5-coder-3b-unsloth-gguf")).isFalse()
        assertThat(repo.supportsFunctionCalling("gemma-4-E2B-it")).isTrue()
        assertThat(repo.supportsFunctionCalling("qwen3.5-2b-unsloth-gguf")).isTrue()
        assertThat(repo.supportsFunctionCalling("qwen3-4b-unsloth-gguf")).isTrue()
        assertThat(repo.supportsFunctionCalling("qwen2.5-coder-3b-unsloth-gguf")).isFalse()
        assertThat(repo.supportsFunctionCalling("llama-3.2-3b-unsloth-gguf")).isFalse()
        assertThat(repo.supportsFunctionCalling("smolllm3-3b-gguf")).isFalse()
        assertThat(repo.supportsFunctionCalling("phi-4-mini-unsloth-gguf")).isFalse()
        assertThat(repo.supportsModality("gemma-4-E2B-it", "vision")).isTrue()
        assertThat(repo.supportsModality("qwen3.5-2b-unsloth-gguf", "vision")).isFalse()
        assertThat(repo.supportsThinking("unknown-model")).isFalse()
    }

    @Test
    fun `repository returns empty list when asset is missing`() {
        val assets = mockk<AssetManager>()
        every { assets.open(any()) } throws java.io.FileNotFoundException("missing")
        val context = mockk<Context>()
        every { context.assets } returns assets
        val repo = ModelAllowlistRepository(context)

        assertThat(repo.models).isEmpty()
    }

    @Test
    fun `parser tolerates unknown future keys`() {
        val raw = """{"models": [{"name": "x", "displayName": "X", "modelFile": "x.gguf",
            "sizeInBytes": 1, "futureField": {"nested": true}, "capabilities": {}}]}"""
        val models = parseModelAllowlist(raw)

        assertThat(models).hasSize(1)
        assertThat(models[0].name).isEqualTo("x")
        assertThat(models[0].preferredBackend).isNull()
    }

    @Test
    fun `effectiveCapabilities prefers allowlist and marks unlisted GGUF text-only`() {
        val repo = repositoryBackedBy(shippedAssetText())
        fun local(name: String, file: String) = com.warped.domain.model.LocalModel(
            name = name,
            filePath = "/data/models/$file",
            sizeBytes = 1L,
            quantization = "N/A",
            parameterCount = "Unknown",
            architecture = "x",
            importedAt = java.time.Instant.EPOCH
        )

        val e2b = repo.effectiveCapabilities(local("gemma-4-E2B-it", "gemma-4-E2B-it.litertlm"))
        assertThat(e2b.reasoning).isTrue()
        assertThat(e2b.vision).isTrue()
        assertThat(e2b.audio).isTrue()
        assertThat(e2b.tools).isTrue()

        val q35 = repo.effectiveCapabilities(local("Qwen3.5 2B", "Qwen3.5-2B-UD-Q4_K_XL.gguf"))
        assertThat(q35.reasoning).isTrue()
        assertThat(q35.vision).isFalse()
        assertThat(q35.audio).isFalse()
        assertThat(q35.tools).isTrue()

        val coder3b = repo.effectiveCapabilities(local("Qwen2.5 Coder 3B", "Qwen2.5-Coder-3B-Instruct-Q4_K_M.gguf"))
        assertThat(coder3b.tools).isFalse()

        val unlistedGguf = repo.effectiveCapabilities(local("Custom", "custom-q4_k_m.gguf"))
        assertThat(unlistedGguf.vision).isFalse()
        assertThat(unlistedGguf.reasoning).isFalse()
        assertThat(unlistedGguf.tools).isFalse()
        assertThat(unlistedGguf.audio).isFalse()

        val other = repo.effectiveCapabilities(local("some-future-model", "some-future-model.litertlm"))
        assertThat(other.vision).isFalse()
        assertThat(other.audio).isFalse()
        assertThat(other.tools).isFalse()
        assertThat(other.reasoning).isFalse()
    }

    @Test
    fun `recommended curation is usable and downloadable`() {
        val models = parseModelAllowlist(shippedAssetText())
        val recommended = models.filter { it.recommended }

        assertThat(recommended.map { it.name }).containsExactly(
            "gemma-4-E2B-it",
            "gemma-4-E2B-it-compact",
            "gemma-4-E4B-it",
            "qwen3.5-2b-unsloth-gguf",
            "qwen2.5-coder-3b-unsloth-gguf",
            "qwen3-4b-unsloth-gguf",
            "lfm3-omni-2b",
            "gemma-3-1b-it",
            "lfm2-700m",
            "lfm2.5-1.2b-instruct-int4",
            "qwen2.5-coder-1.5b",
        )
        assertThat(recommended.none { it.comingSoon }).isTrue()
        for (entry in recommended) {
            assertThat(entry.repo).isNotNull()
            assertThat(entry.repoSlug).isNotEmpty()
        }
    }

    @Test
    fun `recommended defaults to false for hand-built entries`() {
        val entry = AllowlistedModel(
            name = "x",
            displayName = "X",
            modelFile = "x.litertlm",
            sizeInBytes = 1L,
        )

        assertThat(entry.recommended).isFalse()
        assertThat(entry.preferredBackend).isNull()
    }
}
