package com.warped.ui.chat

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.google.common.truth.Truth.assertThat
import com.warped.R
import com.warped.data.local.imagegen.ImageGenerationEngine
import com.warped.data.local.imagegen.ImageQuality
import com.warped.data.local.inference.ActiveEngine
import com.warped.data.local.inference.EngineManager
import com.warped.data.local.inference.EngineType
import com.warped.data.local.inference.MemoryChecker
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.remote.provider.ProviderRouter
import com.warped.domain.llm.LlmModelHelper
import com.warped.domain.model.ActiveModelSelection
import com.warped.domain.model.LocalSelection
import com.warped.domain.model.ParameterStore
import com.warped.domain.model.ProviderType
import com.warped.domain.model.RemoteSelection
import com.warped.domain.model.StreamToken
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.repository.ChatRepository
import com.warped.domain.repository.EndpointRepository
import com.warped.domain.repository.LocalModelRepository
import com.warped.domain.review.ReviewHelper
import com.warped.ui.chat.voice.VoiceDictationManager
import com.warped.util.SpeechReader
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedChatImageHandsFreeTest {

    private val testDispatcher = StandardTestDispatcher()

    @TempDir
    lateinit var tempDir: File

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private data class Fixture(
        val vm: ChatViewModel,
        val helper: LlmModelHelper,
        val imageEngine: ImageGenerationEngine,
        val speechReader: SpeechReader,
        val speakingId: MutableStateFlow<String?>,
        val qualityFlow: MutableStateFlow<ImageQuality>,
        val advancedPreferences: AdvancedPreferences,
    )

    private fun buildFixture(
        imageInstalled: Boolean = true,
    ): Fixture {
        val modelPath = File(tempDir, "model.litertlm").apply { writeText("fake") }.absolutePath
        val chatRepository = mockk<ChatRepository>(relaxed = true)
        val endpointRepository = mockk<EndpointRepository>(relaxed = true)
        val localModelRepository = mockk<LocalModelRepository>(relaxed = true)
        val activeModelSelection = mockk<ActiveModelSelection>(relaxed = true)
        val providerRouter = mockk<ProviderRouter>(relaxed = true)
        val engineManager = mockk<EngineManager>(relaxed = true)
        val memoryChecker = mockk<MemoryChecker>(relaxed = true)
        val advancedPreferences = mockk<AdvancedPreferences>(relaxed = true)
        val context = mockk<Context>()
        every { context.getString(any<Int>()) } returns ""
        every { context.getString(R.string.hands_free_image_ready) } returns "Your image is ready."
        every { context.getString(R.string.image_generated_caption, any()) } answers {
            "Generated image: ${secondArg<Array<Any>>().firstOrNull()}"
        }
        every { context.getString(any<Int>(), *anyVararg<Any>()) } returns ""

        val qualityFlow = MutableStateFlow(ImageQuality.HIGH)
        every { advancedPreferences.syntaxTheme } returns flowOf(SyntaxTheme.MONOKAI)
        every { advancedPreferences.codeFontScale } returns flowOf(1.0f)
        every { advancedPreferences.thinkingEnabled } returns flowOf(false)
        every { advancedPreferences.webGroundingEnabled } returns flowOf(false)
        every { advancedPreferences.personas } returns flowOf(emptyList())
        every { advancedPreferences.imageQuality } returns qualityFlow
        coEvery { advancedPreferences.setImageQuality(any()) } answers {
            qualityFlow.value = firstArg()
        }

        every { chatRepository.observeConversations() } returns MutableStateFlow(emptyList())
        coEvery { chatRepository.createConversation(any(), any(), any(), any()) } returns 99L
        coEvery { chatRepository.saveMessage(any(), any()) } returns Unit
        every { endpointRepository.observeEndpoints() } returns MutableStateFlow(emptyList())
        every { localModelRepository.observeModels() } returns MutableStateFlow(emptyList())
        every { activeModelSelection.activeModel } returns MutableStateFlow(null)
        every { activeModelSelection.localSelection } returns
            MutableStateFlow(LocalSelection(modelId = modelPath, isConnected = true))
        every { activeModelSelection.remoteSelection } returns MutableStateFlow(RemoteSelection())
        every { engineManager.getActiveEngine() } returns ActiveEngine(EngineType.LITE_RT_LM, modelPath)
        every { engineManager.isEngineLoaded() } returns true
        every { memoryChecker.canLoadModel(any(), any()) } returns true

        val helper = mockk<LlmModelHelper>(relaxed = true)
        every { helper.type } returns ProviderType.LITE_RT_LM
        coEvery { helper.initialize(any()) } returns Unit
        every { helper.runInference(any(), any()) } returns flow {
            emit(StreamToken.Delta("Hello from chat!"))
            emit(StreamToken.Done())
        }
        every { providerRouter.resolveLocalHelper(any(), any()) } returns helper

        val imageEngine = mockk<ImageGenerationEngine>(relaxed = true)
        every { imageEngine.isDeviceSupported() } returns true
        every { imageEngine.isInstalled() } returns imageInstalled
        every { imageEngine.state } returns MutableStateFlow(ImageGenerationEngine.State.Idle)
        every { imageEngine.scope } returns CoroutineScope(SupervisorJob() + testDispatcher)
        coEvery { imageEngine.preferredQuality() } answers { qualityFlow.value }
        coEvery { imageEngine.generate(any(), any(), any(), any(), any(), any()) } returns File(tempDir, "out.png")

        val speakingId = MutableStateFlow<String?>(null)
        val speechReader = mockk<SpeechReader>(relaxed = true)
        every { speechReader.speakingId } returns speakingId
        every { speechReader.toggle(any(), any()) } just Runs
        every { speechReader.stop() } just Runs

        val fetcher = mockk<com.warped.data.grounding.WebPageFetcher>(relaxed = true)
        every { fetcher.hasValidatedInternet() } returns false

        val vm = ChatViewModel(
            chatRepository = chatRepository,
            endpointRepository = endpointRepository,
            localModelRepository = localModelRepository,
            activeModelSelection = activeModelSelection,
            providerRouter = providerRouter,
            savedStateHandle = SavedStateHandle(),
            parameterStore = ParameterStore(),
            engineManager = engineManager,
            memoryChecker = memoryChecker,
            advancedPreferences = advancedPreferences,
            reviewHelper = mockk<ReviewHelper>(relaxed = true),
            fetcher = fetcher,
            multiUrlFetcher = mockk(relaxed = true),
            ddgSearchRepository = mockk(relaxed = true),
            modelAllowlistRepository = mockk(relaxed = true),
            context = context,
            speechReader = speechReader,
            imageEngine = imageEngine,
        )
        return Fixture(vm, helper, imageEngine, speechReader, speakingId, qualityFlow, advancedPreferences)
    }

    @Test
    fun `explicit imagine slash command routes to image generation without invoking text LLM`() = runTest(testDispatcher) {
        val f = buildFixture(imageInstalled = true)
        runCurrent()

        f.vm.sendMessage("/imagine un zorro en la nieve")
        runCurrent()

        coVerify(exactly = 1) {
            f.imageEngine.generate(
                prompt = "un zorro en la nieve",
                seed = any(),
                source = isNull(),
                strength = any(),
                quality = any(),
                isTemplatePrompt = false,
            )
        }
        verify(exactly = 0) { f.helper.runInference(any(), any()) }
        assertThat(f.vm.transcriptState.value.messages.first().content)
            .isEqualTo("/imagine un zorro en la nieve")
    }

    @Test
    fun `normal chat message never triggers image generation even when image model is installed`() = runTest(testDispatcher) {
        val f = buildFixture(imageInstalled = true)
        runCurrent()

        f.vm.sendMessage("Cómo funciona la generación de imágenes?")
        advanceUntilIdle()

        coVerify(exactly = 0) { f.imageEngine.generate(any(), any(), any(), any(), any(), any()) }
        verify(atLeast = 1) { f.helper.runInference(any(), any()) }
    }

    @Test
    fun `natural language image phrasing goes to the model instead of regex hijacking`() = runTest(testDispatcher) {
        val f = buildFixture(imageInstalled = true)
        runCurrent()

        f.vm.sendMessage("Genera una imagen de un zorro en la nieve")
        advanceUntilIdle()

        coVerify(exactly = 0) { f.imageEngine.generate(any(), any(), any(), any(), any(), any()) }
        verify(atLeast = 1) { f.helper.runInference(any(), any()) }
    }

    @Test
    fun `cycleImageQuality cycles HIGH to FAST to BALANCED to HIGH`() = runTest(testDispatcher) {
        val f = buildFixture()
        runCurrent()
        assertThat(f.vm.imageQuality.value).isEqualTo(ImageQuality.HIGH)

        f.vm.cycleImageQuality()
        runCurrent()
        assertThat(f.vm.imageQuality.value).isEqualTo(ImageQuality.FAST)

        f.vm.cycleImageQuality()
        runCurrent()
        assertThat(f.vm.imageQuality.value).isEqualTo(ImageQuality.BALANCED)

        f.vm.cycleImageQuality()
        runCurrent()
        assertThat(f.vm.imageQuality.value).isEqualTo(ImageQuality.HIGH)
    }
}
