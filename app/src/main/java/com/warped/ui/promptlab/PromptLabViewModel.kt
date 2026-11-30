package com.warped.ui.promptlab

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.R
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.remote.provider.ProviderRouter
import com.warped.domain.model.ActiveModelSelection
import com.warped.domain.model.ChatMessage
import com.warped.domain.model.ChatRequest
import com.warped.domain.model.GenerationParameters
import com.warped.domain.model.Role
import com.warped.domain.model.StreamToken
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.prompt.PromptTemplate
import com.warped.domain.model.ProviderType
import com.warped.domain.repository.EndpointRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Named

@HiltViewModel
class PromptLabViewModel @Inject constructor(
    @Named("promptTemplate")
    private val templates: Set<@JvmSuppressWildcards PromptTemplate>,
    private val providerRouter: ProviderRouter,
    private val activeModelSelection: ActiveModelSelection,
    private val endpointRepository: EndpointRepository,
    private val advancedPreferences: AdvancedPreferences,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    private val _ui = MutableStateFlow(
        PromptLabUiState(
            templates = templates.toList().sortedBy { it.name },
        )
    )

    val codeTheme: StateFlow<SyntaxTheme> = advancedPreferences.syntaxTheme
        .stateIn(viewModelScope, SharingStarted.Eagerly, SyntaxTheme.MONOKAI)

    val codeFontScale: StateFlow<Float> = advancedPreferences.codeFontScale
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1.0f)

    val ui: StateFlow<PromptLabUiState> = combine(
        _ui,
        activeModelSelection.activeModel,
        activeModelSelection.localSelection,
        activeModelSelection.remoteSelection,
    ) { state, active, local, remote ->
        val resolvedId = active?.modelId ?: local.modelId ?: remote.modelId
        state.copy(activeModelId = resolvedId)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), _ui.value)

    fun selectTemplate(id: String) {
        _ui.update { it.copy(selectedTemplateId = id, output = "", error = null) }
    }

    fun setInput(s: String) {
        _ui.update { it.copy(input = s) }
    }

    fun setLanguage(lang: String) {
        _ui.update { it.copy(targetLanguage = lang) }
    }

    fun clearError() {
        _ui.update { it.copy(error = null) }
    }

    private var runJob: kotlinx.coroutines.Job? = null
    private var activeHelper: com.warped.domain.llm.LlmModelHelper? = null

    fun stop() {
        runCatching { activeHelper?.stopResponse() }
        runJob?.cancel()
        runJob = null
        _ui.update { it.copy(isRunning = false) }
    }

    override fun onCleared() {
        super.onCleared()
        stop()
    }

    fun run() {
        val s = _ui.value
        val template = s.templates.firstOrNull { it.id == s.selectedTemplateId } ?: return
        if (s.input.isBlank() || s.isRunning) return

        val active = activeModelSelection.activeModel.value
        val localSel = activeModelSelection.localSelection.value
        val remoteSel = activeModelSelection.remoteSelection.value
        val resolvedModelId = active?.modelId ?: localSel.modelId ?: remoteSel.modelId
        val resolvedProvider = active?.providerType
            ?: if (localSel.modelId != null) ProviderType.LITE_RT_LM else remoteSel.providerType
        if (resolvedModelId == null || resolvedProvider == null) {
            _ui.update { it.copy(error = context.getString(R.string.lab_error_no_model)) }
            return
        }
        val userPrompt = template.userPromptTemplate(
            mapOf("input" to s.input, "language" to s.targetLanguage.ifBlank { "English" })
        )
        val request = ChatRequest(
            messages = listOf(
                ChatMessage(role = Role.SYSTEM, content = template.systemPrompt),
                ChatMessage(role = Role.USER, content = userPrompt),
            ),
            parameters = GenerationParameters(temperature = 0.3f, maxTokens = 1024),
        )

        runJob?.cancel()
        runJob = viewModelScope.launch {
            _ui.update { it.copy(isRunning = true, output = "", error = null) }
            val helper = try {
                if (resolvedProvider == ProviderType.LITE_RT_LM) {
                    providerRouter.resolveLocalHelper(resolvedProvider, resolvedModelId)
                } else {
                    val endpoint = remoteSel.endpointId?.let { endpointRepository.getById(it) }
                        ?: endpointRepository.getActive()
                        ?: throw IllegalStateException("No endpoint selected")
                    providerRouter.resolveHelper(endpoint, resolvedModelId)
                }
            } catch (e: Exception) {
                _ui.update { it.copy(isRunning = false, error = e.message ?: context.getString(R.string.lab_error_resolve)) }
                return@launch
            }
            activeHelper = helper
            val buffer = StringBuilder()
            var lastEmitMs = 0L
            try {
                helper.initialize(resolvedModelId)
                helper.runInference(request, enableThinking = false).collect { token ->
                    when (token) {
                        is StreamToken.Delta -> {
                            buffer.append(token.content)
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 50L) {
                                lastEmitMs = now
                                _ui.update { it.copy(output = buffer.toString()) }
                            }
                        }
                        is StreamToken.Done -> _ui.update { it.copy(output = buffer.toString(), isRunning = false) }
                        is StreamToken.Error -> _ui.update {
                            it.copy(output = buffer.toString(), isRunning = false, error = token.message)
                        }
                        is StreamToken.ToolStatus,
                        is StreamToken.ToolCompleted,
                        is StreamToken.ToolsUnsupported,
                        is StreamToken.Thinking -> Unit
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(output = buffer.toString(), isRunning = false, error = e.message ?: context.getString(R.string.lab_error_inference)) }
            } finally {
                _ui.update { it.copy(output = buffer.toString(), isRunning = false) }
            }
        }
    }
}
