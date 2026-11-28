package com.warped.ui.models

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.data.local.storage.StorageSnapshot
import com.warped.ui.components.WarpedAlertDialog
import com.warped.ui.components.formatFileSize

/**
 * Storage manager card (Models screen): space used by models vs free
 * device space, partial-download cleanup and the LiteRT-LM compiled cache.
 * Both destructive actions confirm first.
 */
@Composable
internal fun ModelStorageCard(
    storage: StorageSnapshot,
    isBusy: Boolean,
    onDeletePartials: () -> Unit,
    onClearCache: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmPartials by remember { mutableStateOf(false) }
    var confirmCache by remember { mutableStateOf(false) }

    if (confirmPartials) {
        WarpedAlertDialog(
            onDismissRequest = { confirmPartials = false },
            title = { Text(stringResource(R.string.storage_delete_partials)) },
            text = {
                Text(
                    stringResource(
                        R.string.storage_delete_partials_confirm_fmt,
                        storage.partialCount,
                        formatFileSize(storage.partialBytes)
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmPartials = false
                    onDeletePartials()
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmPartials = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    if (confirmCache) {
        WarpedAlertDialog(
            onDismissRequest = { confirmCache = false },
            title = { Text(stringResource(R.string.storage_clear_cache)) },
            text = { Text(stringResource(R.string.storage_clear_cache_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmCache = false
                    onClearCache()
                }) { Text(stringResource(R.string.storage_clear_cache), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmCache = false }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Storage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.storage_title), style = MaterialTheme.typography.titleMedium)
            }
            val used = storage.deviceTotalBytes - storage.freeBytes
            if (storage.deviceTotalBytes > 0) {
                LinearProgressIndicator(
                    progress = { (used.toFloat() / storage.deviceTotalBytes).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                stringResource(R.string.storage_models_used_fmt, formatFileSize(storage.modelsBytes)),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                stringResource(
                    R.string.storage_free_fmt,
                    formatFileSize(storage.freeBytes),
                    formatFileSize(storage.deviceTotalBytes)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            StorageActionRow(
                label = if (storage.partialCount > 0) {
                    stringResource(
                        R.string.storage_partials_fmt,
                        storage.partialCount,
                        formatFileSize(storage.partialBytes)
                    )
                } else {
                    stringResource(R.string.storage_partials_none)
                },
                action = stringResource(R.string.storage_delete_partials),
                enabled = !isBusy && storage.partialCount > 0,
                onClick = { confirmPartials = true }
            )
            StorageActionRow(
                label = stringResource(R.string.storage_cache_fmt, formatFileSize(storage.compiledCacheBytes)),
                action = stringResource(R.string.storage_clear_cache),
                enabled = !isBusy && storage.compiledCacheBytes > 0,
                onClick = { confirmCache = true }
            )
        }
    }
}

@Composable
private fun StorageActionRow(
    label: String,
    action: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(Modifier.size(8.dp))
        OutlinedButton(onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.small) {
            Text(action, style = MaterialTheme.typography.labelMedium)
        }
    }
}

/**
 * Import progress (streamed copy). Determinate when the provider reported
 * a size, indeterminate otherwise; always cancellable.
 */
@Composable
internal fun ImportProgressRow(
    progress: Float,
    copiedBytes: Long,
    totalBytes: Long,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (totalBytes > 0) {
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f).padding(top = 8.dp)) {
                Text(
                    if (totalBytes > 0) {
                        stringResource(R.string.models_importing_fmt, (progress * 100).toInt())
                    } else {
                        stringResource(R.string.import_in_progress)
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    if (totalBytes > 0) {
                        stringResource(R.string.import_progress_bytes_fmt, formatFileSize(copiedBytes), formatFileSize(totalBytes))
                    } else {
                        stringResource(R.string.import_progress_unknown_fmt, formatFileSize(copiedBytes))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onCancel) {
                Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.import_cancel_cd))
            }
        }
    }
}
