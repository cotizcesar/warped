package com.warped.ui.endpoints

import com.warped.data.remote.dto.LmStudioModelData
import com.warped.domain.model.ConnectionStatus
import com.warped.domain.model.Endpoint
import com.warped.domain.model.ProviderPresets

data class EndpointsUiState(
    val endpoints: List<Endpoint> = emptyList(),
    val isLoading: Boolean = false,
    val isFormVisible: Boolean = false,
    val editingEndpoint: Endpoint? = null,
    val formPresetId: String = ProviderPresets.ID_LM_STUDIO,
    val formName: String = "",
    val formUrl: String = "",
    val formApiType: String = "LM_STUDIO",
    val formLmStudioMode: String = "native",
    val formModelId: String = "",
    val formApiKey: String = "",
    val hasSavedApiKey: Boolean = false,
    val formFieldError: EndpointFormLogic.Error? = null,
    val formTest: EndpointFormTest = EndpointFormTest.Idle,
    val availableEndpointModels: List<String> = emptyList(),
    val availableEndpointModelsData: List<LmStudioModelData> = emptyList(),
    val isFetchingEndpointModels: Boolean = false,
    val testStatus: Map<Long, ConnectionStatus> = emptyMap(),
    val error: String? = null
)
