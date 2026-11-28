package com.warped.domain.model

import com.google.common.truth.Truth.assertThat
import com.warped.data.remote.provider.ApiUrls
import org.junit.jupiter.api.Test
import java.net.URI

class ProviderPresetsTest {

    @Test
    fun `preset ids are unique`() {
        val ids = ProviderPresets.all.map { it.id }
        assertThat(ids).containsNoDuplicates()
    }

    @Test
    fun `catalog contains every requested cloud provider`() {
        assertThat(ProviderPresets.cloud.map { it.id }).containsExactly(
            ProviderPresets.ID_OPENAI,
            ProviderPresets.ID_ANTHROPIC,
            ProviderPresets.ID_GEMINI,
            ProviderPresets.ID_DEEPSEEK,
            ProviderPresets.ID_KIMI,
            ProviderPresets.ID_NVIDIA,
            ProviderPresets.ID_OPENCODE,
        ).inOrder()
        assertThat(ProviderPresets.local.map { it.id }).containsExactly(
            ProviderPresets.ID_LM_STUDIO,
            ProviderPresets.ID_OLLAMA,
            ProviderPresets.ID_CUSTOM,
        )
    }

    @Test
    fun `cloud presets use https and parse with a host`() {
        ProviderPresets.cloud.forEach { preset ->
            val uri = URI(preset.baseUrl)
            assertThat(uri.scheme).isEqualTo("https")
            assertThat(uri.host).isNotEmpty()
            assertThat(preset.baseUrl).doesNotContain(" ")
            assertThat(preset.baseUrl.endsWith("/")).isFalse()
        }
    }

    @Test
    fun `cloud presets require a key and link to an https key page and docs`() {
        ProviderPresets.cloud.forEach { preset ->
            assertThat(preset.isCloud).isTrue()
            assertThat(preset.requiresApiKey).isTrue()
            assertThat(URI(preset.apiKeyUrl!!).scheme).isEqualTo("https")
            assertThat(URI(preset.docsUrl!!).scheme).isEqualTo("https")
            assertThat(preset.suggestedModels).isNotEmpty()
            assertThat(preset.suggestedModels).containsNoDuplicates()
            assertThat(preset.displayName).isNotEmpty()
        }
    }

    @Test
    fun `cloud presets ride on existing protocol types`() {
        ProviderPresets.cloud.forEach { preset ->
            assertThat(preset.providerType).isAnyOf(ProviderType.OPENAI, ProviderType.ANTHROPIC)
        }
        assertThat(ProviderPresets.ANTHROPIC.providerType).isEqualTo(ProviderType.ANTHROPIC)
    }

    @Test
    fun `local presets need no key`() {
        ProviderPresets.local.forEach { assertThat(it.requiresApiKey).isFalse() }
    }

    @Test
    fun `cloud hosts are unique so matching is unambiguous`() {
        assertThat(ProviderPresets.cloud.map { it.host }).containsNoDuplicates()
    }

    @Test
    fun `verified chat and model URLs per preset`() {
        val expectChat = mapOf(
            ProviderPresets.ID_OPENAI to "https://api.openai.com/v1/chat/completions",
            ProviderPresets.ID_GEMINI to "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
            ProviderPresets.ID_DEEPSEEK to "https://api.deepseek.com/v1/chat/completions",
            ProviderPresets.ID_KIMI to "https://api.moonshot.ai/v1/chat/completions",
            ProviderPresets.ID_NVIDIA to "https://integrate.api.nvidia.com/v1/chat/completions",
            ProviderPresets.ID_OPENCODE to "https://opencode.ai/inference/openai/v1/chat/completions",
        )
        expectChat.forEach { (id, url) ->
            val preset = ProviderPresets.byId(id)!!
            assertThat(ApiUrls.endpoint(preset.baseUrl, ApiUrls.CHAT_COMPLETIONS)).isEqualTo(url)
            assertThat(ApiUrls.endpoint(preset.baseUrl, ApiUrls.MODELS))
                .isEqualTo(url.removeSuffix("chat/completions") + "models")
        }
        assertThat(ApiUrls.endpoint(ProviderPresets.ANTHROPIC.baseUrl, ApiUrls.MESSAGES))
            .isEqualTo("https://api.anthropic.com/v1/messages")
        assertThat(ApiUrls.endpoint(ProviderPresets.ANTHROPIC.baseUrl, ApiUrls.MODELS))
            .isEqualTo("https://api.anthropic.com/v1/models")
    }

    @Test
    fun `match recovers cloud presets from type and host`() {
        assertThat(ProviderPresets.match(ProviderType.OPENAI, "https://api.deepseek.com/").id)
            .isEqualTo(ProviderPresets.ID_DEEPSEEK)
        assertThat(ProviderPresets.match(ProviderType.OPENAI, "https://generativelanguage.googleapis.com/v1beta/openai/").id)
            .isEqualTo(ProviderPresets.ID_GEMINI)
        assertThat(ProviderPresets.match(ProviderType.OPENAI, "https://API.MOONSHOT.CN/v1/").id)
            .isEqualTo(ProviderPresets.ID_KIMI)
        assertThat(ProviderPresets.match(ProviderType.ANTHROPIC, "https://api.anthropic.com/").id)
            .isEqualTo(ProviderPresets.ID_ANTHROPIC)
    }

    @Test
    fun `match falls back to local options`() {
        // OPENAI / ANTHROPIC on an unknown host are LM Studio compat modes.
        assertThat(ProviderPresets.match(ProviderType.OPENAI, "http://192.168.1.5:1234/").id)
            .isEqualTo(ProviderPresets.ID_LM_STUDIO)
        assertThat(ProviderPresets.match(ProviderType.ANTHROPIC, "https://api.deepseek.com/anthropic/").id)
            .isEqualTo(ProviderPresets.ID_LM_STUDIO)
        assertThat(ProviderPresets.match(ProviderType.OLLAMA, "http://localhost:11434/").id)
            .isEqualTo(ProviderPresets.ID_OLLAMA)
        assertThat(ProviderPresets.match(ProviderType.CUSTOM, "https://api.openai.com/v1/").id)
            .isEqualTo(ProviderPresets.ID_CUSTOM)
        assertThat(ProviderPresets.match(ProviderType.LM_STUDIO, "not a url").id)
            .isEqualTo(ProviderPresets.ID_LM_STUDIO)
    }

    @Test
    fun `type mismatch never matches a cloud preset`() {
        assertThat(ProviderPresets.cloudPresetFor(ProviderType.ANTHROPIC, "https://api.openai.com/v1/")).isNull()
        assertThat(ProviderPresets.cloudPresetFor(ProviderType.OPENAI, "https://api.openai.com/v1/"))
            .isEqualTo(ProviderPresets.OPENAI)
    }

    @Test
    fun `gemini listed model ids lose the models prefix`() {
        assertThat(ProviderPresets.normalizeListedModelId(ProviderPresets.GEMINI.baseUrl, "models/gemini-3.8-flash"))
            .isEqualTo("gemini-3.8-flash")
        assertThat(ProviderPresets.normalizeListedModelId("http://localhost:1234", "models/foo"))
            .isEqualTo("models/foo")
    }
}
