package com.warped.domain.model

import java.net.URI

/**
 * A ready-made endpoint configuration for a known provider. Pure Kotlin:
 * no Android types, so the catalog is unit-tested on the JVM.
 *
 * Cloud presets ride on an existing [ProviderType] ([ProviderType.OPENAI]
 * for every OpenAI-compatible API, [ProviderType.ANTHROPIC] for the Claude
 * API), so no new enum value or Room column is needed: the preset of a saved
 * endpoint is recovered from its type + URL host via [ProviderPresets.match].
 *
 * All cloud providers here authenticate with an API key (Bearer token,
 * or `x-api-key` for Anthropic); none offers a third-party OAuth flow
 * usable by a sideloaded mobile client for its model API.
 */
data class ProviderPreset(
    /** Stable id; never shown to users, safe to persist. */
    val id: String,
    /** Brand name shown in the picker (not localised: proper noun). */
    val displayName: String,
    val providerType: ProviderType,
    /** Default base URL (the versioned API root where applicable). */
    val baseUrl: String,
    /** Page where the user creates an API key; null for local servers. */
    val apiKeyUrl: String?,
    /** Official API reference used to verify the routes below. */
    val docsUrl: String?,
    val requiresApiKey: Boolean,
    /** Fallback model ids, offered only when model listing fails. */
    val suggestedModels: List<String>,
    /** True for hosted APIs (https only, key managed by the provider). */
    val isCloud: Boolean,
    /** Developer note on quirks (English, not shown verbatim in the UI). */
    val notes: String = "",
) {
    /** Host of [baseUrl], lower-case. */
    val host: String? get() = ProviderPresets.hostOf(baseUrl)
}

object ProviderPresets {

    const val ID_LM_STUDIO = "lm_studio"
    const val ID_OLLAMA = "ollama"
    const val ID_CUSTOM = "custom"
    const val ID_OPENAI = "openai"
    const val ID_ANTHROPIC = "anthropic"
    const val ID_GEMINI = "gemini"
    const val ID_DEEPSEEK = "deepseek"
    const val ID_KIMI = "kimi"
    const val ID_NVIDIA = "nvidia"
    const val ID_OPENCODE = "opencode"

    val OPENAI = ProviderPreset(
        id = ID_OPENAI,
        displayName = "OpenAI",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://api.openai.com/v1",
        apiKeyUrl = "https://platform.openai.com/api-keys",
        docsUrl = "https://developers.openai.com/api/reference/resources/models/methods/list",
        requiresApiKey = true,
        suggestedModels = listOf("gpt-5.5", "gpt-5.4-mini"),
        isCloud = true,
        notes = "Authorization: Bearer. GET /v1/models, POST /v1/chat/completions.",
    )

    val ANTHROPIC = ProviderPreset(
        id = ID_ANTHROPIC,
        displayName = "Anthropic (Claude)",
        providerType = ProviderType.ANTHROPIC,
        baseUrl = "https://api.anthropic.com",
        apiKeyUrl = "https://platform.claude.com/settings/keys",
        docsUrl = "https://platform.claude.com/docs/en/api/models/list",
        requiresApiKey = true,
        suggestedModels = listOf("claude-sonnet-5-5", "claude-opus-5-5", "claude-haiku-5-5"),
        isCloud = true,
        notes = "x-api-key + anthropic-version headers. GET /v1/models, POST /v1/messages.",
    )

    val GEMINI = ProviderPreset(
        id = ID_GEMINI,
        displayName = "Google Gemini",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        apiKeyUrl = "https://aistudio.google.com/apikey",
        docsUrl = "https://aistudio.google.com/docs/openai",
        requiresApiKey = true,
        suggestedModels = listOf("gemini-3.8-flash", "gemini-4-hydrogen"),
        isCloud = true,
        notes = "OpenAI-compatible layer; Bearer = Gemini API key. Listed ids carry a " +
            "`models/` prefix which is stripped. OAuth exists for the native API only " +
            "and needs the developer's own Google Cloud OAuth client.",
    )

    val DEEPSEEK = ProviderPreset(
        id = ID_DEEPSEEK,
        displayName = "DeepSeek",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://api.deepseek.com",
        apiKeyUrl = "https://platform.deepseek.com/api_keys",
        docsUrl = "https://api-docs.deepseek.com/",
        requiresApiKey = true,
        suggestedModels = listOf("deepseek-flash", "deepseek-v4-pro"),
        isCloud = true,
        notes = "Docs use the bare host; /v1/... is also served (both probed).",
    )

    val KIMI = ProviderPreset(
        id = ID_KIMI,
        displayName = "Kimi (Moonshot AI)",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://api.moonshot.ai/v1",
        apiKeyUrl = "https://platform.kimi.ai/console/api-keys",
        docsUrl = "https://platform.kimi.ai/docs/guide/start-using-kimi-api",
        requiresApiKey = true,
        suggestedModels = listOf("kimi-k3.1-pro", "kimi-k3.1-pro-highspeed"),
        isCloud = true,
        notes = "International platform is api.moonshot.ai; mainland-China accounts use " +
            "api.moonshot.cn (keys are not interchangeable) — edit the URL for those.",
    )

    val NVIDIA = ProviderPreset(
        id = ID_NVIDIA,
        displayName = "NVIDIA NIM",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://integrate.api.nvidia.com/v1",
        apiKeyUrl = "https://build.nvidia.com/settings/api-keys",
        docsUrl = "https://docs.api.nvidia.com/nim/reference/llm-apis",
        requiresApiKey = true,
        suggestedModels = listOf(
            "nvidia/nemotron-3-ultra-550b-a55b",
            "moonshotai/kimi-k3.1-pro",
            "nvidia/nemotron-3.5-lightning-30b-a3b",
        ),
        isCloud = true,
        notes = "build.nvidia.com keys start with nvapi-. GET /v1/models is public; chat needs the key.",
    )

    val OPENCODE = ProviderPreset(
        id = ID_OPENCODE,
        displayName = "OpenCode Zen",
        providerType = ProviderType.OPENAI,
        baseUrl = "https://opencode.ai/inference/openai/v1",
        apiKeyUrl = "https://opencode.ai/console",
        docsUrl = "https://opencode.ai/docs/zen/",
        requiresApiKey = true,
        suggestedModels = listOf("kimi-k3.1-pro", "deepseek-v4-pro", "glm-5.3", "qwen3.8-max"),
        isCloud = true,
        notes = "Gateway translates between APIs. Free-tier models only work inside the " +
            "OpenCode client; third-party apps need paid credits or OpenCode Go.",
    )

    val LM_STUDIO = ProviderPreset(
        id = ID_LM_STUDIO,
        displayName = "LM Studio",
        providerType = ProviderType.LM_STUDIO,
        baseUrl = "http://localhost:1234",
        apiKeyUrl = null,
        docsUrl = "https://lmstudio.ai/docs/developer",
        requiresApiKey = false,
        suggestedModels = emptyList(),
        isCloud = false,
    )

    val OLLAMA = ProviderPreset(
        id = ID_OLLAMA,
        displayName = "Ollama",
        providerType = ProviderType.OLLAMA,
        baseUrl = "http://localhost:11434",
        apiKeyUrl = null,
        docsUrl = "https://docs.ollama.com/api",
        requiresApiKey = false,
        suggestedModels = emptyList(),
        isCloud = false,
    )

    val CUSTOM = ProviderPreset(
        id = ID_CUSTOM,
        displayName = "Custom",
        providerType = ProviderType.CUSTOM,
        baseUrl = "",
        apiKeyUrl = null,
        docsUrl = null,
        requiresApiKey = false,
        suggestedModels = emptyList(),
        isCloud = false,
    )

    /** Cloud presets, in picker order. */
    val cloud: List<ProviderPreset> = listOf(OPENAI, ANTHROPIC, GEMINI, DEEPSEEK, KIMI, NVIDIA, OPENCODE)

    /** Self-hosted / local options, in picker order. */
    val local: List<ProviderPreset> = listOf(LM_STUDIO, OLLAMA, CUSTOM)

    val all: List<ProviderPreset> = local + cloud

    fun byId(id: String?): ProviderPreset? = all.firstOrNull { it.id == id }

    /**
     * Recover the preset of a saved endpoint (no DB column needed): a
     * cloud preset matches when the type agrees and the URL host equals
     * the preset host (`api.moonshot.cn` also maps to Kimi). Otherwise the
     * type picks the local option; OPENAI / ANTHROPIC on an unknown host
     * are LM Studio's compatible modes (historic form behaviour).
     */
    @Suppress("DEPRECATION")
    fun match(type: ProviderType, url: String): ProviderPreset {
        val host = hostOf(url)
        if (host != null) {
            cloud.firstOrNull { it.providerType == type && hostMatches(it, host) }?.let { return it }
        }
        return when (type) {
            ProviderType.OLLAMA -> OLLAMA
            ProviderType.CUSTOM -> CUSTOM
            ProviderType.LM_STUDIO, ProviderType.OPENAI, ProviderType.ANTHROPIC -> LM_STUDIO
            ProviderType.LOCAL, ProviderType.LITE_RT_LM -> CUSTOM
        }
    }

    /** True when [url] points at a known cloud preset host. */
    fun cloudPresetFor(type: ProviderType, url: String): ProviderPreset? {
        val host = hostOf(url) ?: return null
        return cloud.firstOrNull { it.providerType == type && hostMatches(it, host) }
    }

    /**
     * Model ids as the chat API expects them. Gemini's OpenAI-compatible
     * `/models` lists `models/<id>`; chat examples use the bare id.
     */
    fun normalizeListedModelId(baseUrl: String, id: String): String =
        if (hostOf(baseUrl) == GEMINI.host) id.removePrefix("models/") else id

    private fun hostMatches(preset: ProviderPreset, host: String): Boolean {
        val presetHost = preset.host ?: return false
        if (host == presetHost) return true
        return preset.id == ID_KIMI && host == "api.moonshot.cn"
    }

    internal fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
        return try {
            URI(withScheme).host?.lowercase()
        } catch (_: Exception) {
            null
        }
    }
}
