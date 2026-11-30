package com.warped.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.data.local.apiserver.LocalApiPreferences
import com.warped.data.local.apiserver.LocalApiStatus

/** Settings › "Local API server": on/off, port, LAN + key, base URL and a curl example. */
@Composable
internal fun LocalApiServerCard(
    state: LocalApiUiState,
    onEnabledChange: (Boolean) -> Unit,
    onPortChange: (String) -> Unit,
    onLanChange: (Boolean) -> Unit,
    onRegenerateKey: () -> Unit,
) {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val showDetails = expanded || state.running
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.local_api_title), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(2.dp))
                    val summary = when (val st = state.status) {
                        is LocalApiStatus.Running -> stringResource(R.string.settings_api_running_fmt, st.port)
                        is LocalApiStatus.Failed -> stringResource(R.string.local_api_status_failed, st.reason)
                        LocalApiStatus.Stopped -> stringResource(R.string.settings_api_stopped_summary)
                    }
                    val summaryColor = when (state.status) {
                        is LocalApiStatus.Running -> MaterialTheme.colorScheme.primary
                        is LocalApiStatus.Failed -> MaterialTheme.colorScheme.error
                        LocalApiStatus.Stopped -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Text(summary, style = MaterialTheme.typography.bodySmall, color = summaryColor)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = state.running,
                    enabled = state.running || state.portValid,
                    onCheckedChange = {
                        onEnabledChange(it)
                        if (it) expanded = true
                    },
                )
                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = if (showDetails) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = stringResource(if (showDetails) R.string.settings_collapse else R.string.settings_expand),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            AnimatedVisibility(
                visible = showDetails,
                enter = expandVertically(),
                exit = shrinkVertically(),
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    Text(
                        stringResource(R.string.local_api_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    StatusLine(state)

                    OutlinedTextField(
                        value = state.portText,
                        onValueChange = onPortChange,
                        label = { Text(stringResource(R.string.local_api_port)) },
                        singleLine = true,
                        enabled = !state.running,
                        isError = !state.portValid,
                        supportingText = if (!state.portValid) {
                            { Text(stringResource(R.string.local_api_port_invalid, LocalApiPreferences.MIN_PORT, LocalApiPreferences.MAX_PORT)) }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )

                    SwitchRow(
                        label = stringResource(R.string.local_api_lan),
                        checked = state.lanAccess,
                        enabled = !state.running,
                        onChange = onLanChange,
                    )
                    if (state.lanAccess) {
                        Text(
                            stringResource(R.string.local_api_lan_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.local_api_key), style = MaterialTheme.typography.labelLarge)
                        state.apiKey?.let { key ->
                            MonoBlock(key)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { copy(context, key) }) { Text(stringResource(R.string.local_api_copy)) }
                                TextButton(onClick = onRegenerateKey, enabled = !state.running) {
                                    Text(stringResource(R.string.local_api_key_regenerate))
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    state.baseUrl?.let { url ->
                        Text(stringResource(R.string.local_api_base_url), style = MaterialTheme.typography.labelLarge)
                        MonoBlock(url)
                        TextButton(onClick = { copy(context, url) }) { Text(stringResource(R.string.local_api_copy)) }
                    }
                    state.curlExample?.let { curl ->
                        Text(stringResource(R.string.local_api_example), style = MaterialTheme.typography.labelLarge)
                        MonoBlock(curl)
                        TextButton(onClick = { copy(context, curl) }) { Text(stringResource(R.string.local_api_copy)) }
                    }
                    Text(
                        stringResource(R.string.local_api_busy_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(state: LocalApiUiState) {
    val (text, color) = when (val status = state.status) {
        is LocalApiStatus.Running -> stringResource(
            R.string.local_api_status_running,
            status.config.bindHost,
            status.port,
        ) to MaterialTheme.colorScheme.primary
        is LocalApiStatus.Failed -> stringResource(R.string.local_api_status_failed, status.reason) to
            MaterialTheme.colorScheme.error
        LocalApiStatus.Stopped -> stringResource(R.string.local_api_status_stopped) to
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    Text(
        state.modelId?.let { stringResource(R.string.local_api_model, it) }
            ?: stringResource(R.string.local_api_no_model),
        style = MaterialTheme.typography.bodySmall,
        color = if (state.modelId == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun MonoBlock(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(8.dp),
        )
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText("Warped Local API", text))
    // API 33+ shows its own clipboard confirmation; avoid a duplicate.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.local_api_copied, Toast.LENGTH_SHORT).show()
    }
}
