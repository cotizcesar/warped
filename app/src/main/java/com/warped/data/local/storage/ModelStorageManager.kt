package com.warped.data.local.storage

import android.content.Context
import android.os.StatFs
import com.warped.data.local.download.ModelDownloadManager
import com.warped.data.local.download.PartialCleanupResult
import com.warped.data.local.inference.LiteRtLmCacheManager
import com.warped.domain.model.LocalModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Per-model on-disk footprint, keyed by library file path. */
data class ModelStorageSummary(
    val sizeByPath: Map<String, Long>,
    val totalBytes: Long,
)

/** Everything the Models-screen storage card shows. */
data class StorageSnapshot(
    val modelsBytes: Long = 0,
    val sizeByPath: Map<String, Long> = emptyMap(),
    val freeBytes: Long = 0,
    val deviceTotalBytes: Long = 0,
    val partialBytes: Long = 0,
    val partialCount: Int = 0,
    val compiledCacheBytes: Long = 0,
)

/**
 * Pure size aggregation (JVM-testable). [onDiskSize] returns the real file
 * length, or null when the file is missing — then the recorded
 * [LocalModel.sizeBytes] stands in so a stale row still shows its size.
 * Negative sizes never reduce the total.
 */
fun aggregateModelSizes(
    models: List<LocalModel>,
    onDiskSize: (LocalModel) -> Long?,
): ModelStorageSummary {
    val sizes = models.associate { model ->
        model.filePath to (onDiskSize(model) ?: model.sizeBytes).coerceAtLeast(0L)
    }
    return ModelStorageSummary(sizeByPath = sizes, totalBytes = sizes.values.sum())
}

/** Largest first; ties keep the library order (stable sort). */
fun sortModelsBySize(models: List<LocalModel>, sizeByPath: Map<String, Long>): List<LocalModel> =
    models.sortedByDescending { sizeByPath[it.filePath] ?: it.sizeBytes }

/**
 * Storage manager behind the Models screen: model footprint, free space
 * (StatFs on `filesDir`, the volume models live on), partial downloads
 * and the LiteRT-LM compiled cache.
 */
@Singleton
class ModelStorageManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val downloadManager: ModelDownloadManager,
    private val cacheManager: LiteRtLmCacheManager,
) {
    suspend fun snapshot(models: List<LocalModel>): StorageSnapshot = withContext(Dispatchers.IO) {
        val summary = aggregateModelSizes(models) { model ->
            File(model.filePath).takeIf { it.isFile }?.length()
        }
        val stat = StatFs(context.filesDir.absolutePath)
        val partials = downloadManager.findPartialFiles(models.map { it.filePath })
        StorageSnapshot(
            modelsBytes = summary.totalBytes,
            sizeByPath = summary.sizeByPath,
            freeBytes = stat.availableBytes,
            deviceTotalBytes = stat.totalBytes,
            partialBytes = partials.sumOf { it.length() },
            partialCount = partials.size,
            compiledCacheBytes = cacheManager.currentSizeBytes(),
        )
    }

    suspend fun deletePartialDownloads(models: List<LocalModel>): PartialCleanupResult =
        downloadManager.deletePartialDownloads(models.map { it.filePath })

    /**
     * Drop every compiled LiteRT-LM cache entry. Safe while a model is
     * mounted: the engine already holds what it loaded, and the next load
     * simply recompiles.
     */
    suspend fun clearCompiledCache() = cacheManager.evictAll()
}
