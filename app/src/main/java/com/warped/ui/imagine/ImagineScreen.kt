package com.warped.ui.imagine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.warped.R
import com.warped.data.local.imagegen.ImageBundles
import com.warped.ui.chat.ContentReport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Local text-to-image (SD-Turbo on LiteRT CPU). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImagineScreen(
    viewModel: ImagineViewModel = hiltViewModel(),
    onBack: () -> Unit = {},
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val bundle = ImageBundles.SD_TURBO

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.imagine_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 110.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    !ui.supported -> InfoCard(stringResource(R.string.imagine_unsupported))
                    !ui.installed -> DownloadCard(ui, bundle, onDownload = viewModel::download, onCancel = viewModel::cancelDownload)
                    else -> GenerateSection(ui, viewModel)
                }
            }
            if (ui.installed && ui.lastImage != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ResultCard(
                        file = ui.lastImage!!,
                        seed = ui.lastSeed,
                        elapsedMs = ui.lastElapsedMs,
                        onShare = { share(context, ui.lastImage!!) },
                        onSave = { saveToGallery(context, ui.lastImage!!) },
                        onReport = {
                            ContentReport.open(context, ContentReport.Reason.HARMFUL, "Image prompt: ${ui.prompt}", bundle.displayName, ui.lastImage!!.name)
                        },
                        onDelete = { viewModel.delete(ui.lastImage!!) },
                    )
                }
            }
            if (ui.installed && ui.gallery.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(stringResource(R.string.imagine_gallery), style = MaterialTheme.typography.titleMedium)
                }
                items(ui.gallery, key = { it.path }) { file ->
                    Thumbnail(file, onClick = { viewModel.open(file) })
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    "${bundle.attribution} · ${bundle.license}\n${ImageBundles.PHOTO_ENCODER_CREDIT}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun InfoCard(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Text(text, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DownloadCard(ui: ImagineUiState, bundle: ImageBundles.Bundle, onDownload: () -> Unit, onCancel: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(bundle.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.imagine_model_desc, bundle.totalBytes / 1_000_000, bundle.resolution),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                stringResource(R.string.imagine_license_fmt, bundle.license, bundle.attribution),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (ui.downloading) {
                val fraction = if (ui.downloadTotal > 0) ui.downloadDone.toFloat() / ui.downloadTotal else 0f
                LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                Text("${ui.downloadDone / 1_000_000} / ${ui.downloadTotal / 1_000_000} MB", style = MaterialTheme.typography.labelSmall)
                OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.cancel)) }
            } else {
                ui.downloadError?.let {
                    Text(stringResource(R.string.imagine_download_failed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onDownload) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.imagine_download))
                }
            }
        }
    }
}

@Composable
private fun GenerateSection(ui: ImagineUiState, viewModel: ImagineViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = ui.prompt,
            onValueChange = viewModel::setPrompt,
            label = { Text(stringResource(R.string.imagine_prompt)) },
            placeholder = { Text(stringResource(R.string.imagine_prompt_hint)) },
            minLines = 2,
            maxLines = 5,
            enabled = !ui.generating,
            modifier = Modifier.fillMaxWidth()
        )
        ui.error?.let { err ->
            Text(
                stringResource(
                    when (err) {
                        ImagineError.BLOCKED_PROMPT -> R.string.imagine_err_blocked
                        ImagineError.THERMAL -> R.string.imagine_err_thermal
                        ImagineError.MEMORY -> R.string.imagine_err_memory
                        ImagineError.FAILED -> R.string.imagine_err_failed
                    }
                ),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (ui.generating) {
            LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.imagine_generating, (ui.progress * 100).toInt()),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = viewModel::cancelGeneration) { Text(stringResource(R.string.cancel)) }
            }
        } else {
            Button(onClick = viewModel::generate, enabled = ui.prompt.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.imagine_generate))
            }
            Text(
                stringResource(R.string.imagine_tip),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ResultCard(
    file: File,
    seed: Long?,
    elapsedMs: Long?,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onReport: () -> Unit,
    onDelete: () -> Unit,
) {
    val bitmap = rememberBitmap(file, 1024)
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            bitmap?.let {
                Image(
                    it, contentDescription = stringResource(R.string.imagine_result_cd),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(MaterialTheme.shapes.medium)
                )
            }
            if (seed != null || elapsedMs != null) {
                Text(
                    listOfNotNull(seed?.let { "seed $it" }, elapsedMs?.let { "${it / 1000.0} s" }).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(onClick = onSave) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp)); Text(stringResource(R.string.imagine_save))
                }
                IconButton(onClick = onShare) { Icon(Icons.Filled.Share, contentDescription = stringResource(R.string.imagine_share)) }
                IconButton(onClick = onReport) { Icon(Icons.Outlined.Flag, contentDescription = stringResource(R.string.cd_report_content)) }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.delete)) }
            }
        }
    }
}

@Composable
private fun Thumbnail(file: File, onClick: () -> Unit) {
    val bitmap = rememberBitmap(file, 256)
    bitmap?.let {
        Image(
            it, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.small).clickable(onClick = onClick)
        )
    }
}

/** Decodes off the main thread, downsampled to [maxEdge] (gallery stays cheap on RAM). */
@Composable
private fun rememberBitmap(file: File, maxEdge: Int): ImageBitmap? {
    val state by produceState<ImageBitmap?>(null, file.path, file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }
    }
    return state
}

private fun share(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun saveToGallery(context: Context, file: File) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        share(context, file) // API 28 would need storage permission: offer share instead
        return
    }
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Warped")
    }
    val ok = runCatching {
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert")
        context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
    }.isSuccess
    Toast.makeText(context, if (ok) R.string.imagine_saved else R.string.imagine_err_failed, Toast.LENGTH_SHORT).show()
}
