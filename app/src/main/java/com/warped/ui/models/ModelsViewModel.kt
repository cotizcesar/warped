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
import com.warped.data.remote.provider.LMStudioProvider
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.data.remote.provider.ProviderRouter
import com.warped.domain.model.ModelCapabilities
import com.warped.domain.model.ActiveModelSelection
import com.warped.domain.model.Endpoint
import com.warped.domain.model.LocalModel
import com.warped.domain.model.ProviderType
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
        modelFormat.equals("LITERTLM", ignoreCase = true) || filePath.endsWith(".litertlm", ignoreCase = true)

    fun showEndpointForm() {
        _uiState.update {
            it.copy(
                isEndpointFormVisible = true,
                formName = "",
                formUrl = "",
                formApiType = "LM_STUDIO",
                formLmStudioMode = "native",
                formModelId = "",
                formApiKey = "",
                hasSavedApiKey = false
            )
        }
    }

    fun dismissEndpointForm() {
        _uiState.update { it.copy(isEndpointFormVisible = false, error = null) }
    }

    fun updateEndpointField(field: String, value: String) {
        _uiState.update {
            when (field) {
                "name" -> it.copy(formName = value)
                "url" -> it.copy(formUrl = value)
                "apiType" -> it.copy(
                    formApiType = value,
                    formLmStudioMode = if (value == ProviderType.LM_STUDIO.name) it.formLmStudioMode else "native"
                )
                "lmStudioMode" -> it.copy(formLmStudioMode = value)
                "modelId" -> it.copy(formModelId = value)
                "apiKey" -> it.copy(formApiKey = value)
                else -> it
            }
        }
    }

    fun saveEndpoint() {
        val state = _uiState.value
        if (state.formName.isBlank() || state.formUrl.isBlank() || state.formModelId.isBlank()) {
            _uiState.update { it.copy(error = context.getString(R.string.form_error_required_model)) }
            return
        }
        var url = state.formUrl
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://$url"
        }
        if (!url.endsWith("/")) {
            url = "$url/"
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val resolvedApiType = resolveApiType(state.formApiType, state.formLmStudioMode)
                val savedId = endpointRepository.saveEndpoint(
                    Endpoint(
                        name = state.formName,
                        url = url,
                        apiType = resolvedApiType,
                        modelId = state.formModelId,
                    )
                )
                if (state.formApiKey.isNotBlank()) {
                    apiKeyStore.storeKey(savedId, state.formApiKey.toCharArray())
                }
                _uiState.update { it.copy(isEndpointFormVisible = false, error = null) }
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
        val lmMode = when (endpoint.apiType) {
            ProviderType.LM_STUDIO -> "native"
            ProviderType.OPENAI -> "openai"
            ProviderType.ANTHROPIC -> "anthropic"
            else -> "native"
        }
        val displayApiType = if (endpoint.apiType == ProviderType.LM_STUDIO
            || endpoint.apiType == ProviderType.OPENAI
            || endpoint.apiType == ProviderType.ANTHROPIC) {
            "LM_STUDIO"
        } else {
            endpoint.apiType.name
        }
        _uiState.update {
            it.copy(
                isEditingEndpoint = true,
                editingEndpoint = endpoint,
                formName = endpoint.name,
                formUrl = endpoint.url,
                formApiType = displayApiType,
                formLmStudioMode = lmMode,
                formModelId = endpoint.modelId.orEmpty(),
                formApiKey = "",
                hasSavedApiKey = hasKey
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
        if (state.formName.isBlank() || state.formUrl.isBlank()) return
        var url = state.formUrl
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://$url"
        }
        if (!url.endsWith("/")) {
            url = "$url/"
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            try {
                val resolvedApiType = resolveApiType(state.formApiType, state.formLmStudioMode)
                val endpoint = Endpoint(
                    id = state.editingEndpoint?.id ?: 0,
                    name = state.formName,
                    url = url,
                    apiType = resolvedApiType,
                    modelId = state.formModelId.ifBlank { null },
                    isActive = state.editingEndpoint?.isActive ?: false
                )
                val savedId = endpointRepository.saveEndpoint(endpoint)
                if (state.formApiKey.isNotBlank()) {
                    apiKeyStore.storeKey(savedId, state.formApiKey.toCharArray())
                }
                _uiState.update { it.copy(isEditingEndpoint = false, error = null) }
            } catch (e: Exception) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun cancelEndpointEdit() {
        _uiState.update { it.copy(isEditingEndpoint = false, error = null) }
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
        var url = state.formUrl.ifBlank { return }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://$url"
        }
        if (!url.endsWith("/")) {
            url = "$url/"
        }
        val apiType = try { ProviderType.valueOf(state.formApiType) } catch (_: IllegalArgumentException) { ProviderType.CUSTOM }
        val tempEndpoint = Endpoint(id = 0, name = "temp", url = url, apiType = apiType, modelId = "fetch")
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(isFetchingEndpointModels = true, availableEndpointModels = emptyList(), availableEndpointModelsData = emptyList()) }
            try {
                val provider = if (apiType == ProviderType.ANTHROPIC) {
                    LMStudioProvider(baseUrl = url, modelId = "fetch", inputSanitizer = inputSanitizer)
                } else {
                    providerRouter.resolve(tempEndpoint, "fetch")
                }
                val result = provider.listModels()
                result.onSuccess { models ->
                    val lmData = com.warped.data.repository.LmStudioModelCache.lastData
                    _uiState.update {
                        it.copy(
                            availableEndpointModels = models.map { m -> m.id },
                            availableEndpointModelsData = lmData,
                            isFetchingEndpointModels = false
                        )
                    }
                }.onFailure { e ->
                    _uiState.update { it.copy(isFetchingEndpointModels = false, error = "Failed to fetch: ${e.message}") }
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(isFetchingEndpointModels = false, error = e.message) }
            }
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

    private fun resolveApiType(formApiType: String, lmStudioMode: String): ProviderType {
        if (formApiType == ProviderType.LM_STUDIO.name) {
            return when (lmStudioMode) {
                "openai" -> ProviderType.OPENAI
                "anthropic" -> ProviderType.ANTHROPIC
                else -> ProviderType.LM_STUDIO
            }
        }
        return try { ProviderType.valueOf(formApiType) } catch (_: IllegalArgumentException) { ProviderType.CUSTOM }
    }
}
