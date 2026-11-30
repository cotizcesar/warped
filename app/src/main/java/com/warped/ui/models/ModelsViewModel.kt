package com.warped.ui.models

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.R
import com.warped.data.local.download.DownloadState
import com.warped.data.local.download.ModelDownloadManager
import com.warped.data.local.inference.MemoryChecker
import com.warped.data.local.inference.ImportFailure
import com.warped.data.local.inference.ModelImportException
import com.warped.data.local.inference.ModelImportManager
import com.warped.data.local.storage.ModelStorageManager
import com.warped.data.local.security.ApiKeyStore
import com.warped.data.local.inference.InputSanitizer
import com.warped.data.remote.provider.EndpointProbe
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.data.remote.provider.ProviderRouter
import com.warped.domain.model.ModelCapabilities
import com.warped.domain.model.ActiveModelSelection
import com.warped.domain.model.Endpoint
import com.warped.domain.model.LocalModel
import com.warped.domain.model.ProviderPresets
import com.warped.domain.model.ProviderType
import com.warped.ui.endpoints.EndpointFormActions
import com.warped.ui.endpoints.EndpointFormLogic
import com.warped.ui.endpoints.EndpointFormTest
import com.warped.domain.repository.ChatRepository
import com.warped.domain.repository.EndpointRepository
import com.warped.domain.repository.LocalModelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

import javax.inject.Inject
import timber.log.Timber

@HiltViewModel
class ModelsViewModel @Inject constructor(
    private val localModelRepository: LocalModelRepository,
    private val endpointRepository: EndpointRepository,
    private val activeModelSelection: ActiveModelSelection,
    private val modelImportManager: ModelImportManager,
    private val modelDownloadManager: ModelDownloadManager,
    private val memoryChecker: MemoryChecker,
    private val apiKeyStore: ApiKeyStore,
    private val providerRouter: ProviderRouter,
    private val inputSanitizer: InputSanitizer,
    private val allowlist: ModelAllowlistRepository,
    private val chatRepository: ChatRepository,
    private val modelStorageManager: ModelStorageManager,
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

    private val _uiState = MutableStateFlow(ModelsUiState())
    val uiState: StateFlow<ModelsUiState> = _uiState.asStateFlow()

    /**
     * Quick-task (activation-new-chat): id of the conversation freshly
     * created for an activation, consumed once by the screen for
     * navigation. Null when no activation navigation is pending.
     */
    private val _pendingChatId = MutableStateFlow<Long?>(null)
    val pendingChatId: StateFlow<Long?> = _pendingChatId.asStateFlow()

    /** Consume a delivered activation navigation (single-shot). */
    fun consumePendingChat() {
        _pendingChatId.value = null
    }

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        timber.log.Timber.e(throwable, "Unhandled coroutine exception")
    }

    init {
        viewModelScope.launch(coroutineExceptionHandler) {
            localModelRepository.observeModels().collect { models ->
                _uiState.update { it.copy(models = models) }
                refreshStorage()
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            endpointRepository.observeEndpoints().collect { endpoints ->
                _uiState.update { it.copy(endpoints = endpoints) }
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
                _uiState.update { it.copy(activeDownloads = active) }
            }
        }
        // Partial-download footprint changes as downloads start, pause or
        // finish — re-measure on those transitions (not on every progress tick).
        viewModelScope.launch(coroutineExceptionHandler) {
            modelDownloadManager.downloadStates
                .map { states -> states.mapValues { (_, s) -> s.isDownloading to s.isPaused } }
                .distinctUntilChanged()
                .collect { refreshStorage() }
        }
    }

    private var importJob: Job? = null
    private var storageJob: Job? = null

    /** Re-measure models / free space / partials / compiled cache off the main thread. */
    fun refreshStorage() {
        storageJob?.cancel()
        storageJob = viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val snapshot = modelStorageManager.snapshot(_uiState.value.models)
                _uiState.update { it.copy(storage = snapshot) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Models: storage snapshot failed")
            }
        }
    }

    fun toggleSortBySize() {
        _uiState.update { it.copy(sortBySize = !it.sortBySize) }
    }

    fun deletePartialDownloads() {
        if (_uiState.value.isImporting || _uiState.value.isCleaningStorage) return
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(isCleaningStorage = true) }
            try {
                val result = modelStorageManager.deletePartialDownloads(_uiState.value.models)
                _uiState.update {
                    it.copy(
                        message = context.getString(
                            R.string.storage_partials_deleted_fmt,
                            result.filesDeleted,
                            com.warped.ui.components.formatFileSize(result.bytesFreed)
                        )
                    )
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            } finally {
                _uiState.update { it.copy(isCleaningStorage = false) }
                refreshStorage()
            }
        }
    }

    fun clearCompiledCache() {
        if (_uiState.value.isCleaningStorage) return
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(isCleaningStorage = true) }
            try {
                modelStorageManager.clearCompiledCache()
                _uiState.update { it.copy(message = context.getString(R.string.storage_cache_cleared)) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            } finally {
                _uiState.update { it.copy(isCleaningStorage = false) }
                refreshStorage()
            }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun importModel(uri: Uri) {
        if (importJob?.isActive == true) return
        importJob = viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update {
                it.copy(isImporting = true, importProgress = 0f, importedBytes = 0L, importTotalBytes = -1L, error = null)
            }
            try {
                val result = modelImportManager.importFromUri(uri) { copied, total ->
                    _uiState.update {
                        it.copy(
                            importedBytes = copied,
                            importTotalBytes = total,
                            importProgress = if (total > 0) (copied.toFloat() / total).coerceIn(0f, 1f) else 0f
                        )
                    }
                }
                result.onSuccess { model ->
                    _uiState.update {
                        it.copy(
                            isImporting = false,
                            importProgress = 1f,
                            message = context.getString(R.string.import_done_fmt, model.name)
                        )
                    }
                }.onFailure { e ->
                    _uiState.update { it.copy(isImporting = false, error = importErrorMessage(e)) }
                }
            } finally {
                // Cancellation lands here too: the manager already removed the partial copy.
                _uiState.update { it.copy(isImporting = false) }
                refreshStorage()
            }
        }
    }

    /** Abort an in-flight import; the partial copy is deleted by the manager. */
    fun cancelImport() {
        importJob?.cancel()
        importJob = null
        _uiState.update { it.copy(isImporting = false, message = context.getString(R.string.import_cancelled)) }
    }

    private fun importErrorMessage(e: Throwable): String {
        val failure = (e as? ModelImportException)?.failure
            ?: return context.getString(R.string.import_err_copy_fmt, e.message.orEmpty())
        return when (failure) {
            ImportFailure.UnreadableSource -> context.getString(R.string.import_err_unreadable)
            ImportFailure.EmptyFile -> context.getString(R.string.import_err_empty)
            is ImportFailure.UnsupportedExtension ->
                context.getString(R.string.import_err_extension_fmt, failure.fileName)
            is ImportFailure.InsufficientSpace -> context.getString(
                R.string.import_err_space_fmt,
                com.warped.ui.components.formatFileSize(failure.requiredBytes),
                com.warped.ui.components.formatFileSize(failure.availableBytes)
            )
            is ImportFailure.AlreadyImported ->
                context.getString(R.string.import_err_already_fmt, failure.fileName)
            is ImportFailure.FileExists ->
                context.getString(R.string.import_err_exists_fmt, failure.fileName)
            is ImportFailure.CopyFailed ->
                context.getString(R.string.import_err_copy_fmt, failure.cause?.message.orEmpty())
        }
    }

    fun deleteModel(model: LocalModel) {
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                if (activeModelSelection.localSelection.value.modelId == model.filePath) {
                    activeModelSelection.disconnectLocal()
                }
                modelImportManager.deleteModel(model)
                // Drop the completed download record too, or the catalog
                // keeps showing a ghost "downloaded" card off the stale
                // in-memory state (file + DB row are already gone).
                modelDownloadManager.forgetDownloadsForFile(model.filePath.substringAfterLast("/"))
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun useLocalModel(model: LocalModel) {
        // Lazy load: mark pending only — the engine mounts on the first
        // send, never on activation.
        activeModelSelection.selectLocalPending(model.filePath)
        viewModelScope.launch(coroutineExceptionHandler) {
            openBoundChat(
                providerType = ProviderType.LITE_RT_LM,
                modelId = model.filePath,
                endpointId = 0L,
            )
        }
    }

    private fun LocalModel.isLiteRtLm(): Boolean =
        modelFormat.equals("LITERTLM", ignoreCase = true) ||
            modelFormat.equals("GGUF", ignoreCase = true) ||
            filePath.endsWith(".litertlm", ignoreCase = true) ||
            filePath.endsWith(".gguf", ignoreCase = true)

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
        _uiState.update { it.copy(isEndpointFormVisible = false, formApiKey = "", error = null) }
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

    private fun validateForm(state: ModelsUiState, requireModel: Boolean): Boolean {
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
                    Endpoint(
                        name = state.formName.trim(),
                        url = url,
                        apiType = resolvedApiType,
                        modelId = state.formModelId.trim(),
                    )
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
        val hasKey = apiKeyStore.getKey(endpoint.id)?.let { key ->
            key.fill('0')
            true
        } ?: false
        val fields = EndpointFormLogic.fieldsForEdit(endpoint)
        _uiState.update {
            it.copy(
                isEditingEndpoint = true,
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

    fun deleteEndpoint(endpoint: Endpoint) {
        _uiState.update { it.copy(endpoints = it.endpoints.filter { e -> e.id != endpoint.id }) }
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                endpointRepository.deleteEndpoint(endpoint.id)
                // If this endpoint was the active selection, clear it from chat
                val remote = activeModelSelection.remoteSelection.value
                if (remote.modelId == endpoint.modelId && remote.endpointId == endpoint.id) {
                    activeModelSelection.clearRemote()
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun saveEndpointEdit() {
        val state = _uiState.value
        if (!validateForm(state, requireModel = false)) return
        val url = EndpointFormLogic.normalizeUrl(state.formUrl)
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val resolvedApiType = EndpointFormLogic.resolveApiType(state.formApiType, state.formLmStudioMode)
                val endpoint = Endpoint(
                    id = state.editingEndpoint?.id ?: 0,
                    name = state.formName.trim(),
                    url = url,
                    apiType = resolvedApiType,
                    modelId = state.formModelId.trim().ifBlank { null },
                    isActive = state.editingEndpoint?.isActive ?: false
                )
                val savedId = endpointRepository.saveEndpoint(endpoint)
                if (state.formApiKey.isNotBlank()) {
                    apiKeyStore.storeKey(savedId, state.formApiKey.trim().toCharArray())
                }
                _uiState.update { it.copy(isEditingEndpoint = false, formApiKey = "", error = null) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun cancelEndpointEdit() {
        _uiState.update { it.copy(isEditingEndpoint = false, formApiKey = "", error = null) }
    }

    fun useEndpoint(endpoint: Endpoint) {
        val modelId = endpoint.modelId ?: return
        activeModelSelection.selectRemote(modelId, endpoint.apiType, endpoint.id)
        viewModelScope.launch(coroutineExceptionHandler) {
            endpointRepository.activateEndpoint(endpoint.id)
            fetchEndpointModels(endpoint)
            openBoundChat(
                providerType = endpoint.apiType,
                modelId = modelId,
                endpointId = endpoint.id,
            )
        }
    }

    /**
     * Quick-task (activation-new-chat): activation opens a NEW chat bound
     * to the activated model. The existing connect/activate logic above is
     * untouched; this only appends a fresh conversation row carrying the
     * activated binding. Previous conversations keep their rows and
     * bindings (no delete, no rebind, no message move). The row is titled
     * "New Chat" until the first send retitles it (see
     * `ChatViewModel.ensureConversation`).
     */
    private suspend fun openBoundChat(
        providerType: ProviderType,
        modelId: String,
        endpointId: Long,
    ) {
        try {
            val id = chatRepository.createConversation(
                title = context.getString(R.string.new_chat),
                providerType = providerType,
                modelId = modelId,
                endpointId = endpointId,
            )
            activeModelSelection.saveLastConversation(id)
            _pendingChatId.value = id
        } catch (e: Exception) {
            Timber.e(e, "Models: activation chat creation failed")
            _uiState.update { it.copy(error = e.message) }
        }
    }

    fun fetchEndpointModels() {
        val state = _uiState.value
        if (state.formUrl.isBlank()) {
            _uiState.update { it.copy(formFieldError = EndpointFormLogic.Error.URL_REQUIRED) }
            return
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(isFetchingEndpointModels = true, availableEndpointModels = emptyList(), availableEndpointModelsData = emptyList()) }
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

    /** Form "Test connection" with the typed (or saved) key. */
    fun testEndpointFormConnection() {
        val state = _uiState.value
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(formTest = EndpointFormTest.Running) }
            val result = EndpointFormActions.testConnection(
                endpointProbe, state.formUrl, state.formApiType, state.formApiKey, state.editingEndpoint?.id,
            )
            _uiState.update { it.copy(formTest = result) }
        }
    }

    private suspend fun fetchEndpointModels(endpoint: Endpoint) {
        val modelId = endpoint.modelId ?: return
        _uiState.update { it.copy(isFetchingEndpointModels = true) }
        try {
            val provider = providerRouter.resolve(endpoint, modelId)
            val result = provider.listModels()
            result.onSuccess { models ->
                _uiState.update { it.copy(availableEndpointModels = models.map { it.id }, isFetchingEndpointModels = false) }
            }.onFailure { e ->
                _uiState.update { it.copy(isFetchingEndpointModels = false, error = "Failed to fetch models: ${e.message}") }
            }
        } catch (e: Exception) {
            _uiState.update { it.copy(isFetchingEndpointModels = false, error = e.message) }
        }
    }

    fun canLoadModel(modelSizeBytes: Long): Boolean = memoryChecker.canLoadModel(modelSizeBytes)
    fun shouldWarnAboutMemory(modelSizeBytes: Long): Boolean {
        return memoryChecker.shouldWarn(modelSizeBytes)
    }

    fun cancelDownload(modelId: String) {
        modelDownloadManager.cancelDownload(modelId)
    }

    // Quick-task (download-pause): Models-screen pause/resume exposure,
    // mirroring CatalogViewModel — same manager APIs, same id semantics.
    fun pauseDownload(modelId: String) {
        modelDownloadManager.pauseDownload(modelId)
    }

    fun resumeDownload(modelId: String) {
        modelDownloadManager.resumeDownload(modelId)
    }

    /**
     * Phase 60-02 (API-04): retry after a platform stop. Delegates to the
     * checkpoint resume path; the surfaced stop-reason copy that motivated
     * the tap is cleared once the retry enqueues. The copy itself is English
     * UI text — safe to log (no tokens, URLs, or headers).
     */
    fun retryDownload(modelId: String) {
        val stopReasonCopy = _uiState.value.activeDownloads
            .find { it.modelId == modelId }?.stopReasonCopy
        Timber.d("Models: retry requested — modelId=%s stopReasonCopy=%s", modelId, stopReasonCopy)
        modelDownloadManager.resumeDownload(modelId)
    }

    fun deleteIncompleteDownload(download: DownloadState) {
        modelDownloadManager.deleteIncompleteDownload(download.modelId, download.fileName)
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }
}
