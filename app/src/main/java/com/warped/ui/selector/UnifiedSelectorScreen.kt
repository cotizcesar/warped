package com.warped.ui.selector

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.warped.R
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.data.local.download.DownloadState
import com.warped.data.local.imagegen.ImageBundles
import com.warped.domain.model.Endpoint
import com.warped.domain.model.LocalModel
import com.warped.domain.model.ModelCapabilities
import com.warped.domain.model.ProviderType
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.components.ModelParamsDialog
import com.warped.ui.endpoints.components.EndpointForm
import com.warped.ui.huggingface.CatalogAndSearchContent
import com.warped.ui.imagine.ImagineViewModel
import com.warped.domain.model.GenerationParameters
import com.warped.ui.theme.WarpedTheme

private const val MODELS_TAB_INSTALLED = 0
private const val MODELS_TAB_CATALOG = 1
private const val MODELS_TAB_REMOTE = 2

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnifiedSelectorScreen(
    viewModel: UnifiedSelectorViewModel = hiltViewModel(),
    imagineViewModel: ImagineViewModel = hiltViewModel(),
    creativeModelsViewModel: CreativeModelsViewModel = hiltViewModel(),
    initialTab: Int = MODELS_TAB_INSTALLED,
    onNavigateToChat: () -> Unit = {},
    onOpenHuggingFace: () -> Unit = {},
    onNavigateToPresets: () -> Unit = {},
    onBack: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val imagineUi by imagineViewModel.ui.collectAsStateWithLifecycle()
    val creativeUi by creativeModelsViewModel.ui.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable(initialTab) {
        mutableIntStateOf(initialTab.coerceIn(MODELS_TAB_INSTALLED, MODELS_TAB_REMOTE))
    }
    var editingModel by remember { mutableStateOf<LocalModel?>(null) }
    val isEndpointFormOpen = uiState.isEndpointFormVisible || uiState.isEditingEndpoint

    BackHandler(enabled = isEndpointFormOpen) {
        if (uiState.isEditingEndpoint) viewModel.cancelEndpointEdit()
        else viewModel.dismissEndpointForm()
    }

    if (editingModel != null) {
        ModelParamsDialog(
            title = stringResource(R.string.params_dialog_title_fmt, editingModel!!.name),
            initial = editingModel!!.parameters,
            onDismiss = { editingModel = null },
            onSave = { newParams ->
                viewModel.updateModelParameters(editingModel!!.id, newParams)
                editingModel = null
            }
        )
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val dismissLabel = stringResource(R.string.dismiss)
    val error = uiState.error
    LaunchedEffect(error) {
        if (error == null) return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = error,
            actionLabel = dismissLabel,
            duration = SnackbarDuration.Indefinite,
        )
        if (result == SnackbarResult.ActionPerformed) viewModel.clearError()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (isEndpointFormOpen) stringResource(R.string.connect_api_title)
                        else stringResource(R.string.tab_models)
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (isEndpointFormOpen) {
                                if (uiState.isEditingEndpoint) viewModel.cancelEndpointEdit()
                                else viewModel.dismissEndpointForm()
                            } else onBack()
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            if (!isEndpointFormOpen && selectedTab == MODELS_TAB_REMOTE) {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.showEndpointForm() },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.models_empty_add_endpoint_cta)) },
                )
            }
        },
    ) { padding ->
        if (isEndpointFormOpen) {
            Column(modifier = Modifier.padding(padding)) {
                EndpointForm(
                    name = uiState.formName,
                    url = uiState.formUrl,
                    apiType = uiState.formApiType,
                    lmStudioMode = uiState.formLmStudioMode,
                    modelId = uiState.formModelId,
                    apiKey = uiState.formApiKey,
                    hasSavedKey = uiState.hasSavedApiKey,
                    onFieldChange = { field, value -> viewModel.updateEndpointField(field, value) },
                    onSave = { if (uiState.isEditingEndpoint) viewModel.saveEndpointEdit() else viewModel.saveEndpoint() },
                    onDismiss = { viewModel.dismissEndpointForm() },
                    availableModels = uiState.availableEndpointModels,
                    availableModelsData = uiState.availableEndpointModelsData,
                    isFetchingModels = uiState.isFetchingEndpointModels,
                    onFetchModels = { viewModel.fetchEndpointModels() },
                    presetId = uiState.formPresetId,
                    testState = uiState.formTest,
                    onTestConnection = { viewModel.testEndpointFormConnection() },
                    fieldError = uiState.formFieldError,
                )
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == MODELS_TAB_INSTALLED,
                        onClick = { selectedTab = MODELS_TAB_INSTALLED },
                        text = {
                            Text(
                                stringResource(R.string.models_tab_installed),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = selectedTab == MODELS_TAB_CATALOG,
                        onClick = { selectedTab = MODELS_TAB_CATALOG },
                        text = {
                            Text(
                                stringResource(R.string.models_tab_catalog),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                    Tab(
                        selected = selectedTab == MODELS_TAB_REMOTE,
                        onClick = { selectedTab = MODELS_TAB_REMOTE },
                        text = {
                            Text(
                                stringResource(R.string.models_tab_remote),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }

                when (selectedTab) {
                    MODELS_TAB_INSTALLED -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.activeDownloads.isNotEmpty()) {
                                item(key = "downloads-header") {
                                    Text(
                                        stringResource(R.string.active_downloads),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                items(uiState.activeDownloads, key = { "dl-${it.modelId}" }) { download ->
                                    DownloadCard(
                                        download = download,
                                        onPause = { viewModel.pauseDownload(download.modelId) },
                                        onResume = { viewModel.resumeDownload(download.modelId) },
                                        onCancel = { viewModel.cancelDownload(download.modelId) },
                                        onDeleteIncomplete = { viewModel.deleteIncompleteDownload(download) }
                                    )
                                }
                            }

                            item(key = "local-header") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            stringResource(R.string.local_models),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "${uiState.localModels.size}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = { selectedTab = MODELS_TAB_CATALOG }) {
                                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.models_tab_catalog))
                                    }
                                }
                            }

                            if (uiState.localModels.isEmpty()) {
                                item(key = "local-empty") {
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                                        shape = MaterialTheme.shapes.medium,
                                    ) {
                                        Column(
                                            modifier = Modifier.fillMaxWidth().padding(20.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                stringResource(R.string.models_empty_installed),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Button(onClick = { selectedTab = MODELS_TAB_CATALOG }) {
                                                Text(stringResource(R.string.models_empty_download_cta))
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(uiState.localModels, key = { "local-${it.id}" }) { model ->
                                    LocalModelSelectorCard(
                                        model = model,
                                        capabilities = viewModel.effectiveCapabilities(model),
                                        isConnected = uiState.connectedLocalModelId == model.filePath,
                                        onUseInChat = {
                                            viewModel.selectLocalForChat(model)
                                            onNavigateToChat()
                                        },
                                        onDelete = { viewModel.deleteModel(model) },
                                        onEditParams = { editingModel = model }
                                    )
                                }
                            }

                            creativeModelsSection(
                                ui = creativeUi,
                                imageSupported = imagineUi.supported,
                                vm = creativeModelsViewModel,
                            )
                        }
                    }

                    MODELS_TAB_CATALOG -> {
                        CatalogAndSearchContent(modifier = Modifier.fillMaxSize())
                    }

                    MODELS_TAB_REMOTE -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.endpoints.isEmpty()) {
                                item(key = "remote-empty") {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 16.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Icon(
                                            Icons.Filled.CloudQueue,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(44.dp),
                                        )
                                        Text(
                                            stringResource(R.string.models_empty_remote),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            } else {
                                items(uiState.endpoints, key = { "endpoint-${it.id}" }) { endpoint ->
                                    EndpointSelectorCard(
                                        endpoint = endpoint,
                                        onUseInChat = {
                                            viewModel.selectRemote(endpoint) {
                                                onNavigateToChat()
                                            }
                                        },
                                        onEdit = { viewModel.editEndpoint(endpoint) },
                                        onDelete = { viewModel.deleteEndpoint(endpoint) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageGenModelCard(
    installed: Boolean,
    downloading: Boolean,
    doneBytes: Long,
    totalBytes: Long,
    error: String?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = if (installed) WarpedTheme.extendedColors.success else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        ImageBundles.SD_TURBO.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(
                            if (installed) R.string.models_image_gen_installed
                            else R.string.models_image_gen_not_installed
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (installed) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = WarpedTheme.extendedColors.success,
                        modifier = Modifier.size(22.dp),
                    )
                } else if (!downloading) {
                    FilledTonalButton(onClick = onDownload) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.image_model_download_btn))
                    }
                }
            }
            if (downloading) {
                val frac = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${doneBytes / (1024 * 1024)} / ${totalBytes / (1024 * 1024)} MB",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                }
            }
            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun LocalModelSelectorCard(
    model: LocalModel,
    capabilities: ModelCapabilities,
    isConnected: Boolean,
    onUseInChat: () -> Unit,
    onDelete: () -> Unit,
    onEditParams: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm) {
        WarpedAlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.delete_model_title)) },
            text = { Text(stringResource(R.string.delete_model_message, model.name, formatFileSize(model.sizeBytes))) },
            confirmButton = {
                TextButton(onClick = { onDelete(); showDeleteConfirm = false }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    val chips = buildList {
        if (model.filePath.endsWith(".gguf", ignoreCase = true) ||
            model.modelFormat.equals("GGUF", ignoreCase = true)
        ) add("GGUF")
        if (model.quantization.isNotBlank() && model.quantization != "N/A") add(model.quantization)
        if (model.parameterCount.isNotBlank() && model.parameterCount != "Unknown") add(model.parameterCount)
    }
    com.warped.ui.components.ModelCard(
        title = model.name,
        sizeText = formatFileSize(model.sizeBytes),
        metaChips = chips,
        vision = capabilities.vision,
        audio = capabilities.audio,
        reasoning = capabilities.reasoning,
        tools = capabilities.tools,
        dotConnected = isConnected,
        onParams = onEditParams,
        trailingActions = {
            IconButton(onClick = { showDeleteConfirm = true }) {
                Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        },
        downloadContent = {
            Spacer(Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onUseInChat,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.use_in_chat))
            }
        },
    )
}

@Composable
private fun EndpointSelectorCard(
    endpoint: Endpoint,
    onUseInChat: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    if (showDeleteConfirm) {
        WarpedAlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.delete_endpoint_title)) },
            text = { Text(stringResource(R.string.delete_endpoint_message, endpoint.name, endpoint.apiType.name)) },
            confirmButton = {
                TextButton(onClick = { onDelete(); showDeleteConfirm = false }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(endpoint.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ModelMetaChip(endpoint.apiType.name)
                        if (endpoint.modelId != null) ModelMetaChip("ID: ${endpoint.modelId}")
                    }
                }
                IconButton(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, stringResource(R.string.edit), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }

            // Model fetch and selection happen in the endpoint form (Add/Edit).
            // The selector card only shows what's already saved.
            if (endpoint.modelId != null) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onUseInChat,
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.small
                ) {
                    Text(stringResource(R.string.use_in_chat))
                }
            } else {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.selector_no_model),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ModelMetaChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun DownloadCard(
    download: DownloadState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDeleteIncomplete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(download.fileName.substringAfterLast("/"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            if (download.isDownloading) {
                LinearProgressIndicator(progress = { download.progress }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(4.dp))
                Text(
                    "${(download.progress * 100).toInt()}% · ${formatFileSize(download.downloadedBytes)} / ${formatFileSize(download.totalBytes)} · ${formatDownloadSpeed(download.speedBytesPerSecond)}",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onPause) { Text(stringResource(R.string.pause)) }
                    OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
                }
            } else if (download.isPaused) {
                Text(
                    stringResource(
                        R.string.dl_paused_fmt,
                        formatFileSize(download.downloadedBytes),
                        formatFileSize(download.totalBytes)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = WarpedTheme.extendedColors.warning,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onResume) { Text(stringResource(R.string.resume)) }
                    OutlinedButton(onClick = onDeleteIncomplete) { Text(stringResource(R.string.delete)) }
                }
            } else {
                Text(
                    download.error ?: stringResource(R.string.dl_interrupted_fmt, formatFileSize(download.downloadedBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onResume) { Text(stringResource(R.string.retry)) }
                    OutlinedButton(onClick = onDeleteIncomplete) { Text(stringResource(R.string.delete_partial_file)) }
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes.toDouble() / (1024L * 1024 * 1024))
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes.toDouble() / (1024 * 1024))
    bytes >= 1024 -> "%.1f KB".format(bytes.toDouble() / 1024)
    else -> "$bytes B"
}

private fun formatDownloadSpeed(bytesPerSecond: Long): String =
    if (bytesPerSecond > 0) "${formatFileSize(bytesPerSecond)}/s" else "--/s"
