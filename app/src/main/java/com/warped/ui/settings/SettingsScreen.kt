package com.warped.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.Check
import androidx.compose.ui.res.pluralStringResource
import com.warped.ui.components.WarpedAlertDialog
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import android.os.Build
import com.warped.domain.model.ThemeMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R
import com.warped.domain.model.SyntaxTheme
import com.warped.domain.model.TokenType
import com.warped.ui.chat.components.openPlayStoreListing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    backupViewModel: ChatBackupViewModel = hiltViewModel(),
    localApiViewModel: LocalApiServerViewModel = hiltViewModel(),
    onOpenDrawer: () -> Unit = {},
    onNavigateToWizard: () -> Unit = {},
    onNavigateToPromptLab: () -> Unit = {},
    onNavigateToBenchmark: () -> Unit = {},
    onNavigateToLibrary: () -> Unit = {},
    onNavigateToHelp: () -> Unit = {},
    conversationCount: Int = 0,
    onDeleteAllChats: (() -> Unit)? = null,
    onBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // API-03: system back follows the same onBack path wired in the nav graph
    // (popBackStack) — gesture and button identical.
    BackHandler(onBack = onBack)

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.message, uiState.error) {
        val text = uiState.error ?: uiState.message
        if (text != null) {
            snackbarHostState.showSnackbar(text)
            viewModel.clearMessage()
        }
    }
    val backupState by backupViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(backupState.outcome) {
        val outcome = backupState.outcome ?: return@LaunchedEffect
        // Show first, then consume: clearing the key earlier would cancel this effect.
        snackbarHostState.showSnackbar(backupOutcomeMessage(context, outcome, backupState.lastWasRestore))
        backupViewModel.consumeOutcome()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            SettingsContent(
                uiState = uiState,
                viewModel = viewModel,
                backupState = backupState,
                backupViewModel = backupViewModel,
                localApiViewModel = localApiViewModel,
                onNavigateToWizard = onNavigateToWizard,
                onNavigateToPromptLab = onNavigateToPromptLab,
                onNavigateToBenchmark = onNavigateToBenchmark,
                onNavigateToHelp = onNavigateToHelp,
                conversationCount = conversationCount,
                onDeleteAllChats = onDeleteAllChats,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsContent(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
    backupState: ChatBackupUiState,
    backupViewModel: ChatBackupViewModel,
    localApiViewModel: LocalApiServerViewModel,
    onNavigateToWizard: () -> Unit,
    onNavigateToPromptLab: () -> Unit,
    onNavigateToBenchmark: () -> Unit,
    onNavigateToHelp: () -> Unit,
    conversationCount: Int,
    onDeleteAllChats: (() -> Unit)?,
) {
    var showDeleteAllConfirm by remember { mutableStateOf(false) }
    if (showDeleteAllConfirm && onDeleteAllChats != null) {
        WarpedAlertDialog(
            onDismissRequest = { showDeleteAllConfirm = false },
            title = { Text(stringResource(R.string.settings_delete_chats_title)) },
            text = {
                Text(
                    pluralStringResource(
                        R.plurals.settings_delete_chats_msg,
                        conversationCount.coerceAtLeast(1),
                        conversationCount.coerceAtLeast(1),
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteAllConfirm = false
                    onDeleteAllChats()
                }) {
                    Text(stringResource(R.string.settings_delete_all), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // 1. Web & Grounding
        item {
            SettingsSectionHeader(
                icon = Icons.Filled.Public,
                title = stringResource(R.string.settings_section_web)
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                shape = MaterialTheme.shapes.medium
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_grounding_title), style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.settings_grounding_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val groundingCd = stringResource(R.string.settings_grounding_title)
                    Switch(
                        checked = uiState.webGroundingEnabled,
                        onCheckedChange = viewModel::setWebGroundingEnabled,
                        modifier = Modifier.semantics {
                            contentDescription = groundingCd
                        }
                    )
                }
                if (uiState.webGroundingEnabled) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Motor de búsqueda web", style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(8.dp))
                        val providers = listOf("ddg" to "DuckDuckGo", "searxng" to "SearXNG", "brave" to "Brave")
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            providers.forEachIndexed { idx, (key, label) ->
                                SegmentedButton(
                                    selected = uiState.webSearchProvider == key,
                                    onClick = { viewModel.setWebSearchProvider(key) },
                                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = providers.size),
                                    label = { Text(label, maxLines = 1) },
                                )
                            }
                        }
                        if (uiState.webSearchProvider == "searxng") {
                            var searxUrl by remember { mutableStateOf(uiState.searxngBaseUrl) }
                            var searxHydrated by remember { mutableStateOf(uiState.searxngBaseUrl.isNotEmpty()) }
                            LaunchedEffect(uiState.searxngBaseUrl) {
                                if (!searxHydrated && uiState.searxngBaseUrl.isNotEmpty()) {
                                    searxUrl = uiState.searxngBaseUrl
                                    searxHydrated = true
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = searxUrl,
                                onValueChange = {
                                    searxUrl = it
                                    searxHydrated = true
                                    viewModel.setSearxngBaseUrl(it)
                                },
                                label = { Text("URL de SearXNG") },
                                placeholder = { Text("https://searx.ejemplo.com") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else if (uiState.webSearchProvider == "brave") {
                            var braveKey by remember { mutableStateOf(uiState.braveSearchApiKey) }
                            var braveHydrated by remember { mutableStateOf(uiState.braveSearchApiKey.isNotEmpty()) }
                            LaunchedEffect(uiState.braveSearchApiKey) {
                                if (!braveHydrated && uiState.braveSearchApiKey.isNotEmpty()) {
                                    braveKey = uiState.braveSearchApiKey
                                    braveHydrated = true
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = braveKey,
                                onValueChange = {
                                    braveKey = it
                                    braveHydrated = true
                                    viewModel.setBraveSearchApiKey(it)
                                },
                                label = { Text("Brave Search API Key") },
                                singleLine = true,
                                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        // 1b. Tooling, Memories & MCP Servers
        item {
            SettingsSectionHeader(
                icon = Icons.Filled.Build,
                title = "Herramientas, Memorias y MCP",
            )
        }
        item {
            ToolingAndMcpSettingsCard(
                uiState = uiState,
                viewModel = viewModel,
            )
        }

        // 2. Display & Code (cleanly combined cards)
        item {
            SettingsSectionHeader(
                icon = Icons.Filled.Palette,
                title = stringResource(R.string.settings_section_display)
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                shape = MaterialTheme.shapes.medium
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.settings_app_theme), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.settings_app_theme_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(12.dp))
                    val modes = listOf(
                        ThemeMode.SYSTEM to R.string.settings_theme_system,
                        ThemeMode.LIGHT to R.string.settings_theme_light,
                        ThemeMode.DARK to R.string.settings_theme_dark,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        modes.forEachIndexed { index, (mode, label) ->
                            SegmentedButton(
                                selected = uiState.themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                                label = { Text(stringResource(label)) }
                            )
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.settings_dynamic_color), style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    stringResource(R.string.settings_dynamic_color_desc),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            val dynamicCd = stringResource(R.string.settings_dynamic_color)
                            Switch(
                                checked = uiState.dynamicColorEnabled,
                                onCheckedChange = viewModel::setDynamicColorEnabled,
                                modifier = Modifier.semantics { contentDescription = dynamicCd }
                            )
                        }
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 14.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    Text(stringResource(R.string.settings_code_theme), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.settings_code_theme_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    var themeExpanded by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(
                        expanded = themeExpanded,
                        onExpandedChange = { themeExpanded = it }
                    ) {
                        OutlinedTextField(
                            value = uiState.codeTheme.label,
                            onValueChange = {},
                            readOnly = true,
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = themeExpanded) },
                            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline
                            )
                        )
                        ExposedDropdownMenu(
                            expanded = themeExpanded,
                            onDismissRequest = { themeExpanded = false }
                        ) {
                            SyntaxTheme.all().forEach { theme ->
                                DropdownMenuItem(
                                    text = {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            ThemeSwatchStrip(theme = theme)
                                            Spacer(Modifier.width(12.dp))
                                            Text(theme.label, style = MaterialTheme.typography.bodyMedium)
                                        }
                                    },
                                    onClick = {
                                        viewModel.setCodeTheme(theme)
                                        themeExpanded = false
                                    },
                                    trailingIcon = {
                                        if (theme.key == uiState.codeTheme.key) {
                                            Icon(
                                                Icons.Outlined.Check,
                                                stringResource(R.string.cd_selected),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(R.string.settings_code_font), style = MaterialTheme.typography.bodyLarge)
                    var dragScale by remember(uiState.codeFontScale) { mutableFloatStateOf(uiState.codeFontScale) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "%.1fx".format(dragScale),
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.width(40.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Slider(
                            value = dragScale,
                            onValueChange = { dragScale = it },
                            onValueChangeFinished = { viewModel.setCodeFontScale(dragScale) },
                            valueRange = 0.8f..1.5f,
                            steps = 6,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 3. Tools & Labs (Local API collapsed by default + Prompt Lab + Benchmark)
        item {
            SettingsSectionHeader(
                icon = Icons.Filled.Build,
                title = stringResource(R.string.settings_section_labs)
            )
        }
        item {
            val localApiState by localApiViewModel.uiState.collectAsStateWithLifecycle()
            LocalApiServerCard(
                state = localApiState,
                onEnabledChange = localApiViewModel::setEnabled,
                onPortChange = localApiViewModel::setPortText,
                onLanChange = localApiViewModel::setLanAccess,
                onRegenerateKey = localApiViewModel::regenerateKey,
            )
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column {
                    SettingsNavRow(
                        icon = Icons.Filled.Science,
                        title = stringResource(R.string.lab_title),
                        description = stringResource(R.string.settings_lab_desc),
                        onClick = onNavigateToPromptLab,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    SettingsNavRow(
                        icon = Icons.Filled.Speed,
                        title = stringResource(R.string.bench_title),
                        description = stringResource(R.string.settings_bench_desc),
                        onClick = onNavigateToBenchmark,
                    )
                }
            }
        }

        // 4. Data & Storage (Backup/Restore + Delete All Chats)
        item {
            SettingsSectionHeader(
                icon = Icons.Filled.Storage,
                title = stringResource(R.string.settings_section_data)
            )
        }
        item {
            ChatBackupCard(
                state = backupState,
                onIncludeImagesChange = backupViewModel::setIncludeImages,
                onBackup = backupViewModel::backup,
                onRestore = backupViewModel::restore,
            )
        }
        if (onDeleteAllChats != null && conversationCount > 0) {
            item {
                Card(
                    onClick = { showDeleteAllConfirm = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = stringResource(R.string.settings_delete_all),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        // 5. Help & About (Help guide + Setup Wizard + Rate + Version)
        item {
            SettingsSectionHeader(
                icon = Icons.Filled.Info,
                title = stringResource(R.string.settings_section_help)
            )
        }
        item {
            val storeContext = LocalContext.current
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                shape = MaterialTheme.shapes.medium,
            ) {
                Column {
                    SettingsNavRow(
                        icon = Icons.AutoMirrored.Filled.HelpOutline,
                        title = stringResource(R.string.settings_help_row),
                        description = stringResource(R.string.settings_help_row_desc),
                        onClick = onNavigateToHelp,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    SettingsNavRow(
                        icon = Icons.Filled.Explore,
                        title = stringResource(R.string.settings_wizard_title),
                        description = stringResource(R.string.settings_wizard_desc),
                        onClick = onNavigateToWizard,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    SettingsNavRow(
                        icon = Icons.Filled.StarOutline,
                        title = stringResource(R.string.settings_review_title),
                        description = stringResource(R.string.settings_review_desc),
                        onClick = { openPlayStoreListing(storeContext) },
                    )
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }

        item {
            Text(
                "v${com.warped.BuildConfig.VERSION_NAME} (${com.warped.BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun SettingsNavRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    description: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun ThemeSwatchStrip(theme: SyntaxTheme) {
    // App theme (not system night mode) decides which variant is shown.
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val variant = if (isDark) theme.darkVariant else theme.lightVariant
    val swatches = listOf(TokenType.KEYWORD, TokenType.STRING, TokenType.COMMENT, TokenType.BACKGROUND)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        swatches.forEach { tokenType ->
            val color = Color(variant[tokenType]?.argb ?: 0xFF000000.toInt())
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .background(color, RoundedCornerShape(2.dp))
            )
        }
    }
}

private operator fun <T : Comparable<T>> ClosedFloatingPointRange<T>.component1(): T = start
private operator fun <T : Comparable<T>> ClosedFloatingPointRange<T>.component2(): T = endInclusive

/**
 * Section header in the model-card language: muted icon badge + semibold
 * title, consistent with card headers across the app.
 */
@Composable
private fun SettingsSectionHeader(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) { heading() }
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun ToolingAndMcpSettingsCard(
    uiState: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    var showAddMcpDialog by remember { mutableStateOf(false) }
    var memoriesExpanded by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            // Ask before running ACTION tools
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Confirmar acciones de tools", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Pedir permiso antes de guardar memoria, generar imagen, abrir apps o llamar MCP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = uiState.requireToolConfirmation,
                    onCheckedChange = viewModel::setRequireToolConfirmation,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            // Opt-in clipboard tools
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Tools de portapapeles (opt-in)", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Permite a modelos con tools leer o copiar al portapapeles bajo confirmación.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = uiState.clipboardToolsEnabled,
                    onCheckedChange = viewModel::setClipboardToolsEnabled,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            // Saved Memories manager
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Memorias guardadas (${uiState.memories.size})", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Datos locales que el modelo recuerda entre conversaciones.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (uiState.memories.isNotEmpty()) {
                    TextButton(onClick = { memoriesExpanded = !memoriesExpanded }) {
                        Text(if (memoriesExpanded) "Ocultar" else "Ver")
                    }
                }
            }
            if (memoriesExpanded && uiState.memories.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    uiState.memories.forEach { mem ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(mem.memoryKey, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                    Text(mem.fact, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { viewModel.deleteMemory(mem.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Eliminar memoria", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                    var showClearMemoriesConfirm by remember { mutableStateOf(false) }
                    if (showClearMemoriesConfirm) {
                        com.warped.ui.components.WarpedAlertDialog(
                            onDismissRequest = { showClearMemoriesConfirm = false },
                            title = { Text("Borrar todas las memorias") },
                            text = { Text("Se eliminarán todas las memorias locales guardadas (${uiState.memories.size}).") },
                            confirmButton = {
                                TextButton(onClick = {
                                    showClearMemoriesConfirm = false
                                    viewModel.clearAllMemories()
                                }) {
                                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { showClearMemoriesConfirm = false }) {
                                    Text(stringResource(R.string.cancel))
                                }
                            },
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showClearMemoriesConfirm = true }) {
                            Text("Borrar todas", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

            // MCP Servers (HTTP / JSON-RPC)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Servidores MCP (${uiState.mcpServers.size})", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Conecta herramientas externas vía Model Context Protocol (HTTP/SSE).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                FilledTonalIconButton(onClick = { showAddMcpDialog = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Añadir servidor MCP")
                }
            }

            if (uiState.mcpServers.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    uiState.mcpServers.forEach { server ->
                        val toolCount = remember(server.cachedToolsJson) { viewModel.mcpToolCount(server.cachedToolsJson) }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(server.name, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${server.url} · $toolCount tools",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.syncMcpServer(server.id) },
                                    enabled = uiState.syncingMcpId != server.id,
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Sincronizar MCP", modifier = Modifier.size(18.dp))
                                }
                                Switch(
                                    checked = server.enabled,
                                    onCheckedChange = { viewModel.setMcpServerEnabled(server.id, it) },
                                )
                                IconButton(onClick = { viewModel.deleteMcpServer(server.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Eliminar MCP", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMcpDialog) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var auth by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddMcpDialog = false },
            title = { Text("Añadir servidor MCP") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Nombre") },
                        placeholder = { Text("Home Assistant / Obsidian") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it },
                        label = { Text("Endpoint HTTP MCP") },
                        placeholder = { Text("http://192.168.1.10:8080/mcp") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = auth,
                        onValueChange = { auth = it },
                        label = { Text("Header Authorization (opcional)") },
                        placeholder = { Text("Bearer ...") },
                        singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addMcpServer(name, url, auth.ifBlank { null })
                        showAddMcpDialog = false
                    },
                    enabled = name.isNotBlank() && url.isNotBlank(),
                ) {
                    Text("Añadir")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddMcpDialog = false }) {
                    Text("Cancelar")
                }
            },
        )
    }
}
