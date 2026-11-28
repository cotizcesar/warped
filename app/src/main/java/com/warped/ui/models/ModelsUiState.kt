package com.warped.ui.models

import com.warped.data.local.download.DownloadState
import com.warped.data.local.storage.StorageSnapshot
import com.warped.data.remote.dto.LmStudioModelData
import com.warped.domain.model.LocalModel
import com.warped.domain.model.Endpoint
data class ModelsUiState(
    val models: List<LocalModel> = emptyList(),
    val endpoints: List<Endpoint> = emptyList(),
    val activeDownloads: List<DownloadState> = emptyList(),
    val isLoading: Boolean = false,
    val isImporting: Boolean = false,
    val importProgress: Float = 0f,
    val importedBytes: Long = 0L,
    /** -1 when the picked file's size is unknown (indeterminate progress). */
    val importTotalBytes: Long = -1L,
    /** Null until the first storage measurement lands. */
    val storage: StorageSnapshot? = null,
    val sortBySize: Boolean = false,
    val isCleaningStorage: Boolean = false,
    /** One-shot informational snackbar copy (success/cancel), cleared once shown. */
    val message: String? = null,
    val isEndpointFormVisible: Boolean = false,
    val isEditingEndpoint: Boolean = false,
    val editingEndpoint: Endpoint? = null,
    val formPresetId: String = com.warped.domain.model.ProviderPresets.ID_LM_STUDIO,
    val formFieldError: com.warped.ui.endpoints.EndpointFormLogic.Error? = null,
    val formTest: com.warped.ui.endpoints.EndpointFormTest = com.warped.ui.endpoints.EndpointFormTest.Idle,
    val formName: String = "",
    val formUrl: String = "",
    val formApiType: String = "LM_STUDIO",
    val formLmStudioMode: String = "native",
    val formModelId: String = "",
    val formApiKey: String = "",
    val hasSavedApiKey: Boolean = false,
    val error: String? = null,
    val availableEndpointModels: List<String> = emptyList(),
    val availableEndpointModelsData: List<LmStudioModelData> = emptyList(),
    val isFetchingEndpointModels: Boolean = false
)
