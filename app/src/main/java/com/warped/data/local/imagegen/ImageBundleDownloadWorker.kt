package com.warped.data.local.imagegen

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
import java.security.MessageDigest

/**
 * Downloads an image-generation bundle:
 * - For [ImageBundles.Engine.LITERT]: fetches `manifest.json` first, then every
 *   listed file to `<name>.part` with HTTP Range resume and SHA-256 verification.
 * - For [ImageBundles.Engine.GGML]: fetches the single quantized `.gguf` file
 *   with HTTP Range resume and exact byte-length verification.
 */
@HiltWorker
class ImageBundleDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val engine: ImageGenerationEngine,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val bundleId = inputData.getString(KEY_BUNDLE_ID) ?: ImageBundles.SD_TURBO.id
        val bundle = ImageBundles.byId(bundleId) ?: ImageBundles.SD_TURBO
        val dir = engine.bundleDirFor(bundle).apply { mkdirs() }
        val foregroundAllowed = runCatching {
            setForeground(foreground(bundle.displayName, 0, bundle.totalBytes))
            true
        }.getOrDefault(false)

        try {
            when (bundle.engine) {
                ImageBundles.Engine.LITERT -> downloadLiteRtBundle(bundle, dir, foregroundAllowed)
                ImageBundles.Engine.GGML -> downloadGgmlBundle(bundle, dir, foregroundAllowed)
            }
            Result.success(workDataOf(KEY_BUNDLE_ID to bundle.id))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ImageBundle(%s): download failed", bundle.id)
            if (runAttemptCount < 3) Result.retry()
            else Result.failure(workDataOf(KEY_ERROR to (e.message ?: "error"), KEY_BUNDLE_ID to bundle.id))
        }
    }

    private suspend fun downloadLiteRtBundle(
        bundle: ImageBundles.Bundle,
        dir: File,
        foregroundAllowed: Boolean,
    ) {
        val manifestFile = File(dir, "manifest.json")
        val manifest = runCatching {
            if (!manifestFile.exists()) {
                fetch(ImageBundles.resolveUrl(bundle, "manifest.json"), manifestFile, null, null) {}
            }
            ImageBundleManifest.parse(manifestFile.readText())
        }.getOrElse {
            manifestFile.delete()
            fetch(ImageBundles.resolveUrl(bundle, "manifest.json"), manifestFile, null, null) {}
            ImageBundleManifest.parse(manifestFile.readText())
        }
        require(manifest.format == ImageBundleManifest.FORMAT) { "Unsupported bundle" }
        val total = manifest.files.values.sumOf { it.bytes }
        var doneBefore = manifest.files.entries.filter { (n, s) ->
            File(dir, ImageBundles.safePath(n)).let { it.isFile && it.length() == s.bytes }
        }.sumOf { it.value.bytes }
        checkDiskSpace(dir, (total - doneBefore).coerceAtLeast(0L))

        var lastUpdate = 0L
        for ((name, spec) in manifest.files) {
            currentCoroutineContext().ensureActive()
            val target = File(dir, ImageBundles.safePath(name))
            if (target.isFile && target.length() == spec.bytes) continue
            target.parentFile?.mkdirs()
            fetch(ImageBundles.resolveUrl(bundle, name), target, spec.bytes, spec.sha256) { fileBytes ->
                val now = System.currentTimeMillis()
                if (now - lastUpdate > 500) {
                    lastUpdate = now
                    val done = doneBefore + fileBytes
                    setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total, KEY_BUNDLE_ID to bundle.id))
                    if (foregroundAllowed) runCatching { setForegroundAsync(foreground(bundle.displayName, done, total)) }
                }
            }
            doneBefore += spec.bytes
        }
    }

    private suspend fun downloadGgmlBundle(
        bundle: ImageBundles.Bundle,
        dir: File,
        foregroundAllowed: Boolean,
    ) {
        val filename = requireNotNull(bundle.ggufFile) { "Missing GGUF filename for ${bundle.id}" }
        val target = File(dir, ImageBundles.safePath(filename))
        if (target.isFile && target.length() == bundle.totalBytes) {
            setProgressAsync(workDataOf(KEY_DONE to bundle.totalBytes, KEY_TOTAL to bundle.totalBytes, KEY_BUNDLE_ID to bundle.id))
            return
        }
        val part = File(target.path + ".part")
        val existing = if (part.exists()) part.length() else 0L
        checkDiskSpace(dir, (bundle.totalBytes - existing).coerceAtLeast(0L))

        var lastUpdate = 0L
        fetch(ImageBundles.resolveUrl(bundle, filename), target, bundle.totalBytes, null) { written ->
            val now = System.currentTimeMillis()
            if (now - lastUpdate > 500) {
                lastUpdate = now
                setProgressAsync(workDataOf(KEY_DONE to written, KEY_TOTAL to bundle.totalBytes, KEY_BUNDLE_ID to bundle.id))
                if (foregroundAllowed) runCatching {
                    setForegroundAsync(foreground(bundle.displayName, written, bundle.totalBytes))
                }
            }
        }
    }

    private fun checkDiskSpace(dir: File, remainingBytes: Long) {
        if (remainingBytes > 0L) {
            val stat = android.os.StatFs(dir.absolutePath)
            check(stat.availableBytes >= (remainingBytes * 1.1).toLong()) { "Not enough storage space" }
        }
    }

    private suspend fun fetch(url: String, target: File, expectedBytes: Long?, sha256: String?, onBytes: (Long) -> Unit) {
        val part = File(target.path + ".part")
        var offset = if (part.exists()) part.length() else 0L
        if (expectedBytes != null && offset > expectedBytes) {
            part.delete()
            offset = 0L
        }
        val needDownload = expectedBytes == null || offset < expectedBytes
        if (needDownload) {
            val request = Request.Builder().url(url).apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
            okHttpClient.newCall(request).execute().use { response ->
                if (offset > 0 && response.code == 416) {
                    part.delete()
                    error("HTTP 416 — reset partial file for retry")
                }
                check(response.isSuccessful) { "HTTP ${response.code}" }
                val resumed = offset > 0 && response.code == 206
                RandomAccessFile(part, "rw").use { it.setLength(if (resumed) offset else 0L) }
                var written = if (resumed) offset else 0L
                val body = requireNotNull(response.body)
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
        if (expectedBytes != null && part.length() != expectedBytes) {
            if (part.length() > expectedBytes) part.delete()
            error("Size mismatch for ${target.name}: ${part.length()} != $expectedBytes")
        }
        if (sha256 != null) {
            val md = MessageDigest.getInstance("SHA-256")
            part.inputStream().buffered(1 shl 20).use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (!hex.equals(sha256, ignoreCase = true)) { part.delete(); error("Checksum mismatch for ${target.name}") }
        }
        check(part.renameTo(target)) { "Rename failed for ${target.name}" }
    }

    private fun foreground(title: String, done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(
            android.app.NotificationChannel(
                CHANNEL,
                applicationContext.getString(R.string.imagine_download_channel),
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
        const val WORK_NAME = "image-bundle-download"
        const val KEY_BUNDLE_ID = "bundle_id"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        private const val CHANNEL = "image_model_download"
        private const val NOTIFICATION_ID = 4000

        fun workNameFor(bundleId: String): String =
            if (bundleId == ImageBundles.SD_TURBO.id) WORK_NAME else "image-bundle-$bundleId"
    }
}
