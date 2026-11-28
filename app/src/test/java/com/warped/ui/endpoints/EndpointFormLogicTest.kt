package com.warped.ui.endpoints

import com.google.common.truth.Truth.assertThat
import com.warped.domain.model.Endpoint
import com.warped.domain.model.ProviderPresets
import com.warped.domain.model.ProviderType
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class EndpointFormLogicTest {

    private fun validate(
        name: String = "My endpoint",
        url: String = "https://api.deepseek.com",
        modelId: String = "deepseek-flash",
        apiKey: String = "",
        hasSavedKey: Boolean = false,
        presetId: String = ProviderPresets.ID_DEEPSEEK,
        requireModel: Boolean = false,
    ) = EndpointFormLogic.validate(name, url, modelId, apiKey, hasSavedKey, presetId, requireModel)

    @Nested
    inner class Validation {
        @Test
        fun `cloud preset without a key is rejected`() {
            assertThat(validate()).isEqualTo(EndpointFormLogic.Error.API_KEY_REQUIRED)
        }

        @Test
        fun `typed key passes`() {
            // Placeholder text only; never a real credential.
            assertThat(validate(apiKey = "placeholder")).isNull()
        }

        @Test
        fun `saved key passes when editing with the field empty`() {
            assertThat(validate(hasSavedKey = true)).isNull()
        }

        @Test
        fun `whitespace-only key counts as missing`() {
            assertThat(validate(apiKey = "   ")).isEqualTo(EndpointFormLogic.Error.API_KEY_REQUIRED)
        }

        @Test
        fun `local presets do not need a key`() {
            assertThat(validate(presetId = ProviderPresets.ID_LM_STUDIO, url = "192.168.1.5:1234")).isNull()
            assertThat(validate(presetId = ProviderPresets.ID_OLLAMA, url = "http://localhost:11434")).isNull()
            assertThat(validate(presetId = ProviderPresets.ID_CUSTOM, url = "https://my.server/v1")).isNull()
        }

        @Test
        fun `name and url are required, in that order`() {
            assertThat(validate(name = " ", url = "")).isEqualTo(EndpointFormLogic.Error.NAME_REQUIRED)
            assertThat(validate(url = "")).isEqualTo(EndpointFormLogic.Error.URL_REQUIRED)
        }

        @Test
        fun `malformed urls are rejected`() {
            assertThat(validate(url = "https://")).isEqualTo(EndpointFormLogic.Error.URL_INVALID)
            assertThat(validate(url = "http://bad host")).isEqualTo(EndpointFormLogic.Error.URL_INVALID)
            assertThat(validate(url = "ftp://host")).isEqualTo(EndpointFormLogic.Error.URL_INVALID)
        }

        @Test
        fun `model is only required where saving activates`() {
            assertThat(validate(modelId = "", apiKey = "placeholder")).isNull()
            assertThat(validate(modelId = "", apiKey = "placeholder", requireModel = true))
                .isEqualTo(EndpointFormLogic.Error.MODEL_REQUIRED)
        }
    }

    @Nested
    inner class Presets {
        private val blank = EndpointFormLogic.Fields(
            presetId = ProviderPresets.ID_LM_STUDIO,
            name = "",
            url = "",
            apiType = ProviderType.LM_STUDIO.name,
            lmStudioMode = EndpointFormLogic.MODE_NATIVE,
            modelId = "",
        )

        @Test
        fun `applying a cloud preset prefills url type name and model`() {
            val f = EndpointFormLogic.applyPreset(blank, ProviderPresets.GEMINI)
            assertThat(f.presetId).isEqualTo(ProviderPresets.ID_GEMINI)
            assertThat(f.url).isEqualTo(ProviderPresets.GEMINI.baseUrl)
            assertThat(f.apiType).isEqualTo(ProviderType.OPENAI.name)
            assertThat(f.name).isEqualTo("Google Gemini")
            assertThat(f.modelId).isEqualTo(ProviderPresets.GEMINI.suggestedModels.first())
        }

        @Test
        fun `a user-typed name survives switching presets`() {
            val f = EndpointFormLogic.applyPreset(blank.copy(name = "Work"), ProviderPresets.KIMI)
            assertThat(f.name).isEqualTo("Work")
        }

        @Test
        fun `a previous preset default name is replaced`() {
            val gemini = EndpointFormLogic.applyPreset(blank, ProviderPresets.GEMINI)
            val kimi = EndpointFormLogic.applyPreset(gemini, ProviderPresets.KIMI)
            assertThat(kimi.name).isEqualTo(ProviderPresets.KIMI.displayName)
            assertThat(kimi.url).isEqualTo(ProviderPresets.KIMI.baseUrl)
            assertThat(kimi.modelId).isEqualTo(ProviderPresets.KIMI.suggestedModels.first())
        }

        @Test
        fun `re-selecting the same preset keeps edited url and model`() {
            val kimi = EndpointFormLogic.applyPreset(blank, ProviderPresets.KIMI)
                .copy(url = "https://api.moonshot.cn/v1", modelId = "my-model")
            val again = EndpointFormLogic.applyPreset(kimi, ProviderPresets.KIMI)
            assertThat(again.url).isEqualTo("https://api.moonshot.cn/v1")
            assertThat(again.modelId).isEqualTo("my-model")
        }

        @Test
        fun `lm studio keeps its mode, others reset to native`() {
            val lm = blank.copy(lmStudioMode = EndpointFormLogic.MODE_OPENAI)
            assertThat(EndpointFormLogic.applyPreset(lm, ProviderPresets.LM_STUDIO).lmStudioMode)
                .isEqualTo(EndpointFormLogic.MODE_OPENAI)
            assertThat(EndpointFormLogic.applyPreset(lm, ProviderPresets.ANTHROPIC).lmStudioMode)
                .isEqualTo(EndpointFormLogic.MODE_NATIVE)
        }
    }

    @Nested
    inner class EditAndPersist {
        @Test
        fun `edit infers the cloud preset from the saved url`() {
            val f = EndpointFormLogic.fieldsForEdit(
                Endpoint(id = 3, name = "N", url = "https://integrate.api.nvidia.com/v1/", apiType = ProviderType.OPENAI, modelId = "m")
            )
            assertThat(f.presetId).isEqualTo(ProviderPresets.ID_NVIDIA)
            assertThat(f.apiType).isEqualTo(ProviderType.OPENAI.name)
            assertThat(f.modelId).isEqualTo("m")
        }

        @Test
        fun `edit of an lm studio compat endpoint restores the mode`() {
            val f = EndpointFormLogic.fieldsForEdit(
                Endpoint(id = 4, name = "LM", url = "http://10.0.0.2:1234/", apiType = ProviderType.ANTHROPIC)
            )
            assertThat(f.presetId).isEqualTo(ProviderPresets.ID_LM_STUDIO)
            assertThat(f.apiType).isEqualTo(ProviderType.LM_STUDIO.name)
            assertThat(f.lmStudioMode).isEqualTo(EndpointFormLogic.MODE_ANTHROPIC)
            assertThat(EndpointFormLogic.resolveApiType(f.apiType, f.lmStudioMode)).isEqualTo(ProviderType.ANTHROPIC)
        }

        @Test
        fun `edit then save round-trips the type for every preset`() {
            ProviderPresets.cloud.forEach { preset ->
                val saved = Endpoint(id = 1, name = "x", url = preset.baseUrl + "/", apiType = preset.providerType)
                val f = EndpointFormLogic.fieldsForEdit(saved)
                assertThat(f.presetId).isEqualTo(preset.id)
                assertThat(EndpointFormLogic.resolveApiType(f.apiType, f.lmStudioMode)).isEqualTo(preset.providerType)
            }
        }

        @Test
        fun `normalizeUrl adds scheme and trailing slash`() {
            assertThat(EndpointFormLogic.normalizeUrl("192.168.1.5:1234")).isEqualTo("http://192.168.1.5:1234/")
            assertThat(EndpointFormLogic.normalizeUrl(" https://api.moonshot.ai/v1 ")).isEqualTo("https://api.moonshot.ai/v1/")
            assertThat(EndpointFormLogic.normalizeUrl("HTTPS://x.y/")).isEqualTo("HTTPS://x.y/")
        }

        @Test
        fun `unknown api type resolves to custom`() {
            assertThat(EndpointFormLogic.resolveApiType("NOPE", EndpointFormLogic.MODE_NATIVE)).isEqualTo(ProviderType.CUSTOM)
            assertThat(EndpointFormLogic.probeApiType("NOPE")).isEqualTo(ProviderType.CUSTOM)
        }
    }
}
