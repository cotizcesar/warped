package com.warped.ui.selector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.warped.R
import com.warped.data.local.imagegen.ImageBundles
import com.warped.data.local.musicgen.MusicBundles
import com.warped.data.local.voicegen.VoiceBundles
import java.util.Locale

/**
 * Adds the Creative Studio models section (Image · Voice · Music) to a
 * [androidx.compose.foundation.lazy.LazyColumn] inside the Models Hub.
 */
fun LazyListScope.creativeModelsSection(
    ui: CreativeModelsUiState,
    imageSupported: Boolean,
    vm: CreativeModelsViewModel,
) {
    item(key = "creative-models-header") {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 12.dp),
        ) {
            Text(
                text = stringResource(R.string.creative_models_section_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (imageSupported) {
                    FilterChip(
                        selected = ui.selectedTab == CreativeModalityTab.IMAGE,
                        onClick = { vm.selectTab(CreativeModalityTab.IMAGE) },
                        label = {
                            Text("${stringResource(R.string.creative_tab_image)} (${ImageBundles.ALL.size})")
                        },
                        leadingIcon = {
                            Icon(Icons.Outlined.Image, null, modifier = Modifier.size(16.dp))
                        },
                    )
                }
                FilterChip(
                    selected = ui.selectedTab == CreativeModalityTab.VOICE,
                    onClick = { vm.selectTab(CreativeModalityTab.VOICE) },
                    label = {
                        Text("${stringResource(R.string.creative_tab_voice)} (${VoiceBundles.ALL.size})")
                    },
                    leadingIcon = {
                        Icon(Icons.Filled.RecordVoiceOver, null, modifier = Modifier.size(16.dp))
                    },
                )
                FilterChip(
                    selected = ui.selectedTab == CreativeModalityTab.MUSIC,
                    onClick = { vm.selectTab(CreativeModalityTab.MUSIC) },
                    label = {
                        Text("${stringResource(R.string.creative_tab_music)} (${MusicBundles.ALL.size})")
                    },
                    leadingIcon = {
                        Icon(Icons.Filled.MusicNote, null, modifier = Modifier.size(16.dp))
                    },
                )
            }
        }
    }

    val effectiveTab = if (!imageSupported && ui.selectedTab == CreativeModalityTab.IMAGE) {
        CreativeModalityTab.VOICE
    } else {
        ui.selectedTab
    }

    when (effectiveTab) {
        CreativeModalityTab.IMAGE -> {
            items(ImageBundles.ALL, key = { "cimg-${it.id}" }) { bundle ->
                val installed = bundle.id in ui.installedImageIds
                val active = ui.activeImageId == bundle.id
                val dl = ui.downloads[bundle.id]
                CreativeModelCard(
                    title = bundle.displayName,
                    subtitle = bundle.tagline.get(),
                    engineBadge = bundle.engine.label,
                    sizeLabel = formatSizeBytes(bundle.totalBytes),
                    extraMeta = "${bundle.resolution}px · ${bundle.steps}× · ${bundle.license}",
                    installed = installed,
                    active = active,
                    download = dl,
                    onDownload = { vm.downloadImage(bundle) },
                    onCancel = { vm.cancelImage(bundle) },
                    onSelect = { vm.selectActiveImage(bundle.id) },
                    onDelete = { vm.deleteImage(bundle) },
                )
            }
        }
        CreativeModalityTab.VOICE -> {
            items(VoiceBundles.ALL, key = { "cvoice-${it.id}" }) { bundle ->
                val installed = bundle.id in ui.installedVoiceIds
                val active = ui.activeVoiceId == bundle.id
                val dl = ui.downloads[bundle.id]
                CreativeModelCard(
                    title = bundle.displayName,
                    subtitle = bundle.tagline.get(),
                    engineBadge = bundle.architecture.label,
                    sizeLabel = formatSizeBytes(bundle.totalBytes),
                    extraMeta = "${bundle.sampleRate / 1000} kHz · ${bundle.styles.size}× · ${bundle.languages.take(5).joinToString("/").uppercase(Locale.US)}",
                    installed = installed,
                    active = active,
                    download = dl,
                    onDownload = { vm.downloadVoice(bundle) },
                    onCancel = { vm.cancelVoice(bundle) },
                    onSelect = { vm.selectActiveVoice(bundle.id) },
                    onDelete = { vm.deleteVoice(bundle) },
                )
            }
        }
        CreativeModalityTab.MUSIC -> {
            items(MusicBundles.ALL, key = { "cmusic-${it.id}" }) { bundle ->
                val installed = bundle.id in ui.installedMusicIds
                val active = ui.activeMusicId == bundle.id
                val dl = ui.downloads[bundle.id]
                CreativeModelCard(
                    title = bundle.displayName,
                    subtitle = bundle.tagline.get(),
                    engineBadge = "ONNX · MusicGen",
                    sizeLabel = formatSizeBytes(bundle.totalBytes),
                    extraMeta = "${bundle.sampleRate / 1000} kHz · ${bundle.license}",
                    installed = installed,
                    active = active,
                    download = dl,
                    onDownload = { vm.downloadMusic(bundle) },
                    onCancel = { vm.cancelMusic(bundle) },
                    onSelect = { vm.selectActiveMusic(bundle.id) },
                    onDelete = { vm.deleteMusic(bundle) },
                )
            }
        }
    }
}

@Composable
private fun CreativeModelCard(
    title: String,
    subtitle: String,
    engineBadge: String,
    sizeLabel: String,
    extraMeta: String,
    installed: Boolean,
    active: Boolean,
    download: CreativeDownloadProgress?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    val downloading = download?.running == true
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (installed && active) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
        ),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                ) {
                    Text(
                        text = engineBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = extraMeta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (downloading) {
                val total = download.total.coerceAtLeast(1L)
                val pct = (download.done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "${formatSizeBytes(download.done)} / ${formatSizeBytes(total)} (${(pct * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = onCancel) {
                        Icon(Icons.Filled.Close, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.cancel))
                    }
                }
            } else if (installed) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (active) {
                        AssistChip(
                            onClick = {},
                            label = { Text(stringResource(R.string.creative_model_active)) },
                            leadingIcon = {
                                Icon(Icons.Filled.CheckCircle, null, modifier = Modifier.size(16.dp))
                            },
                        )
                    } else {
                        Button(onClick = onSelect) {
                            Text(stringResource(R.string.creative_model_use))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete))
                    }
                }
            } else {
                val errMsg = download?.error
                if (!errMsg.isNullOrBlank()) {
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Button(onClick = onDownload) {
                    Icon(Icons.Filled.Download, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.creative_model_download))
                }
            }
        }
    }
}

internal fun formatSizeBytes(bytes: Long): String {
    if (bytes >= 1_000_000_000L) {
        return String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    }
    return String.format(Locale.US, "%.0f MB", bytes / 1_000_000.0)
}
