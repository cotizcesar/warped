package com.warped.ui.imagine

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.warped.data.local.imagegen.ImageBundleDownloadWorker
import com.warped.data.local.imagegen.ImageBundles
import com.warped.data.local.imagegen.ImageGenerationEngine
import com.warped.data.local.imagegen.ImageQuality
import com.warped.data.local.imagegen.PromptSafety
import com.warped.data.local.preferences.AdvancedPreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject

data class ImagineUiState(
    val supported: Boolean = true,
    val installed: Boolean = false,
    val downloading: Boolean = false,
    val downloadDone: Long = 0,
    val downloadTotal: Long = ImageBundles.SD_TURBO.totalBytes,
    val downloadError: String? = null,
    val prompt: String = "",
    val seed: Long? = null,
    val quality: ImageQuality = ImageQuality.DEFAULT,
    val generating: Boolean = false,
    val progress: Float = 0f,
    val phase: String = "",
    val lastImage: File? = null,
    val lastSeed: Long? = null,
    val lastElapsedMs: Long? = null,
    val error: ImagineError? = null,
    val gallery: List<File> = emptyList(),
)

enum class ImagineError { BLOCKED_PROMPT, THERMAL, MEMORY, FAILED }

@HiltViewModel
class ImagineViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val engine: ImageGenerationEngine,
    private val advancedPreferences: AdvancedPreferences,
) : ViewModel() {

    private val workManager = WorkManager.getInstance(context)
    private val _ui = MutableStateFlow(ImagineUiState())
    val ui: StateFlow<ImagineUiState> = _ui.asStateFlow()

    init {
        _ui.update { it.copy(supported = engine.isDeviceSupported()) }
        refresh()
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(ImageBundleDownloadWorker.WORK_NAME).collect { infos ->
                val info = infos.firstOrNull() ?: return@collect
                val running = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
                _ui.update {
                    it.copy(
                        downloading = running,
                        downloadDone = info.progress.getLong(ImageBundleDownloadWorker.KEY_DONE, it.downloadDone),
                        downloadTotal = info.progress.getLong(ImageBundleDownloadWorker.KEY_TOTAL, it.downloadTotal),
                        downloadError = if (info.state == WorkInfo.State.FAILED)
                            info.outputData.getString(ImageBundleDownloadWorker.KEY_ERROR) ?: "error" else null,
                    )
                }
                if (info.state == WorkInfo.State.SUCCEEDED) refresh()
            }
        }
        viewModelScope.launch {
            advancedPreferences.imageQuality.collect { q ->
                _ui.update { it.copy(quality = q) }
            }
        }
        viewModelScope.launch {
            engine.state.collect { s ->
                if (s is ImageGenerationEngine.State.Running) {
                    val p = s.progress
                    _ui.update {
                        it.copy(
                            progress = if (p == null) 0f else p.index.toFloat() / p.total,
                            phase = p?.phase.orEmpty(),
                        )
                    }
                }
            }
        }
    }

    fun refreshGallery() = refresh()

    private fun refresh() {
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) { engine.isInstalled() }
            val gallery = withContext(Dispatchers.IO) {
                engine.outputDir.listFiles { f -> f.extension == "png" }?.sortedByDescending { it.lastModified() }?.take(60).orEmpty()
            }
            _ui.update { it.copy(installed = installed, gallery = gallery) }
        }
    }

    fun download() {
        val request = OneTimeWorkRequestBuilder<ImageBundleDownloadWorker>()
            .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(ImageBundleDownloadWorker.WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    fun cancelDownload() = workManager.cancelUniqueWork(ImageBundleDownloadWorker.WORK_NAME)

    fun setPrompt(text: String) = _ui.update { it.copy(prompt = text.take(MAX_PROMPT), error = null) }

    fun setSeed(seed: Long?) = _ui.update { it.copy(seed = seed) }

    fun setQuality(quality: ImageQuality) {
        _ui.update { it.copy(quality = quality) }
        viewModelScope.launch { advancedPreferences.setImageQuality(quality) }
    }

    fun generate() {
        val state = _ui.value
        if (state.generating || state.prompt.isBlank()) return
        if (PromptSafety.isBlocked(state.prompt)) {
            _ui.update { it.copy(error = ImagineError.BLOCKED_PROMPT) }
            return
        }
        val seed = state.seed ?: kotlin.random.Random.nextLong(0, Int.MAX_VALUE.toLong())
        _ui.update { it.copy(generating = true, error = null, progress = 0f) }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            try {
                val file = engine.generate(state.prompt.trim(), seed, quality = state.quality)
                _ui.update {
                    it.copy(lastImage = file, lastSeed = seed, lastElapsedMs = System.currentTimeMillis() - started)
                }
                refresh()
            } catch (e: java.util.concurrent.CancellationException) {
                Timber.d("ImageGen: cancelled")
            } catch (e: IllegalStateException) {
                _ui.update { it.copy(error = if (e.message == "THERMAL") ImagineError.THERMAL else ImagineError.FAILED) }
            } catch (e: OutOfMemoryError) {
                _ui.update { it.copy(error = ImagineError.MEMORY) }
            } catch (e: IllegalArgumentException) {
                if (e.message?.contains("requested cancel", ignoreCase = true) == true) {
                    Timber.d("ImageGen: LiteRT cancelled")
                } else {
                    Timber.e(e, "ImageGen: invalid arg")
                    _ui.update { it.copy(error = ImagineError.FAILED) }
                }
            } catch (e: Exception) {
                Timber.e(e, "ImageGen: failed")
                _ui.update { it.copy(error = ImagineError.FAILED) }
            } finally {
                _ui.update { it.copy(generating = false) }
            }
        }
    }

    fun cancelGeneration() = engine.cancel()

    fun open(file: File) = _ui.update { it.copy(lastImage = file, lastSeed = null, lastElapsedMs = null) }

    fun delete(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            file.delete()
            _ui.update { it.copy(lastImage = if (it.lastImage == file) null else it.lastImage) }
            refresh()
        }
    }

    private companion object { const val MAX_PROMPT = 500 }
}
