package com.warped.ui.settings

import com.warped.data.local.db.entity.McpServerEntity
import com.warped.data.local.db.entity.UserMemoryEntity
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.model.ThemeMode

data class SettingsUiState(
    val message: String? = null,
    val error: String? = null,
    val codeTheme: SyntaxTheme = SyntaxTheme.MONOKAI,
    val codeFontScale: Float = 1.0f,
    val webGroundingEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColorEnabled: Boolean = false,
    val contextSize: Int = 4096,
    val maxTokens: Int = 2048,
    val requireToolConfirmation: Boolean = true,
    val clipboardToolsEnabled: Boolean = false,
    val webSearchProvider: String = "ddg",
    val searxngBaseUrl: String = "",
    val braveSearchApiKey: String = "",
    val memories: List<UserMemoryEntity> = emptyList(),
    val mcpServers: List<McpServerEntity> = emptyList(),
    val syncingMcpId: Long? = null,
)
