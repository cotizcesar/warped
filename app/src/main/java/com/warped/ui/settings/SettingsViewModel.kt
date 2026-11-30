package com.warped.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.warped.data.agentic.UserMemoryRepository
import com.warped.data.local.preferences.AdvancedPreferences
import com.warped.data.mcp.McpRepository
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.model.ThemeMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel private constructor(
    private val advancedPreferences: AdvancedPreferences,
    private val memoryRepository: UserMemoryRepository?,
    private val mcpRepository: McpRepository?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {

    @Inject
    constructor(
        advancedPreferences: AdvancedPreferences,
        memoryRepository: UserMemoryRepository,
        mcpRepository: McpRepository,
    ) : this(advancedPreferences, memoryRepository, mcpRepository, Unit)

    internal constructor(
        advancedPreferences: AdvancedPreferences,
    ) : this(advancedPreferences, null, null, Unit)

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Timber.e(throwable, "Unhandled coroutine exception")
    }

    init {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.syntaxTheme.collect { theme ->
                _uiState.update { it.copy(codeTheme = theme) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.codeFontScale.collect { scale ->
                _uiState.update { it.copy(codeFontScale = scale) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.webGroundingEnabled.collect { enabled ->
                _uiState.update { it.copy(webGroundingEnabled = enabled) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.themeMode.collect { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.dynamicColorEnabled.collect { enabled ->
                _uiState.update { it.copy(dynamicColorEnabled = enabled) }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            runCatching {
                advancedPreferences.requireToolConfirmation.collect { required ->
                    _uiState.update { it.copy(requireToolConfirmation = required) }
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            runCatching {
                advancedPreferences.clipboardToolsEnabled.collect { enabled ->
                    _uiState.update { it.copy(clipboardToolsEnabled = enabled) }
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            runCatching {
                advancedPreferences.webSearchProvider.collect { provider ->
                    _uiState.update { it.copy(webSearchProvider = provider) }
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            runCatching {
                advancedPreferences.searxngBaseUrl.collect { url ->
                    _uiState.update { it.copy(searxngBaseUrl = url) }
                }
            }
        }
        viewModelScope.launch(coroutineExceptionHandler) {
            runCatching {
                advancedPreferences.braveSearchApiKey.collect { key ->
                    _uiState.update { it.copy(braveSearchApiKey = key) }
                }
            }
        }
        memoryRepository?.let { repo ->
            viewModelScope.launch(coroutineExceptionHandler) {
                repo.observeAll().collect { items ->
                    _uiState.update { it.copy(memories = items) }
                }
            }
        }
        mcpRepository?.let { repo ->
            viewModelScope.launch(coroutineExceptionHandler) {
                repo.observeServers().collect { servers ->
                    _uiState.update { it.copy(mcpServers = servers) }
                }
            }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setThemeMode(mode)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setDynamicColorEnabled(enabled)
        }
    }

    fun setCodeTheme(theme: SyntaxTheme) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setSyntaxTheme(theme)
        }
    }

    fun setCodeFontScale(scale: Float) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setCodeFontScale(scale)
        }
    }

    fun setWebGroundingEnabled(enabled: Boolean) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setWebGroundingEnabled(enabled)
        }
    }

    fun setRequireToolConfirmation(required: Boolean) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setRequireToolConfirmation(required)
        }
    }

    fun setClipboardToolsEnabled(enabled: Boolean) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setClipboardToolsEnabled(enabled)
        }
    }

    fun setWebSearchProvider(provider: String) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setWebSearchProvider(provider)
        }
    }

    fun setSearxngBaseUrl(url: String) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setSearxngBaseUrl(url)
        }
    }

    fun setBraveSearchApiKey(apiKey: String) {
        viewModelScope.launch(coroutineExceptionHandler) {
            advancedPreferences.setBraveSearchApiKey(apiKey)
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch(coroutineExceptionHandler) {
            memoryRepository?.delete(id)
        }
    }

    fun clearAllMemories() {
        viewModelScope.launch(coroutineExceptionHandler) {
            memoryRepository?.clearAll()
            _uiState.update { it.copy(message = "Memorias eliminadas") }
        }
    }

    fun addMcpServer(name: String, url: String, authHeader: String?) {
        val repo = mcpRepository ?: return
        viewModelScope.launch(coroutineExceptionHandler) {
            val res = repo.addServer(name, url, authHeader)
            res.fold(
                onSuccess = {
                    _uiState.update { it.copy(message = "Servidor MCP añadido") }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(error = e.message ?: "Error al añadir servidor MCP") }
                },
            )
        }
    }

    fun syncMcpServer(id: Long) {
        val repo = mcpRepository ?: return
        viewModelScope.launch(coroutineExceptionHandler) {
            _uiState.update { it.copy(syncingMcpId = id) }
            try {
                val res = repo.syncServer(id)
                res.fold(
                    onSuccess = { tools ->
                        _uiState.update { it.copy(message = "${tools.size} tool(s) descubiertos en MCP") }
                    },
                    onFailure = { e ->
                        _uiState.update { it.copy(error = "MCP sync falló: ${e.message}") }
                    },
                )
            } finally {
                _uiState.update { it.copy(syncingMcpId = null) }
            }
        }
    }

    fun setMcpServerEnabled(id: Long, enabled: Boolean) {
        viewModelScope.launch(coroutineExceptionHandler) {
            mcpRepository?.setEnabled(id, enabled)
        }
    }

    fun deleteMcpServer(id: Long) {
        viewModelScope.launch(coroutineExceptionHandler) {
            mcpRepository?.deleteServer(id)
        }
    }

    fun mcpToolCount(cachedToolsJson: String): Int =
        mcpRepository?.decodeTools(cachedToolsJson)?.size ?: 0

    fun clearMessage() {
        _uiState.update { it.copy(message = null, error = null) }
    }
}
