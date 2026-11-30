package com.warped.data.agentic

import com.warped.data.local.inference.LlamaModelCapabilities
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.model.ProviderType

/**
 * Single source of truth for **"only tool-capable models call tools"**.
 *
 * Strict capability gating rules:
 * 1. **Catalogued local models (`.litertlm`, `.task`, `.gguf`)**: governed
 *    solely by their empirically verified `capabilities.supportsFunctionCalling`
 *    flag in `model_allowlist.json`. Unverified or weak models stay CLOSED.
 * 2. **User-imported / HF-searched `.gguf` models (unlisted)**: allowed ONLY
 *    when the loaded `llama.cpp` native Jinja chat template explicitly reports
 *    `supportsToolCalls == true` (via `common_chat_templates_get_caps`).
 * 3. **Unlisted `.litertlm` / `.task` models**: fail CLOSED (`false`), matching
 *    the verified-only LiteRT-LM rule.
 * 4. **Remote providers**: governed by [ToolCapabilityMatrix] (with 400
 *    rejection fallback + visible [com.warped.domain.model.StreamToken.ToolsUnsupported]
 *    banner when a specific remote model/server rejects `tools[]`).
 */
object ToolCapabilityResolver {

    fun localModelSupportsTools(
        modelPath: String?,
        allowlist: ModelAllowlistRepository,
        llamaCapabilities: LlamaModelCapabilities? = null,
    ): Boolean {
        val fileName = modelPath?.substringAfterLast("/")?.takeIf { it.isNotBlank() }
            ?: return false
        val entry = try {
            allowlist.findByModelFile(fileName)
        } catch (_: Exception) {
            null
        }
        if (entry != null) {
            return entry.capabilities.supportsFunctionCalling
        }
        // Unlisted GGUF: trust native Jinja template capabilities from llama.cpp
        if (fileName.endsWith(".gguf", ignoreCase = true)) {
            return llamaCapabilities?.supportsToolCalls == true
        }
        // Unlisted .litertlm / .task: fail closed
        return false
    }

    @Suppress("DEPRECATION")
    fun remoteProviderSupportsTools(providerType: ProviderType): Boolean {
        val mode = ToolCapabilityMatrix.modeFor(providerType)
        return ToolCapabilityMatrix.attemptsTools(mode) || mode == ToolMode.NATIVE_ANTHROPIC
    }
}
