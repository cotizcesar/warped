package com.warped.ui.huggingface

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.warped.R
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.data.local.download.DownloadState
import com.warped.data.repository.AllowlistedModel
import com.warped.ui.components.ActiveDownloadContent
import com.warped.ui.components.CapabilityIconBadge
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.components.formatFileSize

/**
 * Phase 49 (DEL-05): static model catalog, plus an opt-in "Search Hugging
 * Face" tab ([HfSearchContent]) for uncurated LiteRT-LM repos.
 *
 * One card per `model_allowlist.json` catalog entry — no text field, no
 * timed query, no gated-model branch, no external link. Downloads reuse the
 * inline progress pattern backed by ModelDownloadManager/Worker with no
 * Authorization header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HuggingFaceScreen(
    viewModel: CatalogViewModel = hiltViewModel(),
    onNavigateToModels: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val activationError by viewModel.error.collectAsStateWithLifecycle()
    LaunchedEffect(activationError) {
        activationError?.let { msg ->
            snackbarHostState.showSnackbar(message = msg)
            viewModel.clearError()
        }
    }

    Scaffold(
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.hf_catalog)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateToModels) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back_to_models))
                    }
                }
            )
        }
    ) { padding ->
        CatalogAndSearchContent(
            viewModel = viewModel,
            modifier = Modifier.fillMaxSize().padding(padding),
        )
    }
}

/**
 * Reusable Catalog + Hugging Face search body embedded directly inside the
 * Unified Models Hub (no duplicate Scaffold/TopAppBar or nested TabRow).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogAndSearchContent(
    modifier: Modifier = Modifier,
    viewModel: CatalogViewModel = hiltViewModel(),
) {
    var selectedMode by rememberSaveable { mutableIntStateOf(TAB_CATALOG) }
    val downloadStates by viewModel.downloadStates.collectAsStateWithLifecycle()
    val downloadedFileNames by viewModel.downloadedFileNames.collectAsStateWithLifecycle()

    Column(modifier = modifier) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            SegmentedButton(
                selected = selectedMode == TAB_CATALOG,
                onClick = { selectedMode = TAB_CATALOG },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                label = { Text(stringResource(R.string.hf_tab_catalog), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
            SegmentedButton(
                selected = selectedMode == TAB_SEARCH,
                onClick = { selectedMode = TAB_SEARCH },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                label = { Text(stringResource(R.string.hf_tab_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
        if (selectedMode == TAB_SEARCH) {
            HfSearchContent(viewModel = hiltViewModel<HfSearchViewModel>())
        } else if (viewModel.models.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(R.string.hf_load_failed),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        } else {
            val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
            val (deviceTotalGb, lowRam) = remember {
                val am = appContext.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val info = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
                (info.totalMem / (1024f * 1024f * 1024f)) to
                    com.warped.data.local.inference.LowRamDevice.isLowRam(appContext)
            }
            val recommended = remember(viewModel.models, deviceTotalGb, lowRam) {
                com.warped.domain.model.LowRamCatalog.recommendedFor(viewModel.models, deviceTotalGb, lowRam)
            }
            val rest = remember(viewModel.models, recommended) {
                viewModel.models.filter { it !in recommended }
            }
            val downloaded = remember(rest, downloadedFileNames) {
                rest.filter { it.modelFile in downloadedFileNames }
            }
            val available = remember(rest, downloadedFileNames) {
                rest.filter { it.modelFile !in downloadedFileNames }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp)
            ) {
                if (recommended.isNotEmpty()) {
                    item(key = "section-recommended", contentType = "section_header") {
                        CatalogSectionHeader(
                            title = stringResource(R.string.hf_section_recommended),
                            count = recommended.size
                        )
                    }
                    items(recommended, key = { "rec-${it.name}" }, contentType = { "model_card" }) { entry ->
                        val downloadId = remember(entry) { viewModel.downloadId(entry) }
                        val onDevice = entry.modelFile in downloadedFileNames
                        CatalogCardItem(
                            entry = entry,
                            downloadId = downloadId,
                            downloadState = downloadStates[downloadId],
                            viewModel = viewModel,
                            isOnDevice = onDevice,
                            onDeleteDownloaded = { viewModel.deleteDownloaded(entry) }
                        )
                    }
                }
                if (downloaded.isNotEmpty()) {
                    item(key = "section-downloaded", contentType = "section_header") {
                        CatalogSectionHeader(
                            title = stringResource(R.string.hf_section_downloaded),
                            count = downloaded.size
                        )
                    }
                    items(downloaded, key = { "dl-${it.name}" }, contentType = { "model_card" }) { entry ->
                        val downloadId = remember(entry) { viewModel.downloadId(entry) }
                        CatalogCardItem(
                            entry = entry,
                            downloadId = downloadId,
                            downloadState = downloadStates[downloadId],
                            viewModel = viewModel,
                            isOnDevice = true,
                            onDeleteDownloaded = { viewModel.deleteDownloaded(entry) }
                        )
                    }
                }
                if (available.isNotEmpty()) {
                    item(key = "section-available", contentType = "section_header") {
                        CatalogSectionHeader(
                            title = stringResource(R.string.hf_section_available),
                            count = available.size
                        )
                    }
                    items(available, key = { "av-${it.name}" }, contentType = { "model_card" }) { entry ->
                        val downloadId = remember(entry) { viewModel.downloadId(entry) }
                        CatalogCardItem(
                            entry = entry,
                            downloadId = downloadId,
                            downloadState = downloadStates[downloadId],
                            viewModel = viewModel,
                            isOnDevice = false
                        )
                    }
                }
            }
        }
    }
}

private const val TAB_CATALOG = 0
private const val TAB_SEARCH = 1

@Composable
private fun CatalogSectionHeader(title: String, count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CatalogCardItem(
    entry: AllowlistedModel,
    downloadId: String,
    downloadState: DownloadState?,
    viewModel: CatalogViewModel,
    isOnDevice: Boolean,
    onDeleteDownloaded: () -> Unit = {},
) {
    CatalogModelCard(
        entry = entry,
        downloadState = downloadState,
        isOnDevice = isOnDevice,
        onDownload = { viewModel.startDownload(entry) },
        onCancel = { viewModel.cancelDownload(downloadId) },
        onPause = { viewModel.pauseDownload(downloadId) },
        onResume = { viewModel.resumeDownload(downloadId) },
        onRetry = { viewModel.resumeDownload(downloadId) },
        onDeleteDownloaded = onDeleteDownloaded,
    )
}

/**
 * Pure helper joining the Spanish catalog-card details (RAM guidance + purpose
 * blurb). Returns null when both fields are absent/blank — the card then
 * renders with no expand affordance. Unit-testable on the JVM.
 */
fun expandedText(entry: AllowlistedModel): String? {
    val parts = listOfNotNull(
        entry.ramNote?.takeIf { it.isNotBlank() },
        entry.blurb?.takeIf { it.isNotBlank() }
    )
    return if (parts.isEmpty()) null else parts.joinToString(separator = "\n")
}

/**
 * Title end-padding (quick plan 2026-09-28, unified download look): the
 * active download cluster is gone (Cancel only, rendered in the shared
 * [ActiveDownloadContent] section below), so the title row always reserves
 * the 52dp idle/downloaded/failed icon slot. The [active] parameter is
 * retained for call-site stability; both states return 52.
 */
@Suppress("UNUSED_PARAMETER")
fun titleEndPaddingDp(active: Boolean): Int = 52

/**
 * Pure on-device/session downloaded rule: true when the in-session
 * WorkManager state is terminal-complete (non-null, not active, no error,
 * progress >= 1f) OR the file is already on-device. JVM-testable.
 */
fun isEffectivelyDownloaded(downloadState: DownloadState?, isOnDevice: Boolean): Boolean {
    val active = downloadState != null &&
        (downloadState.isDownloading || downloadState.isPaused) &&
        downloadState.error != "Cancelled"
    val sessionDownloaded = downloadState != null && !active &&
        downloadState.error == null && downloadState.progress >= 1f
    return sessionDownloaded || isOnDevice
}

@Composable
private fun CatalogModelCard(
    entry: AllowlistedModel,
    downloadState: DownloadState?,
    isOnDevice: Boolean = false,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit = {},
    onDeleteDownloaded: () -> Unit = {},
) {
    // A "Cancelled" error is terminal-idle: the partial file is deleted and a
    // fresh Download restarts cleanly. Non-null takeIfs below (instead of
    // `active && downloadState != null` chains) so nullability is proven
    // once at the source — no redundant checks downstream.
    val activeDownload: DownloadState? = downloadState?.takeIf {
        (it.isDownloading || it.isPaused) && it.error != "Cancelled"
    }
    val active = activeDownload != null
    val downloaded = isEffectivelyDownloaded(downloadState, isOnDevice)
    val failed = !active && !downloaded &&
        downloadState?.error != null && downloadState.error != "Cancelled"
    val failureError: String? = downloadState?.error?.takeIf { failed && it != "Cancelled" }
    var showCancelConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val details = remember(entry) { expandedText(entry) }
    val expandable = details != null

    if (showDeleteConfirm) {
        WarpedAlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.delete_model_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.delete_model_message,
                        entry.displayName,
                        formatFileSize(entry.sizeInBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { showDeleteConfirm = false; onDeleteDownloaded() }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.cancel)) } }
        )
    }

    if (showCancelConfirm) {
        WarpedAlertDialog(
            onDismissRequest = { showCancelConfirm = false },
            title = { Text(stringResource(R.string.hf_cancel_title)) },
            text = { Text(stringResource(R.string.hf_cancel_msg)) },
            confirmButton = {
                TextButton(
                    onClick = { showCancelConfirm = false; onCancel() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.hf_cancel_dl)) }
            },
            dismissButton = { TextButton(onClick = { showCancelConfirm = false }) { Text(stringResource(R.string.hf_keep)) } }
        )
    }

    // Unified card shared with Models & Endpoints — the header always
    // shows the full title/meta/capability block (same as Available
    // cards). For downloaded cards the delete icon stays in the header
    // trailing slot and the Use-in-chat CTA renders full-width at the
    // BOTTOM of the card (downloadContent slot below), so every card is
    // distinguishable by name and the action sits where the thumb expects
    // it.
    com.warped.ui.components.ModelCard(
        title = entry.displayName,
        sizeText = formatFileSize(entry.sizeInBytes),
        ramText = entry.ramNote,
        textBadge = entry.capabilities.text,
        vision = entry.capabilities.vision,
        audio = entry.capabilities.audio,
        reasoning = entry.capabilities.supportsThinking,
        tools = entry.capabilities.supportsFunctionCalling,
        expandable = expandable,
        trailingActions = {
            if (entry.comingSoon) {
                // Coming-soon entries list for discovery but expose no
                // actions — their pipeline doesn't exist in the app yet.
                // Never downloadable, never deletable, never usable.
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Text(
                        text = stringResource(R.string.catalog_coming_soon),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            } else if (downloaded) {
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else if (activeDownload == null) {
                CatalogDownloadActions(
                    downloadState = downloadState,
                    downloaded = false,
                    failed = failed,
                    onDownload = onDownload
                )
            }
        },
        downloadContent = {
            // Coming-soon: no download CTA ever (nothing to download into).
            if (!entry.comingSoon) {
            // Active download: shared linear-bar + status-line + Cancel look.
            // Cancel goes through the cancel-confirm dialog — cancelling
            // deletes the partial file (see dialog copy).
            if (activeDownload != null) {
                Spacer(Modifier.height(12.dp))
                ActiveDownloadContent(
                    download = activeDownload,
                    onCancel = { showCancelConfirm = true },
                    onDeleteIncomplete = { showCancelConfirm = true },
                    onPause = onPause,
                    onResume = onResume,
                    onRetry = onRetry
                )
            }
            } // end if (!entry.comingSoon)
        },
        // Retained error text (icon form keeps the message for a11y;
        // retry = download icon tap).
        errorText = failureError,
        detailsContent = {
            // Blurb constrained to two lines, separated above and below so
            // it never blends into the header or the table. RAM guidance
            // lives next to the size pill; the file name is intentionally
            // not shown.
            if (!entry.blurb.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = entry.blurb,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // Coming-soon reason line (only on coming-soon entries).
            val soonNote = entry.localizedComingSoonNote()
            if (entry.comingSoon && !soonNote.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = soonNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    )
}

/**
 * Download-state icon cluster (unified download look, quick plan
 * 2026-09-28): downloaded status or idle download / error retry only. The
 * active pause/resume/cancel cluster is gone — active downloads render in
 * the shared ActiveDownloadContent section with Cancel only (D1).
 */
@Composable
private fun CatalogDownloadActions(
    downloadState: DownloadState?,
    downloaded: Boolean,
    failed: Boolean,
    onDownload: () -> Unit
) {
    when {
        downloaded -> Box(
            modifier = Modifier.size(48.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = stringResource(R.string.hf_downloaded),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp)
            )
        }
        else -> IconButton(onClick = onDownload) {
            Icon(
                imageVector = Icons.Filled.Download,
                contentDescription = stringResource(R.string.hf_download_model),
                tint = if (failed) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                }
            )
        }
    }
}

