package com.warped.ui.huggingface

import android.content.Context
import com.google.common.truth.Truth.assertThat
import com.warped.data.local.download.ModelDownloadManager
import com.warped.data.remote.huggingface.HfGate
import com.warped.data.remote.huggingface.HfModelFile
import com.warped.data.remote.huggingface.HfRepoSummary
import com.warped.data.repository.HfResult
import com.warped.data.repository.HfSearchError
import com.warped.data.repository.HuggingFaceSearchRepository
import com.warped.data.repository.hfErrorForStatus
import com.warped.domain.repository.LocalModelRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HfSearchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val repository = mockk<HuggingFaceSearchRepository>()
    private val downloadManager = mockk<ModelDownloadManager>(relaxed = true)
    private val localRepo = mockk<LocalModelRepository>(relaxed = true)

    private val publicRepo = HfRepoSummary("org/public", 10, 1, "apache-2.0", HfGate.NONE, null)
    private val gatedRepo = HfRepoSummary("org/gated", 10, 1, "gemma", HfGate.MANUAL, null)
    private val file = HfModelFile("sub/model.litertlm", 584_417_280)

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        every { downloadManager.downloadStates } returns MutableStateFlow(emptyMap())
        every { localRepo.observeModels() } returns MutableStateFlow(emptyList())
        every { repository.cachedSearch(any()) } returns null
        coEvery { repository.search(any()) } returns HfResult.Ok(listOf(publicRepo, gatedRepo))
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = HfSearchViewModel(repository, downloadManager, localRepo, mockk<Context>(relaxed = true))

    @Test
    fun `gated repos cannot be downloaded`() {
        assertThat(canDownload(gatedRepo, file)).isFalse()
        assertThat(canDownload(gatedRepo.copy(gate = HfGate.AUTO), file)).isFalse()
        assertThat(canDownload(publicRepo, file)).isTrue()
        assertThat(canDownload(publicRepo, file.copy(sizeBytes = 0))).isFalse()

        val vm = viewModel()
        vm.startDownload(gatedRepo, file)
        verify(exactly = 0) { downloadManager.startDownload(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `public download goes through the existing pipeline with resolve url`() {
        val vm = viewModel()
        vm.startDownload(publicRepo, file)
        verify {
            downloadManager.startDownload(
                "org/public/sub/model.litertlm",
                "sub/model.litertlm",
                "https://huggingface.co/org/public/resolve/main/sub/model.litertlm",
                584_417_280,
                false,
            )
        }
    }

    @Test
    fun `typing is debounced into a single search`() = runTest(testDispatcher) {
        val vm = viewModel()
        advanceUntilIdle() // initial "" (top downloads)
        vm.onQueryChange("g")
        advanceTimeBy(100)
        vm.onQueryChange("ge")
        advanceTimeBy(100)
        vm.onQueryChange("gemma")
        advanceTimeBy(HF_SEARCH_DEBOUNCE_MS - 1)
        runCurrent()
        coVerify(exactly = 0) { repository.search("gemma") }
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.search("gemma") }
        coVerify(exactly = 0) { repository.search("ge") }
        assertThat(vm.state.value).isEqualTo(HfSearchUiState.Results(listOf(publicRepo, gatedRepo)))
    }

    @Test
    fun `offline error surfaces as friendly state and retry recovers`() = runTest(testDispatcher) {
        coEvery { repository.search(any()) } returns HfResult.Err(HfSearchError.Offline)
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.state.value).isEqualTo(HfSearchUiState.Error(HfSearchError.Offline))

        coEvery { repository.search(any()) } returns HfResult.Ok(emptyList())
        vm.retry()
        advanceUntilIdle()
        assertThat(vm.state.value).isEqualTo(HfSearchUiState.Empty)
    }

    @Test
    fun `expanding a repo loads its files once`() = runTest(testDispatcher) {
        coEvery { repository.listLitertlmFiles("org/public") } returns HfResult.Ok(listOf(file))
        val vm = viewModel()
        vm.toggleRepo("org/public")
        advanceUntilIdle()
        assertThat(vm.files.value["org/public"]).isEqualTo(HfFilesUiState.Loaded(listOf(file)))
        vm.toggleRepo("org/public") // collapse
        vm.toggleRepo("org/public") // re-expand: already loaded
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.listLitertlmFiles("org/public") }
        assertThat(vm.expandedRepo.value).isEqualTo("org/public")
    }

    @Test
    fun `http status mapping`() {
        assertThat(hfErrorForStatus(429)).isEqualTo(HfSearchError.RateLimited)
        assertThat(hfErrorForStatus(401)).isEqualTo(HfSearchError.NotFound)
        assertThat(hfErrorForStatus(404)).isEqualTo(HfSearchError.NotFound)
        assertThat(hfErrorForStatus(503)).isEqualTo(HfSearchError.Http(503))
    }
}
