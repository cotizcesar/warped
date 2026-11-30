package com.warped.data.local.voicegen

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.warped.R
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile

/**
 * Downloads any [VoiceBundles.Bundle] with HTTP Range resume, exact byte-size
 * verification, storage checks, and low-priority foreground progress notification.
 */
@HiltWorker
class VoiceBundleDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val engine: VoiceGenerationEngine,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val bundleId = inputData.getString(KEY_BUNDLE_ID) ?: VoiceBundles.SUPERTONIC_2.id
        val bundle = VoiceBundles.byId(bundleId) ?: VoiceBundles.SUPERTONIC_2
        val dir = engine.bundleDirFor(bundle).apply { mkdirs() }
        val total = bundle.totalBytes

        val foregroundAllowed = runCatching {
            setForeground(foreground(bundle.displayName, 0, total))
            true
        }.getOrDefault(false)

        try {
            var doneBefore = bundle.files.filter { spec ->
                File(dir, VoiceBundles.safePath(spec.path)).let { it.isFile && it.length() == spec.bytes }
            }.sumOf { it.bytes }
            val remaining = (total - doneBefore).coerceAtLeast(0L)
            if (remaining > 0L) {
                val stat = android.os.StatFs(dir.absolutePath)
                check(stat.availableBytes >= (remaining * 1.15).toLong()) { "Not enough storage space" }
            }

            var lastUpdate = 0L
            for (spec in bundle.files) {
                currentCoroutineContext().ensureActive()
                val target = File(dir, VoiceBundles.safePath(spec.path))
                if (target.isFile && target.length() == spec.bytes) continue
                target.parentFile?.mkdirs()
                fetch(VoiceBundles.resolveUrl(bundle, spec.path), target, spec.bytes) { written ->
                    val now = System.currentTimeMillis()
                    if (now - lastUpdate > 400) {
                        lastUpdate = now
                        val done = doneBefore + written
                        setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total, KEY_BUNDLE_ID to bundle.id))
                        if (foregroundAllowed) runCatching {
                            setForegroundAsync(foreground(bundle.displayName, done, total))
                        }
                    }
                }
                doneBefore += spec.bytes
            }
            setProgressAsync(workDataOf(KEY_DONE to total, KEY_TOTAL to total, KEY_BUNDLE_ID to bundle.id))
            Result.success(workDataOf(KEY_BUNDLE_ID to bundle.id))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "VoiceBundle(%s): download failed", bundle.id)
            if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to (e.message ?: "error"), KEY_BUNDLE_ID to bundle.id))
        }
    }

    private suspend fun fetch(url: String, target: File, expectedBytes: Long, onBytes: (Long) -> Unit) {
        val part = File(target.path + ".part")
        var offset = if (part.exists()) part.length() else 0L
        if (offset > expectedBytes) {
            part.delete()
            offset = 0L
        }
        if (offset < expectedBytes) {
            val req = Request.Builder().url(url).apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (offset > 0 && resp.code == 416) {
                    part.delete()
                    error("HTTP 416 — reset partial voice file")
                }
                check(resp.isSuccessful) { "HTTP ${resp.code}" }
                val resumed = offset > 0 && resp.code == 206
                RandomAccessFile(part, "rw").use { it.setLength(if (resumed) offset else 0L) }
                var written = if (resumed) offset else 0L
                val body = requireNotNull(resp.body)
                java.io.FileOutputStream(part, resumed).buffered(256 * 1024).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            onBytes(written)
                        }
                    }
                }
            }
        }
        if (part.length() != expectedBytes) {
            if (part.length() > expectedBytes) part.delete()
            error("Size mismatch for ${target.name}: ${part.length()} != $expectedBytes")
        }
        check(part.renameTo(target)) { "Rename failed for ${target.name}" }
    }

    private fun foreground(title: String, done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(
            android.app.NotificationChannel(
                CHANNEL,
                applicationContext.getString(R.string.creative_download_channel),
                android.app.NotificationManager.IMPORTANCE_LOW,
            )
        )
        val pct = if (total > 0) (done * 100 / total).toInt() else 0
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setContentTitle(title)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setProgress(100, pct, total <= 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_ID, notification)
    }

    companion object {
        const val KEY_BUNDLE_ID = "bundle_id"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        private const val CHANNEL = "creative_model_download"
        private const val NOTIFICATION_ID = 4100

        fun workNameFor(bundleId: String): String = "voice-bundle-$bundleId"
    }
}
