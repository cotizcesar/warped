package com.warped.ui.endpoints

import com.warped.domain.model.Endpoint
import com.warped.domain.model.ProviderPreset
import com.warped.domain.model.ProviderPresets
import com.warped.domain.model.ProviderType
import java.net.URI

/**
 * Pure, shared endpoint-form rules used by every screen that hosts
 * `EndpointForm` (Endpoints, Models, model selector). JVM unit-tested.
 */
object EndpointFormLogic {

    const val MODE_NATIVE = "native"
    const val MODE_OPENAI = "openai"
    const val MODE_ANTHROPIC = "anthropic"

    /** The subset of form fields a preset or an edit changes. */
    data class Fields(
        val presetId: String,
        val name: String,
        val url: String,
        val apiType: String,
        val lmStudioMode: String,
        val modelId: String,
    )

    enum class Error { NAME_REQUIRED, URL_REQUIRED, URL_INVALID, MODEL_REQUIRED, API_KEY_REQUIRED }

    /**
     * Apply [preset] over [current]: URL and type always follow the
     * preset; the name is replaced only when blank or still another
     * preset's default name; the model is kept when the provider is
     * unchanged, otherwise reset to the preset's first suggestion.
     */
    fun applyPreset(current: Fields, preset: ProviderPreset): Fields {
        val previous = ProviderPresets.byId(current.presetId)
        val nameIsDefault = current.name.isBlank() ||
            ProviderPresets.all.any { it.isCloud && it.displayName == current.name }
        val samePreset = previous?.id == preset.id
        return Fields(
            presetId = preset.id,
            name = if (nameIsDefault && preset.isCloud) preset.displayName else current.name,
            url = if (samePreset && current.url.isNotBlank()) current.url else preset.baseUrl,
            apiType = preset.providerType.name,
            lmStudioMode = if (preset.id == ProviderPresets.ID_LM_STUDIO) current.lmStudioMode else MODE_NATIVE,
            modelId = when {
                samePreset -> current.modelId
                else -> preset.suggestedModels.firstOrNull().orEmpty()
            },
        )
    }

    /** Form fields for editing a saved endpoint (preset inferred from type + host). */
    fun fieldsForEdit(endpoint: Endpoint): Fields {
        val preset = ProviderPresets.match(endpoint.apiType, endpoint.url)
        val isLmStudio = preset.id == ProviderPresets.ID_LM_STUDIO
        val mode = when {
            !isLmStudio -> MODE_NATIVE
            endpoint.apiType == ProviderType.OPENAI -> MODE_OPENAI
            endpoint.apiType == ProviderType.ANTHROPIC -> MODE_ANTHROPIC
            else -> MODE_NATIVE
        }
        return Fields(
            presetId = preset.id,
            name = endpoint.name,
            url = endpoint.url,
            apiType = if (isLmStudio) ProviderType.LM_STUDIO.name else preset.providerType.name,
            lmStudioMode = mode,
            modelId = endpoint.modelId.orEmpty(),
        )
    }

    /** Persisted type for the form's (apiType, LM Studio mode) pair. */
    fun resolveApiType(formApiType: String, lmStudioMode: String): ProviderType {
        if (formApiType == ProviderType.LM_STUDIO.name) {
            return when (lmStudioMode) {
                MODE_OPENAI -> ProviderType.OPENAI
                MODE_ANTHROPIC -> ProviderType.ANTHROPIC
                else -> ProviderType.LM_STUDIO
            }
        }
        return try {
            ProviderType.valueOf(formApiType)
        } catch (_: IllegalArgumentException) {
            ProviderType.CUSTOM
        }
    }

    /**
     * Type used to list models / test from the form. Honors [lmStudioMode] so
     * custom OpenAI-compatible or Anthropic-compatible servers probe their
     * actual `/v1/models` protocol instead of LM Studio's `/api/v1/models`.
     */
    fun probeApiType(
        formApiType: String,
        lmStudioMode: String = MODE_NATIVE,
    ): ProviderType = resolveApiType(formApiType, lmStudioMode)

    /** Adds `http://` when no scheme is given and a trailing `/`. */
    fun normalizeUrl(raw: String): String {
        var url = raw.trim()
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            url = "http://$url"
        }
        if (!url.endsWith("/")) url = "$url/"
        return url
    }

    fun isValidUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        // An explicit non-HTTP scheme (ftp://, ws://) is never valid.
        if ("://" in trimmed && !trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return false
        return try {
            val uri = URI(normalizeUrl(raw))
            val scheme = uri.scheme?.lowercase()
            !uri.host.isNullOrBlank() && (scheme == "http" || scheme == "https")
        } catch (_: Exception) {
            false
        }
    }

    /**
     * First blocking error, or null. [requireModel] is true where saving
     * also activates the endpoint (Models / selector screens).
     */
    fun validate(
        name: String,
        url: String,
        modelId: String,
        apiKey: String,
        hasSavedKey: Boolean,
        presetId: String,
        requireModel: Boolean,
    ): Error? {
        val preset = ProviderPresets.byId(presetId)
        return when {
            name.isBlank() -> Error.NAME_REQUIRED
            url.isBlank() -> Error.URL_REQUIRED
            !isValidUrl(url) -> Error.URL_INVALID
            requireModel && modelId.isBlank() -> Error.MODEL_REQUIRED
            preset?.requiresApiKey == true && apiKey.isBlank() && !hasSavedKey -> Error.API_KEY_REQUIRED
            else -> null
        }
    }
}
