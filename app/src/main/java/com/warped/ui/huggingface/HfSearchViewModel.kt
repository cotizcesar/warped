package com.warped.ui.huggingface

import android.app.ActivityManager
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.local.download.DownloadState
import com.warped.data.local.download.ModelDownloadManager
import com.warped.data.remote.huggingface.HfModelFile
import com.warped.data.remote.huggingface.HfRepoSummary
import com.warped.data.remote.huggingface.hfResolveUrl
import com.warped.data.repository.HfResult
import com.warped.data.repository.HfSearchError
import com.warped.data.repository.HuggingFaceSearchRepository
import com.warped.domain.model.DeviceFit
import com.warped.domain.model.deviceFitFor
import com.warped.domain.repository.LocalModelRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Search list state. */
sealed interface HfSearchUiState {
    data object Loading : HfSearchUiState
    data class Results(val repos: List<HfRepoSummary>) : HfSearchUiState
    data object Empty : HfSearchUiState
    data class Error(val error: HfSearchError) : HfSearchUiState
}

/** File list state for an expanded repo. */
sealed interface HfFilesUiState {
    data object Loading : HfFilesUiState
    data class Loaded(val files: List<HfModelFile>) : HfFilesUiState
    data class Error(val error: HfSearchError) : HfFilesUiState
}

/** Search debounce (ms) — one request per pause in typing. */
const val HF_SEARCH_DEBOUNCE_MS = 400L

/** Download id shared with the worker; same `{repo}/{file}` shape as catalog downloads. */
fun hfDownloadId(repoId: String, file: HfModelFile): String = "$repoId/${file.path}"

/** Gated repos cannot be fetched without a token, which the pipeline never sends. */
fun canDownload(repo: HfRepoSummary, file: HfModelFile): Boolean =
    !repo.isGated && file.sizeBytes > 0

/**
 * "Search Hugging Face" tab: public Hub search for LiteRT-LM repos outside
 * the curated catalog. Downloads reuse [ModelDownloadManager] exactly like
 * catalog entries (the worker registers the file in the models table).
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class HfSearchViewModel @Inject constructor(
    private val repository: HuggingFaceSearchRepository,
    private val downloadManager: ModelDownloadManager,
    localModelRepository: LocalModelRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _state = MutableStateFlow<HfSearchUiState>(HfSearchUiState.Loading)
    val state: StateFlow<HfSearchUiState> = _state.asStateFlow()

    private val _expandedRepo = MutableStateFlow<String?>(null)
    val expandedRepo: StateFlow<String?> = _expandedRepo.asStateFlow()

    private val _files = MutableStateFlow<Map<String, HfFilesUiState>>(emptyMap())
    val files: StateFlow<Map<String, HfFilesUiState>> = _files.asStateFlow()

    val downloadStates: StateFlow<Map<String, DownloadState>> =
        downloadManager.downloadStates.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    val downloadedFileNames: StateFlow<Set<String>> =
        localModelRepository.observeModels()
            .map { models -> models.map { it.filePath.substringAfterLast('/') }.toSet() }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val deviceTotalBytes: Long by lazy {
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
        }.getOrDefault(0L)
    }

    private var retryJob: Job? = null

    init {
        viewModelScope.launch {
            _query
                .map { it.trim() }
                .distinctUntilChanged()
                .debounce { q -> if (repository.cachedSearch(q) != null) 0L else HF_SEARCH_DEBOUNCE_MS }
                .collectLatest { q -> runSearch(q) }
        }
    }

    fun onQueryChange(value: String) {
        _query.value = value
    }

    fun retry() {
        retryJob?.cancel()
        retryJob = viewModelScope.launch { runSearch(_query.value.trim()) }
    }

    private suspend fun runSearch(q: String) {
        _state.value = repository.cachedSearch(q)?.let(::resultsState) ?: HfSearchUiState.Loading
        _state.value = when (val result = repository.search(q)) {
            is HfResult.Ok -> resultsState(result.value)
            is HfResult.Err -> HfSearchUiState.Error(result.error)
        }
    }

    private fun resultsState(repos: List<HfRepoSummary>): HfSearchUiState =
        if (repos.isEmpty()) HfSearchUiState.Empty else HfSearchUiState.Results(repos)

    /** Toggle a repo card; loads its `.litertlm` file list on first expand. */
    fun toggleRepo(repoId: String) {
        val opening = _expandedRepo.value != repoId
        _expandedRepo.value = if (opening) repoId else null
        if (opening && _files.value[repoId] !is HfFilesUiState.Loaded) loadFiles(repoId)
    }

    fun loadFiles(repoId: String) {
        _files.update { it + (repoId to HfFilesUiState.Loading) }
        viewModelScope.launch {
            val next = when (val result = repository.listLitertlmFiles(repoId)) {
                is HfResult.Ok -> HfFilesUiState.Loaded(result.value)
                is HfResult.Err -> HfFilesUiState.Error(result.error)
            }
            _files.update { it + (repoId to next) }
        }
    }

    fun fitFor(file: HfModelFile): DeviceFit = deviceFitFor(file.sizeBytes, deviceTotalBytes)

    fun startDownload(repo: HfRepoSummary, file: HfModelFile) {
        if (!canDownload(repo, file)) return
        downloadManager.startDownload(
            modelId = hfDownloadId(repo.id, file),
            fileName = file.path,
            fileUrl = hfResolveUrl(repo.id, file.path),
            fileSizeBytes = file.sizeBytes,
            isGated = false,
        )
    }

    fun cancelDownload(downloadId: String) = downloadManager.cancelDownload(downloadId)
    fun pauseDownload(downloadId: String) = downloadManager.pauseDownload(downloadId)
    fun resumeDownload(downloadId: String) = downloadManager.resumeDownload(downloadId)
}
