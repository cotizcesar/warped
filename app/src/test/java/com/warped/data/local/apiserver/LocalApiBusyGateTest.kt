package com.warped.data.local.apiserver

import android.content.Context
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.warped.data.grounding.DuckDuckGoSearchRepository
import com.warped.data.grounding.MultiUrlFetcher
import com.warped.data.grounding.WebPageFetcher
import com.warped.data.local.generation.GenerationKeepAlive
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.LiteRTLmProvider
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.llm.LlmModelHelper
import com.warped.domain.model.ActiveModelSelection
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.LocalSelection
import com.warped.domain.model.Role
import com.warped.domain.model.StreamToken
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** Busy handling between the Local API server and the in-app chat. */
class LocalApiBusyGateTest {

    private fun engineManager() = EngineManager(
        liteRTLmEngine = mockk(),
        backendDetector = mockk(),
        context = mockk<Context>(),
        cacheManager = mockk(),
        allowlist = mockk(),
    )

    @Test
    fun `API gate is exclusive and refuses while an in-app generation runs`() {
        val manager = engineManager()
        assertThat(manager.tryBeginApiGeneration()).isTrue()
        assertThat(manager.isApiGenerationActive()).isTrue()
        assertThat(manager.tryBeginApiGeneration()).isFalse()
        manager.endApiGeneration()
        assertThat(manager.isApiGenerationActive()).isFalse()

        manager.beginGeneration()
        assertThat(manager.isGenerating()).isTrue()
        assertThat(manager.tryBeginApiGeneration()).isFalse()
        assertThat(manager.isApiGenerationActive()).isFalse()
        manager.endGeneration()
        assertThat(manager.tryBeginApiGeneration()).isTrue()
    }

    @Test
    fun `backend refuses while the in-app keep-alive is active`() {
        val manager = engineManager()
        val keepAlive = mockk<GenerationKeepAlive>()
        every { keepAlive.isActive } returns true
        val selection = mockk<ActiveModelSelection>()
        every { selection.localSelection } returns MutableStateFlow(LocalSelection(modelId = "/m/gemma.litertlm"))
        val backend = LocalModelApiBackend(mockk<LlmModelHelper>(), manager, selection, keepAlive)

        assertThat(backend.currentModelId()).isEqualTo("gemma.litertlm")
        assertThat(backend.tryAcquire()).isFalse()
        assertThat(manager.isApiGenerationActive()).isFalse()

        every { keepAlive.isActive } returns false
        assertThat(backend.tryAcquire()).isTrue()
        backend.release()
        assertThat(manager.isApiGenerationActive()).isFalse()
    }

    @Test
    fun `backend advertises no model for a non-engine selection`() {
        val selection = mockk<ActiveModelSelection>()
        every { selection.localSelection } returns MutableStateFlow(LocalSelection(modelId = null))
        val backend = LocalModelApiBackend(mockk(), engineManager(), selection, mockk())
        assertThat(backend.currentModelId()).isNull()
    }

    @Test
    fun `in-app turn backs off while an API request holds the engine`() = runTest {
        val manager = engineManager()
        val provider = LiteRTLmProvider(
            engineManager = manager,
            inputSanitizer = mockk(),
            activeModelSelection = mockk<ActiveModelSelection>(),
            ddg = mockk<DuckDuckGoSearchRepository>(),
            multiUrlFetcher = mockk<MultiUrlFetcher>(),
            webPageFetcher = mockk<WebPageFetcher>(),
            allowlist = mockk<ModelAllowlistRepository>(),
            advancedPreferences = mockk<AdvancedPreferences>(),
        )
        assertThat(manager.tryBeginApiGeneration()).isTrue()
        val inApp = ChatRequest(
            messages = listOf(ChatMessage(role = Role.USER, content = "hi")),
            historyKey = "conversation-1:0",
        )
        provider.chat(inApp).test {
            assertThat(awaitItem()).isEqualTo(StreamToken.Error(LiteRTLmProvider.LOCAL_API_BUSY_MESSAGE))
            awaitComplete()
        }
        // The rejected turn released its generation marker.
        assertThat(manager.isGenerating()).isFalse()
    }
}
