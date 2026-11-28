package com.warped.ui.huggingface

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R
import com.warped.data.local.download.DownloadState
import com.warped.data.remote.huggingface.HfModelFile
import com.warped.data.remote.huggingface.HfRepoSummary
import com.warped.data.remote.huggingface.shortDate
import com.warped.data.repository.HfSearchError
import com.warped.domain.model.DeviceFit
import com.warped.ui.components.ActiveDownloadContent
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.components.formatFileSize
import java.text.NumberFormat

/** "Search Hugging Face" tab body: query field + uncurated LiteRT-LM repo list. */
@Composable
fun HfSearchContent(
    viewModel: HfSearchViewModel,
    modifier: Modifier = Modifier,
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val expandedRepo by viewModel.expandedRepo.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val downloadedFileNames by viewModel.downloadedFileNames.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        item(key = "hf-search-field") {
            OutlinedTextField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.hf_search_hint)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.hf_search_clear))
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        item(key = "hf-disclaimer") {
            Text(
                text = stringResource(R.string.hf_search_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        when (val s = state) {
            HfSearchUiState.Loading -> item(key = "hf-loading") { CenteredBox { CircularProgressIndicator() } }
            HfSearchUiState.Empty -> item(key = "hf-empty") {
                CenteredBox {
                    Text(
                        text = if (query.isBlank()) {
                            stringResource(R.string.hf_search_empty)
                        } else {
                            stringResource(R.string.hf_search_empty_fmt, query.trim())
                        },
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            is HfSearchUiState.Error -> item(key = "hf-error") {
                ErrorState(error = s.error, onRetry = viewModel::retry)
            }
            is HfSearchUiState.Results -> items(s.repos, key = { "hf-${it.id}" }) { repo ->
                HfRepoCard(
                    repo = repo,
                    expanded = expandedRepo == repo.id,
                    filesState = files[repo.id],
                    downloadStates = downloadStates,
                    downloadedFileNames = downloadedFileNames,
                    viewModel = viewModel,
                )
            }
        }
    }
}

@Composable
private fun CenteredBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun errorMessage(error: HfSearchError): String = when (error) {
    HfSearchError.Offline -> stringResource(R.string.hf_err_offline)
    HfSearchError.RateLimited -> stringResource(R.string.hf_err_rate)
    HfSearchError.NotFound -> stringResource(R.string.hf_err_not_found)
    HfSearchError.Malformed -> stringResource(R.string.hf_err_malformed)
    is HfSearchError.Http -> stringResource(R.string.hf_err_http_fmt, error.code)
}

@Composable
private fun ErrorState(error: HfSearchError, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = errorMessage(error),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRetry) { Text(stringResource(R.string.hf_retry)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HfRepoCard(
    repo: HfRepoSummary,
    expanded: Boolean,
    filesState: HfFilesUiState?,
    downloadStates: Map<String, DownloadState>,
    downloadedFileNames: Set<String>,
    viewModel: HfSearchViewModel,
) {
    val numberFormat = remember { NumberFormat.getIntegerInstance() }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium,
        onClick = { viewModel.toggleRepo(repo.id) },
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = repo.id,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(if (expanded) R.string.hf_collapse else R.string.hf_expand),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Pill(
                    text = stringResource(R.string.hf_not_verified),
                    container = MaterialTheme.colorScheme.tertiaryContainer,
                    content = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                if (repo.isGated) {
                    Pill(
                        text = stringResource(R.string.hf_gated),
                        container = MaterialTheme.colorScheme.errorContainer,
                        content = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            val meta = listOfNotNull(
                stringResource(R.string.hf_downloads_fmt, numberFormat.format(repo.downloads)),
                stringResource(R.string.hf_likes_fmt, numberFormat.format(repo.likes)),
                repo.license?.let { stringResource(R.string.hf_license_fmt, it) }
                    ?: stringResource(R.string.hf_license_unknown),
                shortDate(repo.lastModified)?.let { stringResource(R.string.hf_updated_fmt, it) },
            )
            Text(
                text = meta.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (repo.isGated) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.hf_gated_msg),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                when (filesState) {
                    null, HfFilesUiState.Loading -> CenteredBox { CircularProgressIndicator(Modifier.size(28.dp)) }
                    is HfFilesUiState.Error -> ErrorState(filesState.error) { viewModel.loadFiles(repo.id) }
                    is HfFilesUiState.Loaded -> if (filesState.files.isEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = stringResource(R.string.hf_no_files),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        filesState.files.forEach { file ->
                            val id = hfDownloadId(repo.id, file)
                            HfFileRow(
                                repo = repo,
                                file = file,
                                fit = viewModel.fitFor(file),
                                downloadState = downloadStates[id],
                                isOnDevice = file.fileName in downloadedFileNames,
                                onDownload = { viewModel.startDownload(repo, file) },
                                onCancel = { viewModel.cancelDownload(id) },
                                onPause = { viewModel.pauseDownload(id) },
                                onResume = { viewModel.resumeDownload(id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Pill(text: String, container: Color, content: Color) {
    Surface(shape = MaterialTheme.shapes.small, color = container) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = content,
            maxLines = 1,
        )
    }
}

@Composable
private fun HfFileRow(
    repo: HfRepoSummary,
    file: HfModelFile,
    fit: DeviceFit,
    downloadState: DownloadState?,
    isOnDevice: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
) {
    val activeDownload = downloadState?.takeIf {
        (it.isDownloading || it.isPaused) && it.error != "Cancelled"
    }
    val downloaded = isEffectivelyDownloaded(downloadState, isOnDevice)
    val failedError = downloadState?.error?.takeIf {
        activeDownload == null && !downloaded && it != "Cancelled"
    }
    var showCancelConfirm by remember { mutableStateOf(false) }

    if (showCancelConfirm) {
        WarpedAlertDialog(
            onDismissRequest = { showCancelConfirm = false },
            title = { Text(stringResource(R.string.hf_cancel_title)) },
            text = { Text(stringResource(R.string.hf_cancel_msg)) },
            confirmButton = {
                TextButton(
                    onClick = { showCancelConfirm = false; onCancel() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.hf_cancel_dl)) }
            },
            dismissButton = {
                TextButton(onClick = { showCancelConfirm = false }) { Text(stringResource(R.string.hf_keep)) }
            },
        )
    }

    Column(modifier = Modifier.padding(top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.path,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatFileSize(file.sizeBytes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FitHint(fit)
            }
            when {
                downloaded -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.hf_on_device),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                activeDownload != null -> Unit
                else -> IconButton(onClick = onDownload, enabled = canDownload(repo, file)) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = stringResource(R.string.hf_download_model),
                        tint = when {
                            !canDownload(repo, file) -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            failedError != null -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        },
                    )
                }
            }
        }
        if (activeDownload != null) {
            Spacer(Modifier.height(8.dp))
            ActiveDownloadContent(
                download = activeDownload,
                onCancel = { showCancelConfirm = true },
                onDeleteIncomplete = { showCancelConfirm = true },
                onPause = onPause,
                onResume = onResume,
                onRetry = onResume,
            )
        }
        if (failedError != null) {
            Text(
                text = failedError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun FitHint(fit: DeviceFit) {
    val (text, color) = when (fit) {
        DeviceFit.GOOD -> stringResource(R.string.hf_fit_good) to MaterialTheme.colorScheme.primary
        DeviceFit.TIGHT -> stringResource(R.string.hf_fit_tight) to MaterialTheme.colorScheme.tertiary
        DeviceFit.TOO_LARGE -> stringResource(R.string.hf_fit_too_large) to MaterialTheme.colorScheme.error
        DeviceFit.UNKNOWN -> return
    }
    Text(text = text, style = MaterialTheme.typography.labelSmall, color = color)
}
