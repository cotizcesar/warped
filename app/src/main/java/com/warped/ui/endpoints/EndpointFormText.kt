package com.warped.ui.endpoints

import android.content.Context
import androidx.annotation.StringRes
import com.warped.R
import com.warped.data.remote.provider.EndpointProbe
import com.warped.domain.model.ProviderPreset
import com.warped.domain.model.ProviderPresets

/** String-resource mapping for the endpoint form (shared by all hosts). */
object EndpointFormText {

    @StringRes
    fun errorRes(error: EndpointFormLogic.Error): Int = when (error) {
        EndpointFormLogic.Error.NAME_REQUIRED -> R.string.endpoint_error_name_required
        EndpointFormLogic.Error.URL_REQUIRED -> R.string.endpoint_error_url_required
        EndpointFormLogic.Error.URL_INVALID -> R.string.endpoint_error_url_invalid
        EndpointFormLogic.Error.MODEL_REQUIRED -> R.string.endpoint_error_model_required
        EndpointFormLogic.Error.API_KEY_REQUIRED -> R.string.endpoint_error_key_required
    }

    /** Localised explanation of a failed listing / connection test. */
    fun failureMessage(context: Context, failure: EndpointProbe.Failure, httpCode: Int?): String {
        val code = httpCode ?: 0
        return when (failure) {
            EndpointProbe.Failure.UNAUTHORIZED -> context.getString(R.string.endpoint_probe_unauthorized, code)
            EndpointProbe.Failure.NOT_FOUND -> context.getString(R.string.endpoint_probe_not_found)
            EndpointProbe.Failure.RATE_LIMITED -> context.getString(R.string.endpoint_probe_rate_limited)
            EndpointProbe.Failure.SERVER -> context.getString(R.string.endpoint_probe_server, code)
            EndpointProbe.Failure.HTTP -> context.getString(R.string.endpoint_probe_http, code)
            EndpointProbe.Failure.NETWORK -> context.getString(R.string.endpoint_probe_network)
            EndpointProbe.Failure.INVALID_URL -> context.getString(R.string.endpoint_error_url_invalid)
        }
    }

    /** Short localised subtitle for local options; cloud rows show their host. */
    @StringRes
    fun localDescriptionRes(preset: ProviderPreset): Int? = when (preset.id) {
        ProviderPresets.ID_LM_STUDIO -> R.string.endpoint_preset_desc_lm_studio
        ProviderPresets.ID_OLLAMA -> R.string.endpoint_preset_desc_ollama
        ProviderPresets.ID_CUSTOM -> R.string.endpoint_preset_desc_custom
        else -> null
    }

    /** Optional provider-specific tip shown under the URL field. */
    @StringRes
    fun hintRes(preset: ProviderPreset): Int? = when (preset.id) {
        ProviderPresets.ID_KIMI -> R.string.endpoint_hint_kimi
        ProviderPresets.ID_OPENCODE -> R.string.endpoint_hint_opencode
        ProviderPresets.ID_NVIDIA -> R.string.endpoint_hint_nvidia
        ProviderPresets.ID_GEMINI -> R.string.endpoint_hint_gemini
        else -> null
    }

    /** Localised name: brand names verbatim, "Custom" translated. */
    @StringRes
    fun nameRes(preset: ProviderPreset): Int? = when (preset.id) {
        ProviderPresets.ID_CUSTOM -> R.string.provider_custom
        else -> null
    }
}
