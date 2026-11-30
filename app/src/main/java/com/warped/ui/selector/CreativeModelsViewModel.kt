package com.warped.ui.selector

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.warped.data.local.imagegen.ImageBundleDownloadWorker
import com.warped.data.local.imagegen.ImageBundles
import com.warped.data.local.imagegen.ImageGenerationEngine
import com.warped.data.local.musicgen.MusicBundleDownloadWorker
import com.warped.data.local.musicgen.MusicBundles
import com.warped.data.local.musicgen.MusicGenerationEngine
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.local.voicegen.VoiceBundleDownloadWorker
import com.warped.data.local.voicegen.VoiceBundles
import com.warped.data.local.voicegen.VoiceGenerationEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class CreativeModalityTab { IMAGE, VOICE, MUSIC }

data class CreativeDownloadProgress(
    val done: Long = 0L,
    val total: Long = 0L,
    val running: Boolean = false,
    val error: String? = null,
)

data class CreativeModelsUiState(
    val selectedTab: CreativeModalityTab = CreativeModalityTab.IMAGE,
    val installedImageIds: Set<String> = emptySet(),
    val installedVoiceIds: Set<String> = emptySet(),
    val installedMusicIds: Set<String> = emptySet(),
    val activeImageId: String = ImageBundles.SD_TURBO.id,
    val activeVoiceId: String = VoiceBundles.SUPERTONIC_2.id,
    val activeMusicId: String = MusicBundles.MUSICGEN_Q4.id,
    val downloads: Map<String, CreativeDownloadProgress> = emptyMap(),
)

/**
 * Manages downloads, active selection, and deletion for all 11 on-device
 * creative generative models (5 Image · 4 Voice · 2 Music).
 */
@HiltViewModel
class CreativeModelsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val imageEngine: ImageGenerationEngine,
    private val voiceEngine: VoiceGenerationEngine,
    private val musicEngine: MusicGenerationEngine,
    private val advancedPreferences: AdvancedPreferences,
) : ViewModel() {

    private val workManager = WorkManager.getInstance(context)
    private val _ui = MutableStateFlow(CreativeModelsUiState())
    val ui: StateFlow<CreativeModelsUiState> = _ui.asStateFlow()

    init {
        refreshInstalled()
        viewModelScope.launch {
            advancedPreferences.activeImageBundleId.collect { id ->
                _ui.update { it.copy(activeImageId = id) }
            }
        }
        viewModelScope.launch {
            advancedPreferences.activeVoiceBundleId.collect { id ->
                _ui.update { it.copy(activeVoiceId = id) }
            }
        }
        viewModelScope.launch {
            advancedPreferences.activeMusicBundleId.collect { id ->
                _ui.update { it.copy(activeMusicId = id) }
            }
        }
        observeAllDownloads()
    }

    fun selectTab(tab: CreativeModalityTab) {
        _ui.update { it.copy(selectedTab = tab) }
    }

    fun refreshInstalled() {
        viewModelScope.launch {
            val (img, voi, mus) = withContext(Dispatchers.IO) {
                Triple(
                    imageEngine.installedBundles().map { it.id }.toSet(),
                    voiceEngine.installedBundles().map { it.id }.toSet(),
                    musicEngine.installedBundles().map { it.id }.toSet(),
                )
            }
            _ui.update {
                it.copy(
                    installedImageIds = img,
                    installedVoiceIds = voi,
                    installedMusicIds = mus,
                )
            }
        }
    }

    fun selectActiveImage(bundleId: String) {
        viewModelScope.launch { advancedPreferences.setActiveImageBundleId(bundleId) }
    }

    fun selectActiveVoice(bundleId: String) {
        viewModelScope.launch { advancedPreferences.setActiveVoiceBundleId(bundleId) }
    }

    fun selectActiveMusic(bundleId: String) {
        viewModelScope.launch { advancedPreferences.setActiveMusicBundleId(bundleId) }
    }

    fun downloadImage(bundle: ImageBundles.Bundle) {
        val req = OneTimeWorkRequestBuilder<ImageBundleDownloadWorker>()
            .setInputData(workDataOf(ImageBundleDownloadWorker.KEY_BUNDLE_ID to bundle.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(ImageBundleDownloadWorker.workNameFor(bundle.id), ExistingWorkPolicy.KEEP, req)
    }

    fun cancelImage(bundle: ImageBundles.Bundle) {
        workManager.cancelUniqueWork(ImageBundleDownloadWorker.workNameFor(bundle.id))
    }

    fun deleteImage(bundle: ImageBundles.Bundle) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { imageEngine.deleteBundle(bundle) }
            refreshInstalled()
        }
    }

    fun downloadVoice(bundle: VoiceBundles.Bundle) {
        val req = OneTimeWorkRequestBuilder<VoiceBundleDownloadWorker>()
            .setInputData(workDataOf(VoiceBundleDownloadWorker.KEY_BUNDLE_ID to bundle.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(VoiceBundleDownloadWorker.workNameFor(bundle.id), ExistingWorkPolicy.KEEP, req)
    }

    fun cancelVoice(bundle: VoiceBundles.Bundle) {
        workManager.cancelUniqueWork(VoiceBundleDownloadWorker.workNameFor(bundle.id))
    }

    fun deleteVoice(bundle: VoiceBundles.Bundle) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { voiceEngine.deleteBundle(bundle) }
            refreshInstalled()
        }
    }

    fun downloadMusic(bundle: MusicBundles.Bundle) {
        val req = OneTimeWorkRequestBuilder<MusicBundleDownloadWorker>()
            .setInputData(workDataOf(MusicBundleDownloadWorker.KEY_BUNDLE_ID to bundle.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(MusicBundleDownloadWorker.workNameFor(bundle.id), ExistingWorkPolicy.KEEP, req)
    }

    fun cancelMusic(bundle: MusicBundles.Bundle) {
        workManager.cancelUniqueWork(MusicBundleDownloadWorker.workNameFor(bundle.id))
    }

    fun deleteMusic(bundle: MusicBundles.Bundle) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { musicEngine.deleteBundle(bundle) }
            refreshInstalled()
        }
    }

    private fun observeAllDownloads() {
        ImageBundles.ALL.forEach { b ->
            observeWork(
                bundleId = b.id,
                workName = ImageBundleDownloadWorker.workNameFor(b.id),
                totalBytes = b.totalBytes,
                doneKey = ImageBundleDownloadWorker.KEY_DONE,
                totalKey = ImageBundleDownloadWorker.KEY_TOTAL,
                errKey = ImageBundleDownloadWorker.KEY_ERROR,
            )
        }
        VoiceBundles.ALL.forEach { b ->
            observeWork(
                bundleId = b.id,
                workName = VoiceBundleDownloadWorker.workNameFor(b.id),
                totalBytes = b.totalBytes,
                doneKey = VoiceBundleDownloadWorker.KEY_DONE,
                totalKey = VoiceBundleDownloadWorker.KEY_TOTAL,
                errKey = VoiceBundleDownloadWorker.KEY_ERROR,
            )
        }
        MusicBundles.ALL.forEach { b ->
            observeWork(
                bundleId = b.id,
                workName = MusicBundleDownloadWorker.workNameFor(b.id),
                totalBytes = b.totalBytes,
                doneKey = MusicBundleDownloadWorker.KEY_DONE,
                totalKey = MusicBundleDownloadWorker.KEY_TOTAL,
                errKey = MusicBundleDownloadWorker.KEY_ERROR,
            )
        }
    }

    private fun observeWork(
        bundleId: String,
        workName: String,
        totalBytes: Long,
        doneKey: String,
        totalKey: String,
        errKey: String,
    ) {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(workName).collect { infos ->
                val info = infos.firstOrNull() ?: return@collect
                val running = info.state == WorkInfo.State.RUNNING || info.state == WorkInfo.State.ENQUEUED
                val done = info.progress.getLong(doneKey, 0L)
                val total = info.progress.getLong(totalKey, totalBytes)
                val err = if (info.state == WorkInfo.State.FAILED) info.outputData.getString(errKey) else null
                _ui.update { st ->
                    st.copy(
                        downloads = st.downloads + (bundleId to CreativeDownloadProgress(done, total, running, err))
                    )
                }
                if (info.state == WorkInfo.State.SUCCEEDED) {
                    refreshInstalled()
                }
            }
        }
    }
}
