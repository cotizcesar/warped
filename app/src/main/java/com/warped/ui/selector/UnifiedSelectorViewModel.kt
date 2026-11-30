package com.warped.ui.selector

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.R
import com.warped.data.local.download.DownloadState
import com.warped.data.local.download.ModelDownloadManager
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.InputSanitizer
import com.warped.data.local.inference.ModelImportManager
import com.warped.data.local.security.ApiKeyStore
import com.warped.data.remote.provider.EndpointProbe
import com.warped.ui.endpoints.EndpointFormActions
import com.warped.ui.endpoints.EndpointFormLogic
import com.warped.ui.endpoints.EndpointFormTest
import com.warped.data.remote.provider.ProviderRouter
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.model.*
import com.warped.domain.repository.EndpointRepository
import com.warped.domain.repository.LocalModelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class UnifiedSelectorViewModel @Inject constructor(
    private val localModelRepository: LocalModelRepository,
    private val endpointRepository: EndpointRepository,
    private val activeModelSelection: ActiveModelSelection,
    private val engineManager: EngineManager,
    private val modelImportManager: ModelImportManager,
    private val modelDownloadManager: ModelDownloadManager,
    private val providerRouter: ProviderRouter,
    private val apiKeyStore: ApiKeyStore,
    private val inputSanitizer: InputSanitizer,
    private val parameterStore: ParameterStore,
    private val allowlist: ModelAllowlistRepository,
    private val endpointProbe: EndpointProbe,
    @param:ApplicationContext private val context: Context
) : ViewModel() {

    /**
     * Effective capabilities for a downloaded model — delegates to the
     * allowlist (verified-only wins; Thinking is opt-in). See
     * [ModelAllowlistRepository.effectiveCapabilities].
     */
    fun effectiveCapabilities(model: LocalModel): ModelCapabilities =
        allowlist.effectiveCapabilities(model)

    private val _uiState = MutableStateFlow(UnifiedSelectorUiState())
    val uiState: StateFlow<UnifiedSelectorUiState> = _uiState.asStateFlow()

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Timber.e(throwable, "Unhandled coroutine exception in UnifiedSelectorVM")
    }

    init {
        viewModelScope.launch(coroutineExceptionHandler) {
            localModelRepository.observeModels().collect { models ->
                _uiState.update { it.copy(localModels = models) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            endpointRepository.observeEndpoints().collect { endpoints ->
                _uiState.update { it.copy(endpoints = endpoints) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            activeModelSelection.localSelection.collect { selection ->
                _uiState.update {
                    it.copy(
                        connectedLocalModelId = selection.modelId?.takeIf { selection.isConnected },
                        isLocalConnected = selection.isConnected
                    )
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            activeModelSelection.remoteSelection.collect { selection ->
                _uiState.update {
                    it.copy(
                        selectedRemoteModelId = selection.modelId,
                        selectedRemoteProvider = selection.providerType,
                        selectedRemoteEndpointId = selection.endpointId
                    )
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            modelDownloadManager.downloadStates.collect { states ->
                // A user-cancelled record is terminal-idle (partial file
                // deleted) — same rule as the catalog; it showed as a ghost
                // "Paused" card with nothing left to resume.
                val active = states.values.filter {
                    it.error != "Cancelled" && (it.isDownloading || it.isPaused || it.progress < 1f)
                }
                _uiState.update { it.copy(activeDownloads = active.toList()) }
            }
        }
        refreshActiveBackend()
    }

    fun disconnectLocal() {
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                withContext(Dispatchers.Default) {
                    engineManager.unloadCurrent()
                }
            } catch (e: Exception) {
                Timber.w(e, "UnifiedSelectorVM: unloadCurrent failed")
            }
            activeModelSelection.disconnectLocal()
            refreshActiveBackend()
        }
    }

    fun selectRemote(endpoint: Endpoint, onReady: (() -> Unit)? = null) {
        val modelId = endpoint.modelId ?: return
        // Single-selection invariant: switching to a remote endpoint unloads/clears any local model
        // so ChatViewModel routes to the remote endpoint instead of silently staying on local.
        if (activeModelSelection.localSelection.value.modelId != null) {
            runCatching { engineManager.unloadCurrent() }
            activeModelSelection.disconnectLocal()
        }
        activeModelSelection.selectRemote(modelId, endpoint.apiType, endpoint.id)
        viewModelScope.launch(coroutineExceptionHandler) {
            runCatching { endpointRepository.activateEndpoint(endpoint.id) }
            onReady?.invoke()
        }
    }

    fun selectLocalForChat(model: LocalModel) {
        activeModelSelection.clearRemote()
        activeModelSelection.selectLocalPending(model.filePath)
    }

    fun pauseDownload(modelId: String) {
        modelDownloadManager.pauseDownload(modelId)
    }

    fun resumeDownload(modelId: String) {
        modelDownloadManager.resumeDownload(modelId)
    }

    /**
     * Fetch models for the endpoint currently being configured in the form.
     * Uses a temp endpoint built from [SelectorFormState] fields, identical to
     * the [com.warped.ui.models.ModelsViewModel.fetchEndpointModels] flow.
     */
    fun fetchEndpointModels() {
        val state = _uiState.value
        if (state.formUrl.isBlank()) {
            _uiState.update { it.copy(formFieldError = EndpointFormLogic.Error.URL_REQUIRED) }
            return
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(isFetchingEndpointModels = true) }
            val result = EndpointFormActions.fetchModels(
                endpointProbe, context, state.formPresetId, state.formUrl, state.formApiType,
                state.formApiKey, state.editingEndpointId, state.formLmStudioMode,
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

    /** Form "Test connection" with the typed (or saved) key. */
    fun testEndpointFormConnection() {
        val state = _uiState.value
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(formTest = EndpointFormTest.Running) }
            val result = EndpointFormActions.testConnection(
                endpointProbe, state.formUrl, state.formApiType, state.formApiKey,
                state.editingEndpointId, state.formLmStudioMode,
            )
            _uiState.update { it.copy(formTest = result) }
        }
    }

    fun fetchEndpointModels(endpoint: Endpoint) {
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update {
                it.copy(
                    isFetchingModels = true,
                    fetchingEndpointId = endpoint.id,
                    endpointModelErrors = it.endpointModelErrors - endpoint.id
                )
            }
            try {
                // AnthropicProvider lists via GET /v1/models, which both the
                // Claude API (with the saved key) and LM Studio serve.
                val provider = providerRouter.resolve(endpoint, "fetch")
                val result = provider.listModels()
                result.onSuccess { models ->
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            fetchingEndpointId = null,
                            endpointModels = it.endpointModels + (endpoint.id to models)
                        )
                    }
                }.onFailure { e ->
                    _uiState.update {
                        it.copy(
                            isFetchingModels = false,
                            fetchingEndpointId = null,
                            endpointModelErrors = it.endpointModelErrors + (endpoint.id to "Failed to fetch: ${e.message}")
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isFetchingModels = false,
                        fetchingEndpointId = null,
                        endpointModelErrors = it.endpointModelErrors + (endpoint.id to (e.message ?: context.getString(R.string.error_unknown_short)))
                    )
                }
            }
        }
    }

    fun updateModelParameters(modelId: Long, parameters: GenerationParameters) {
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                localModelRepository.updateParameters(modelId, parameters)
                val activeId = activeModelSelection.localSelection.value.modelId
                if (activeId != null) {
                    val active = localModelRepository.getByFilePath(activeId)
                    if (active != null && active.id == modelId) {
                        parameterStore.update(parameters)
                    }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun deleteModel(model: LocalModel) {
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                if (activeModelSelection.localSelection.value.modelId == model.filePath ||
                    _uiState.value.connectedLocalModelId == model.filePath
                ) {
                    withContext(Dispatchers.IO) {
                        runCatching { engineManager.unloadNow() }
                    }
                    activeModelSelection.disconnectLocal()
                    refreshActiveBackend()
                }
                modelImportManager.deleteModel(model)
                // Same ghost-card guard as ModelsViewModel.deleteModel.
                modelDownloadManager.forgetDownloadsForFile(model.filePath.substringAfterLast("/"))
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun cancelDownload(modelId: String) {
        modelDownloadManager.cancelDownload(modelId)
    }

    fun deleteIncompleteDownload(download: DownloadState) {
        modelDownloadManager.deleteIncompleteDownload(download.modelId, download.fileName)
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun showEndpointForm() {
        _uiState.update {
            it.copy(
                isEndpointFormVisible = true,
                formPresetId = ProviderPresets.ID_LM_STUDIO,
                formName = "",
                formUrl = "",
                formApiType = ProviderType.LM_STUDIO.name,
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

    fun dismissEndpointForm() {
        _uiState.update {
            it.copy(
                isEndpointFormVisible = false,
                isEditingEndpoint = false,
                editingEndpointId = null,
                formApiKey = "",
                error = null,
            )
        }
    }

    fun updateEndpointField(field: String, value: String) {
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

    private fun validateForm(state: UnifiedSelectorUiState, requireModel: Boolean): Boolean {
        val invalid = EndpointFormLogic.validate(
            name = state.formName,
            url = state.formUrl,
            modelId = state.formModelId,
            apiKey = state.formApiKey,
            hasSavedKey = state.hasSavedApiKey,
            presetId = state.formPresetId,
            requireModel = requireModel,
        )
        if (invalid != null) _uiState.update { it.copy(formFieldError = invalid) }
        return invalid == null
    }

    fun saveEndpoint() {
        val state = _uiState.value
        if (!validateForm(state, requireModel = true)) return
        val url = EndpointFormLogic.normalizeUrl(state.formUrl)
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val resolvedApiType = EndpointFormLogic.resolveApiType(state.formApiType, state.formLmStudioMode)
                val savedId = endpointRepository.saveEndpoint(
                    Endpoint(name = state.formName.trim(), url = url, apiType = resolvedApiType, modelId = state.formModelId.trim())
                )
                if (state.formApiKey.isNotBlank()) {
                    apiKeyStore.storeKey(savedId, state.formApiKey.trim().toCharArray())
                }
                _uiState.update { it.copy(isEndpointFormVisible = false, formApiKey = "", error = null) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun editEndpoint(endpoint: Endpoint) {
        val fields = EndpointFormLogic.fieldsForEdit(endpoint)
        _uiState.update {
            it.copy(
                isEditingEndpoint = true,
                editingEndpointId = endpoint.id,
                formPresetId = fields.presetId,
                formName = fields.name,
                formUrl = fields.url,
                formApiType = fields.apiType,
                formLmStudioMode = fields.lmStudioMode,
                formModelId = fields.modelId,
                formApiKey = "",
                hasSavedApiKey = false,
                formFieldError = null,
                formTest = EndpointFormTest.Idle,
                availableEndpointModels = emptyList(),
                availableEndpointModelsData = emptyList(),
            )
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val hasKey = apiKeyStore.getKey(endpoint.id)?.let { key ->
                key.fill('0')
                true
            } ?: false
            _uiState.update { state ->
                if (state.editingEndpointId == endpoint.id) state.copy(hasSavedApiKey = hasKey) else state
            }
        }
    }

    fun saveEndpointEdit() {
        val state = _uiState.value
        if (!validateForm(state, requireModel = false)) return
        val url = EndpointFormLogic.normalizeUrl(state.formUrl)
        // Keep the active flag of the endpoint being edited (it used to be
        // reset to false on every edit, silently deactivating it).
        val wasActive = state.endpoints.firstOrNull { it.id == state.editingEndpointId }?.isActive ?: false
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val resolvedApiType = EndpointFormLogic.resolveApiType(state.formApiType, state.formLmStudioMode)
                val endpoint = Endpoint(
                    id = state.editingEndpointId ?: 0,
                    name = state.formName.trim(),
                    url = url,
                    apiType = resolvedApiType,
                    modelId = state.formModelId.trim().ifBlank { null },
                    isActive = wasActive
                )
                val savedId = endpointRepository.saveEndpoint(endpoint)
                if (state.formApiKey.isNotBlank()) {
                    apiKeyStore.storeKey(savedId, state.formApiKey.trim().toCharArray())
                }
                // Keep ActiveModelSelection in sync if the edited endpoint is currently active.
                if (activeModelSelection.remoteSelection.value.endpointId == savedId) {
                    val updatedModel = endpoint.modelId
                    if (updatedModel != null) {
                        activeModelSelection.selectRemote(updatedModel, resolvedApiType, savedId)
                    } else {
                        activeModelSelection.clearRemote()
                    }
                }
                _uiState.update { it.copy(isEditingEndpoint = false, editingEndpointId = null, formApiKey = "", error = null) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun cancelEndpointEdit() {
        _uiState.update { it.copy(isEditingEndpoint = false, editingEndpointId = null, formApiKey = "", error = null) }
    }

    fun deleteEndpoint(endpoint: Endpoint) {
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                endpointRepository.deleteEndpoint(endpoint.id)
                val remote = activeModelSelection.remoteSelection.value
                if (remote.endpointId == endpoint.id) {
                    activeModelSelection.clearRemote()
                }
                _uiState.update {
                    it.copy(endpointModels = it.endpointModels - endpoint.id)
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    private fun refreshActiveBackend() {
        val engine = engineManager.getActiveEngine()
        _uiState.update { it.copy(activeBackend = engine?.backend) }
    }
}
