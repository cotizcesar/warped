package com.warped.ui.endpoints

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.local.security.ApiKeyStore
import com.warped.data.remote.provider.EndpointProbe
import com.warped.data.remote.provider.ProviderRouter
import com.warped.domain.model.ConnectionStatus
import com.warped.domain.model.Endpoint
import com.warped.domain.model.ProviderPresets
import com.warped.domain.repository.EndpointRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class EndpointsViewModel @Inject constructor(
    private val endpointRepository: EndpointRepository,
    private val providerRouter: ProviderRouter,
    private val apiKeyStore: ApiKeyStore,
    private val endpointProbe: EndpointProbe,
    private val savedStateHandle: SavedStateHandle,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(EndpointsUiState())
    val uiState: StateFlow<EndpointsUiState> = _uiState.asStateFlow()

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        timber.log.Timber.e(throwable, "Unhandled coroutine exception")
    }

    init {
        viewModelScope.launch(coroutineExceptionHandler) {
            endpointRepository.observeEndpoints().collect { endpoints ->
                _uiState.update { it.copy(endpoints = endpoints) }
            }
        }
    }

    fun showAddForm() {
        _uiState.update {
            it.copy(
                isFormVisible = true,
                editingEndpoint = null,
                formPresetId = ProviderPresets.ID_LM_STUDIO,
                formName = "",
                formUrl = "",
                formApiType = ProviderPresets.LM_STUDIO.providerType.name,
                formLmStudioMode = EndpointFormLogic.MODE_NATIVE,
                formModelId = "",
                formApiKey = "",
                hasSavedApiKey = false,
                formFieldError = null,
                formTest = EndpointFormTest.Idle,
                availableEndpointModels = emptyList(),
                availableEndpointModelsData = emptyList(),
            )
        }
    }

    fun showEditForm(endpoint: Endpoint) {
        val hasKey = apiKeyStore.getKey(endpoint.id)?.let { key ->
            key.fill('0')
            true
        } ?: false
        val fields = EndpointFormLogic.fieldsForEdit(endpoint)
        _uiState.update {
            it.copy(
                isFormVisible = true,
                editingEndpoint = endpoint,
                formPresetId = fields.presetId,
                formName = fields.name,
                formUrl = fields.url,
                formApiType = fields.apiType,
                formLmStudioMode = fields.lmStudioMode,
                formModelId = fields.modelId,
                formApiKey = "",
                hasSavedApiKey = hasKey,
                formFieldError = null,
                formTest = EndpointFormTest.Idle,
                availableEndpointModels = emptyList(),
                availableEndpointModelsData = emptyList(),
            )
        }
    }

    fun saveEndpoint() {
        val state = _uiState.value
        val invalid = EndpointFormLogic.validate(
            name = state.formName,
            url = state.formUrl,
            modelId = state.formModelId,
            apiKey = state.formApiKey,
            hasSavedKey = state.hasSavedApiKey,
            presetId = state.formPresetId,
            requireModel = false,
        )
        if (invalid != null) {
            _uiState.update { it.copy(formFieldError = invalid) }
            return
        }
        val url = EndpointFormLogic.normalizeUrl(state.formUrl)
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val endpoint = Endpoint(
                    id = state.editingEndpoint?.id ?: 0,
                    name = state.formName.trim(),
                    url = url,
                    apiType = EndpointFormLogic.resolveApiType(state.formApiType, state.formLmStudioMode),
                    modelId = state.formModelId.trim().ifBlank { null },
                    isActive = state.editingEndpoint?.isActive ?: false
                )
                val savedId = endpointRepository.saveEndpoint(endpoint)
                if (state.formApiKey.isNotBlank()) {
                    apiKeyStore.storeKey(savedId, state.formApiKey.trim().toCharArray())
                }
                _uiState.update { it.copy(isFormVisible = false, formApiKey = "", error = null) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun deleteEndpoint(endpointId: Long) {
        _uiState.update { it.copy(endpoints = it.endpoints.filter { e -> e.id != endpointId }) }
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                endpointRepository.deleteEndpoint(endpointId)
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun testConnection(endpointId: Long) {
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(testStatus = it.testStatus + (endpointId to ConnectionStatus.Connecting)) }
            try {
                val endpoint = _uiState.value.endpoints.find { it.id == endpointId } ?: return@launch
                val provider = providerRouter.resolve(endpoint, "test")
                val result = provider.testConnection()
                _uiState.update {
                    it.copy(testStatus = it.testStatus + (endpointId to result.getOrElse { ConnectionStatus.Disconnected }))
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(testStatus = it.testStatus + (endpointId to ConnectionStatus.Disconnected)) }
            }
        }
    }

    /** Form "Fetch": lists models with the typed (or saved) key. */
    fun fetchFormModels() {
        val state = _uiState.value
        if (state.formUrl.isBlank()) {
            _uiState.update { it.copy(formFieldError = EndpointFormLogic.Error.URL_REQUIRED) }
            return
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(isFetchingEndpointModels = true) }
            val result = EndpointFormActions.fetchModels(
                endpointProbe, context, state.formPresetId, state.formUrl, state.formApiType,
                state.formApiKey, state.editingEndpoint?.id,
            )
            _uiState.update {
                it.copy(
                    availableEndpointModels = result.models,
                    availableEndpointModelsData = result.modelsData,
                    isFetchingEndpointModels = false,
                    error = result.error,
                )
            }
        }
    }

    /** Form "Test connection". */
    fun testFormConnection() {
        val state = _uiState.value
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(formTest = EndpointFormTest.Running) }
            val result = EndpointFormActions.testConnection(
                endpointProbe, state.formUrl, state.formApiType, state.formApiKey, state.editingEndpoint?.id,
            )
            _uiState.update { it.copy(formTest = result) }
        }
    }

    fun activateEndpoint(endpointId: Long) {
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                endpointRepository.activateEndpoint(endpointId)
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun dismissForm() {
        _uiState.update { it.copy(isFormVisible = false, formApiKey = "", error = null) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun updateFormField(field: String, value: String) {
        _uiState.update {
            val cleared = it.copy(formFieldError = null, formTest = EndpointFormTest.Idle)
            when (field) {
                "preset" -> {
                    val preset = ProviderPresets.byId(value) ?: return@update it
                    val f = EndpointFormLogic.applyPreset(
                        EndpointFormLogic.Fields(
                            it.formPresetId, it.formName, it.formUrl, it.formApiType, it.formLmStudioMode, it.formModelId,
                        ),
                        preset,
                    )
                    cleared.copy(
                        formPresetId = f.presetId,
                        formName = f.name,
                        formUrl = f.url,
                        formApiType = f.apiType,
                        formLmStudioMode = f.lmStudioMode,
                        formModelId = f.modelId,
                        availableEndpointModels = emptyList(),
                        availableEndpointModelsData = emptyList(),
                    )
                }
                "name" -> cleared.copy(formName = value)
                "url" -> cleared.copy(formUrl = value)
                "lmStudioMode" -> cleared.copy(formLmStudioMode = value)
                "modelId" -> cleared.copy(formModelId = value)
                "apiKey" -> cleared.copy(formApiKey = value)
                else -> it
            }
        }
    }
}
