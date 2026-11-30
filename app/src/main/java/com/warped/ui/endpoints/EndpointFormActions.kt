package com.warped.ui.endpoints

import android.content.Context
import com.warped.R
import com.warped.data.remote.dto.LmStudioModelData
import com.warped.data.remote.provider.EndpointProbe
import com.warped.data.repository.LmStudioModelCache
import com.warped.domain.model.ProviderPresets
import com.warped.domain.model.ProviderType

/**
 * Fetch / Test connection for the endpoint form, shared by every host view
 * model (Endpoints, Models, model selector) so they behave identically.
 */
object EndpointFormActions {

    data class FetchResult(
        val models: List<String>,
        val modelsData: List<LmStudioModelData>,
        /** Localised message when listing failed (suggestions may still be offered). */
        val error: String?,
    )

    suspend fun fetchModels(
        probe: EndpointProbe,
        context: Context,
        presetId: String,
        rawUrl: String,
        formApiType: String,
        apiKey: String,
        editingEndpointId: Long?,
        lmStudioMode: String = EndpointFormLogic.MODE_NATIVE,
    ): FetchResult {
        val apiType = EndpointFormLogic.probeApiType(formApiType, lmStudioMode)
        val outcome = probe.listModels(EndpointFormLogic.normalizeUrl(rawUrl), apiType, apiKey, editingEndpointId)
        return when (outcome) {
            is EndpointProbe.Outcome.Success -> FetchResult(
                models = outcome.modelIds,
                // Capability badges only exist for LM Studio's native lister.
                modelsData = if (apiType == ProviderType.LM_STUDIO) LmStudioModelCache.lastData else emptyList(),
                error = null,
            )
            is EndpointProbe.Outcome.Error -> {
                val reason = EndpointFormText.failureMessage(context, outcome.failure, outcome.httpCode)
                val suggestions = ProviderPresets.byId(presetId)?.suggestedModels.orEmpty()
                FetchResult(
                    models = suggestions,
                    modelsData = emptyList(),
                    error = if (suggestions.isEmpty()) reason else context.getString(R.string.endpoint_models_suggested, reason),
                )
            }
        }
    }

    suspend fun testConnection(
        probe: EndpointProbe,
        rawUrl: String,
        formApiType: String,
        apiKey: String,
        editingEndpointId: Long?,
        lmStudioMode: String = EndpointFormLogic.MODE_NATIVE,
    ): EndpointFormTest {
        if (!EndpointFormLogic.isValidUrl(rawUrl)) {
            return EndpointFormTest.Failed(EndpointProbe.Failure.INVALID_URL)
        }
        val outcome = probe.listModels(
            EndpointFormLogic.normalizeUrl(rawUrl),
            EndpointFormLogic.probeApiType(formApiType, lmStudioMode),
            apiKey,
            editingEndpointId,
        )
        return EndpointFormTest.from(outcome)
    }
}
