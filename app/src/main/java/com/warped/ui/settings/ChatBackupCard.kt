package com.warped.ui.settings

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.data.backup.BackupError
import com.warped.data.backup.BackupOutcome
import java.time.LocalDate

/** Settings › App card: "Back up chats" (SAF create) and "Restore chats" (SAF open). */
@Composable
internal fun ChatBackupCard(
    state: ChatBackupUiState,
    onIncludeImagesChange: (Boolean) -> Unit,
    onBackup: (android.net.Uri) -> Unit,
    onRestore: (android.net.Uri) -> Unit,
) {
    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) onBackup(uri) }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onRestore(uri) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(stringResource(R.string.settings_backup_title), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.settings_backup_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = state.includeImages,
                        enabled = !state.busy,
                        role = Role.Switch,
                        onValueChange = onIncludeImagesChange,
                    )
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.settings_backup_include_images),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = state.includeImages, onCheckedChange = null, enabled = !state.busy)
            }
            TextButton(
                enabled = !state.busy,
                onClick = { createLauncher.launch("warped-chats-${LocalDate.now()}.json") },
            ) { Text(stringResource(R.string.settings_backup_action)) }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )

            Text(stringResource(R.string.settings_restore_title), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.settings_restore_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !state.busy,
                    // Some providers label .json as octet-stream or text; accept those too.
                    onClick = { openLauncher.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
                ) { Text(stringResource(R.string.settings_restore_action)) }
                if (state.busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
        }
    }
}

/** Snackbar copy for a finished backup / restore. */
internal fun backupOutcomeMessage(context: Context, outcome: BackupOutcome, wasRestore: Boolean): String =
    when (outcome) {
        is BackupOutcome.Exported ->
            context.resources.getQuantityString(R.plurals.backup_done, outcome.conversations, outcome.conversations)
        is BackupOutcome.Imported ->
            context.resources.getQuantityString(R.plurals.restore_done, outcome.conversations, outcome.conversations)
        is BackupOutcome.Failed -> context.getString(
            when (outcome.error) {
                BackupError.MALFORMED -> R.string.restore_error_malformed
                BackupError.NOT_A_BACKUP -> R.string.restore_error_not_backup
                BackupError.UNSUPPORTED_VERSION -> R.string.restore_error_version
                BackupError.TOO_LARGE -> R.string.restore_error_too_large
                null -> if (wasRestore) R.string.restore_failed else R.string.backup_failed
            },
        )
    }
