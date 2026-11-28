package com.warped.data.local.download

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.warped.MainActivity
import com.warped.R
import com.warped.WarpedApplication
import com.warped.data.local.db.dao.DownloadCheckpointDao
import com.warped.data.local.db.entity.DownloadCheckpointEntity
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.model.LocalModel
import com.warped.domain.model.prettyModelName
import com.warped.domain.repository.LocalModelRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.time.Instant

@HiltWorker
class ModelDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val localModelRepository: LocalModelRepository,
    private val checkpointDao: DownloadCheckpointDao,
    private val allowlistRepository: ModelAllowlistRepository,
) : CoroutineWorker(context, workerParams) {

    private suspend fun finishDownload(
        modelId: String,
        fileName: String,
        fileUrl: String,
        localFileName: String,
        destFile: java.io.File,
        totalSize: Long,
        effectiveGated: Boolean,
        foregroundUpdatesAllowed: Boolean,
    ): Result {
        val fileSizeBytes = totalSize
        // Final checkpoint update (100% complete)
        checkpointDao.upsertCheckpoint(
            DownloadCheckpointEntity(
                isGated = effectiveGated,
                modelId = modelId,
                fileName = fileName,
                fileUrl = fileUrl,
                totalBytes = totalSize,
                downloadedBytes = totalSize
            )
        )

        val localModel = LocalModel(
            // Display name from the catalog entry (matched by
            // download id), prettified stem otherwise — never the
            // raw quant-suffixed file name.
            name = allowlistRepository.findByDownloadId(modelId)?.displayName
                ?: prettyModelName(localFileName),
            filePath = destFile.absolutePath,
            sizeBytes = destFile.length().takeIf { it > 0 } ?: fileSizeBytes,
            quantization = "N/A",
            parameterCount = "Unknown",
            architecture = "LiteRT-LM",
            modelFormat = "LITERTLM",
            importedAt = Instant.now()
        )
        localModelRepository.saveModel(localModel)

        Timber.d("ModelDownloadWorker: download complete — $localFileName (${destFile.length()} bytes)")

        // Delete checkpoint on clean completion
        checkpointDao.deleteCheckpoint(modelId)

        if (foregroundUpdatesAllowed) {
            try {
                setForeground(
                    createForegroundInfo(modelId, localFileName, 100, totalSize, totalSize)
                )
            } catch (e: Exception) {
                Timber.w(e, "ModelDownloadWorker: final notification update failed")
            }
        }

        return Result.success()
    }

    companion object {
        const val KEY_MODEL_ID = "model_id"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_FILE_URL = "file_url"
        const val KEY_FILE_SIZE = "file_size_bytes"
        const val KEY_IS_GATED = "is_gated"
        const val PROGRESS = "progress"
        const val DOWNLOADED_BYTES = "downloaded_bytes"
        const val TOTAL_BYTES = "total_bytes"
        const val SPEED_BYTES_PER_SECOND = "speed_bytes_per_second"
        const val NOTIFICATION_ID_BASE = 1000
        private const val PROGRESS_UPDATE_INTERVAL_MS = 500L
        private const val READ_BUFFER_BYTES = 64 * 1024
        private const val WRITE_BUFFER_BYTES = 256 * 1024
        private const val CHECKPOINT_INTERVAL_BYTES = 16L * 1024 * 1024
        private const val NOTIFICATION_UPDATE_INTERVAL_MS = 2_000L

        fun createInputData(
            modelId: String,
            fileName: String,
            fileUrl: String,
            fileSizeBytes: Long,
            isGated: Boolean = false
        ) = workDataOf(
            KEY_MODEL_ID to modelId,
            KEY_FILE_NAME to fileName,
            KEY_FILE_URL to fileUrl,
            KEY_FILE_SIZE to fileSizeBytes,
            KEY_IS_GATED to isGated
        )
    }

    override suspend fun doWork(): Result {
        val modelId = inputData.getString(KEY_MODEL_ID) ?: return Result.failure()
        val fileName = inputData.getString(KEY_FILE_NAME) ?: return Result.failure()
        val fileUrl = inputData.getString(KEY_FILE_URL) ?: return Result.failure()
        val fileSizeBytes = inputData.getLong(KEY_FILE_SIZE, 0)
        val isGated = inputData.getBoolean(KEY_IS_GATED, false)
        val checkpoint = checkpointDao.getCheckpoint(modelId)
        val effectiveGated = isGated || (checkpoint?.isGated == true)

        Timber.d("ModelDownloadWorker: starting download — modelId=$modelId isGated=$isGated url=$fileUrl")

        val localFileName = fileName.substringAfterLast("/")
        val modelsDir =
            File(applicationContext.filesDir, "models").also { it.mkdirs() }
        val destFile = File(modelsDir, localFileName)

        // Restore checkpoint — priority: Room > file length > 0
        val resumeOffset = when {
            checkpoint != null && destFile.exists() ->
                destFile.length().coerceAtLeast(checkpoint.downloadedBytes)
            destFile.exists() -> destFile.length()
            else -> 0L
        }

        var foregroundUpdatesAllowed = true

        try {
                setForeground(
                    createForegroundInfo(modelId, localFileName, 0, resumeOffset, fileSizeBytes)
                )
            } catch (e: Exception) {
                foregroundUpdatesAllowed = false
                Timber.w(e, "ModelDownloadWorker: foreground notification unavailable; continuing download")
            }

        return try {
            // Phase 49 (DEL-04): direct downloads — no token, no Authorization
            // header. The static catalog ships only public models.
            val requestBuilder = Request.Builder().url(fileUrl)
            // Only send Range on resume. A fresh download is a plain GET so the
            // server returns 200 OK with the full body chunked. Sending
            // `Range: bytes=0-` on files > ~2GB gets rejected with 416 by HF's
            // XetHub-backed CloudFront edge (32-bit byte-position limit).
            if (resumeOffset > 0) {
                requestBuilder.header("Range", "bytes=$resumeOffset-")
            }
            val request = requestBuilder.build()

            val response = okHttpClient.newCall(request).execute()
            Timber.d("ModelDownloadWorker: HTTP ${response.code} for $fileUrl")
            // 416 on resume with an already-complete file: nothing left to fetch.
            if (resumeOffset > 0 && response.code == 416 &&
                fileSizeBytes > 0 && destFile.length() == fileSizeBytes
            ) {
                response.close()
                return finishDownload(modelId, fileName, fileUrl, localFileName, destFile,
                    fileSizeBytes, effectiveGated, foregroundUpdatesAllowed)
            }
            if (!response.isSuccessful && response.code != 206) {
                val hfErrorBody = if (response.code in 400..403) {
                    try { response.body?.charStream()?.readText()?.take(500) } catch (_: Exception) { null }
                } else null
                Timber.e("ModelDownloadWorker: HF error body — $hfErrorBody")
                val errorMsg = when (response.code) {
                    401 -> applicationContext.getString(R.string.dl_err_401)
                    403 -> {
                        if (!hfErrorBody.isNullOrBlank()) {
                            val modelId = hfErrorBody.substringAfter("model ").substringBefore(" is restricted").ifBlank { null }
                            if (modelId != null) applicationContext.getString(R.string.dl_err_403_model_fmt, modelId)
                            else applicationContext.getString(R.string.dl_err_403_body_fmt, hfErrorBody)
                        } else {
                            applicationContext.getString(R.string.dl_err_403_generic)
                        }
                    }
                    404 -> applicationContext.getString(R.string.dl_err_404)
                    else -> applicationContext.getString(R.string.dl_err_http_fmt, response.code, response.message)
                }
                Timber.e("ModelDownloadWorker: download failed — $errorMsg")
                return Result.failure(workDataOf("error" to errorMsg))
            }

            val body = response.body ?: return Result.failure()

            val totalSize = when {
                fileSizeBytes > 0 -> fileSizeBytes
                body.contentLength() > 0 -> body.contentLength() + (if (response.code == 206) resumeOffset else 0L)
                else -> 0L
            }

            // A server that ignores Range answers 200 with the FULL body.
            // Writing it at resumeOffset produced a corrupt offset+size file
            // that was then registered as a valid model — restart from 0.
            val writeOffset = if (resumeOffset > 0 && response.code == 206) resumeOffset else 0L
            RandomAccessFile(destFile, "rw").use { it.setLength(writeOffset) }

            body.byteStream().use { input ->
                java.io.BufferedOutputStream(
                    java.io.FileOutputStream(destFile, writeOffset > 0),
                    WRITE_BUFFER_BYTES
                ).use { output ->
                    val buffer = ByteArray(READ_BUFFER_BYTES)
                    var bytesRead: Int
                    var totalRead = writeOffset
                    var lastCheckpointUpdate = 0L
                    var lastProgressUpdateTime = 0L
                    var lastNotificationUpdateTime = 0L
                    var lastSpeedSampleTime = System.currentTimeMillis()
                    var lastSpeedSampleBytes = totalRead
                    var speedBytesPerSecond = 0L
                    var lastProgress = -1

                    while (input.read(buffer).also { bytesRead = it } != -1) {
                        // Check for cancellation (pause/cancel from Manager)
                        if (isStopped) {
                            // Persist checkpoint before exiting (flush first so the
                            // checkpoint never claims bytes not yet on disk).
                            output.flush()
                            checkpointDao.upsertCheckpoint(
                                DownloadCheckpointEntity(
                                    isGated = effectiveGated,
                                    modelId = modelId,
                                    fileName = fileName,
                                    fileUrl = fileUrl,
                                    totalBytes = totalSize,
                                    downloadedBytes = totalRead
                                )
                            )
                            return Result.success() // success = don't retry; pause handled by Manager
                        }

                        output.write(buffer, 0, bytesRead)
                        totalRead += bytesRead

                        // Update WorkManager progress (for UI observation via WorkInfo)
                        val progress = if (totalSize > 0) {
                            (totalRead * 100 / totalSize).toInt().coerceIn(0, 100)
                        } else 0
                        val now = System.currentTimeMillis()
                        val speedElapsedMs = now - lastSpeedSampleTime
                        if (speedElapsedMs >= PROGRESS_UPDATE_INTERVAL_MS) {
                            speedBytesPerSecond = ((totalRead - lastSpeedSampleBytes) * 1000 / speedElapsedMs)
                                .coerceAtLeast(0L)
                            lastSpeedSampleBytes = totalRead
                            lastSpeedSampleTime = now
                        }

                        if (now - lastProgressUpdateTime >= PROGRESS_UPDATE_INTERVAL_MS || progress != lastProgress) {
                            setProgress(
                                workDataOf(
                                    PROGRESS to progress,
                                    DOWNLOADED_BYTES to totalRead,
                                    TOTAL_BYTES to totalSize,
                                    SPEED_BYTES_PER_SECOND to speedBytesPerSecond
                                )
                            )
                            lastProgress = progress
                            lastProgressUpdateTime = now
                        }

                        if (foregroundUpdatesAllowed && now - lastNotificationUpdateTime >= NOTIFICATION_UPDATE_INTERVAL_MS) {
                            try {
                                val notification = createForegroundInfo(
                                    modelId,
                                    localFileName,
                                    progress,
                                    totalRead,
                                    totalSize,
                                    speedBytesPerSecond
                                )
                                setForeground(notification)
                                lastNotificationUpdateTime = now
                            } catch (e: Exception) {
                                foregroundUpdatesAllowed = false
                                Timber.w(e, "ModelDownloadWorker: disabling foreground notification updates")
                            }
                        }

                        // Persist checkpoint every ~16 MB: per-MB DB writes were
                        // thousands of SQLCipher transactions per model on slow flash.
                        if (totalRead - lastCheckpointUpdate > CHECKPOINT_INTERVAL_BYTES) {
                            output.flush()
                            checkpointDao.upsertCheckpoint(
                                DownloadCheckpointEntity(
                                    isGated = effectiveGated,
                                    modelId = modelId,
                                    fileName = fileName,
                                    fileUrl = fileUrl,
                                    totalBytes = totalSize,
                                    downloadedBytes = totalRead
                                )
                            )
                            lastCheckpointUpdate = totalRead
                        }
                    }
                }
            }

            // Truncated stream (connection closed early without an exception):
            // never register a partial file as a model.
            if (totalSize > 0 && destFile.length() != totalSize) {
                Timber.w("ModelDownloadWorker: size mismatch ${destFile.length()} != $totalSize — retrying")
                return Result.retry()
            }

            finishDownload(modelId, fileName, fileUrl, localFileName, destFile,
                totalSize, effectiveGated, foregroundUpdatesAllowed)
        } catch (e: Exception) {
            Timber.e(e, "ModelDownloadWorker: download exception — modelId=$modelId")
            if (isStopped) {
                // Cancelled by user (pause) — save checkpoint and don't retry
                checkpointDao.upsertCheckpoint(
                    DownloadCheckpointEntity(
                        isGated = effectiveGated,
                        modelId = modelId,
                        fileName = fileName,
                        fileUrl = fileUrl,
                        totalBytes = fileSizeBytes,
                        downloadedBytes = destFile.length()
                    )
                )
                return Result.success()
            }
            // Genuine error — save checkpoint and retry
            checkpointDao.upsertCheckpoint(
                DownloadCheckpointEntity(
                                    isGated = effectiveGated,
                    modelId = modelId,
                    fileName = fileName,
                    fileUrl = fileUrl,
                    totalBytes = fileSizeBytes,
                    downloadedBytes = destFile.length()
                )
            )
            Result.retry()
        }
    }

    private fun createForegroundInfo(
        modelId: String,
        fileName: String,
        progressPercent: Int,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSecond: Long = 0L
    ): ForegroundInfo {
        val cancelIntent = WorkManager.getInstance(applicationContext)
            .createCancelPendingIntent(id)

        val tapIntent = Intent(applicationContext, MainActivity::class.java).let {
            PendingIntent.getActivity(
                applicationContext, 0, it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(
            applicationContext,
            WarpedApplication.CHANNEL_DOWNLOADS
        )
            .setContentTitle(applicationContext.getString(R.string.notif_dl_title))
            .setContentText(fileName)
            .setStyle(NotificationCompat.BigTextStyle().bigText(downloadStatusText(fileName, progressPercent, downloadedBytes, totalBytes, speedBytesPerSecond)))
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progressPercent, totalBytes <= 0)
            .setContentIntent(tapIntent)
            .addAction(android.R.drawable.ic_media_pause, applicationContext.getString(R.string.cancel), cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(
                NOTIFICATION_ID_BASE + modelId.hashCode(),
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID_BASE + modelId.hashCode(), notification)
        }
    }

    private fun downloadStatusText(
        fileName: String,
        progressPercent: Int,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSecond: Long
    ): String {
        val amount = if (totalBytes > 0) {
            "${formatFileSize(downloadedBytes)} / ${formatFileSize(totalBytes)} ($progressPercent%)"
        } else {
            applicationContext.getString(R.string.notif_dl_unknown_fmt, formatFileSize(downloadedBytes))
        }
        val speed = if (speedBytesPerSecond > 0) " · ${formatFileSize(speedBytesPerSecond)}/s" else ""
        return "$fileName\n$amount$speed"
    }

    private fun formatFileSize(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes.toDouble() / (1024L * 1024 * 1024))
            bytes >= 1024L * 1024 -> "%.1f MB".format(bytes.toDouble() / (1024L * 1024))
            bytes >= 1024L -> "%.1f KB".format(bytes.toDouble() / 1024L)
            else -> "$bytes B"
        }
    }
}
