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
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * Downloads a multi-file image bundle: manifest first, then every listed
 * file to `<name>.part` with HTTP Range resume, SHA-256 verified against the
 * manifest before the atomic rename. Progress = bytes across all files.
 */
@HiltWorker
class ImageBundleDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val okHttpClient: OkHttpClient,
    private val engine: ImageGenerationEngine,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val bundle = ImageBundles.SD_TURBO
        val dir = engine.bundleDir.apply { mkdirs() }
        runCatching { setForeground(foreground(0, bundle.totalBytes)) }
        try {
            val manifestFile = File(dir, "manifest.json")
            if (!manifestFile.exists()) fetch(ImageBundles.resolveUrl(bundle, "manifest.json"), manifestFile, null, null) {}
            val manifest = ImageBundleManifest.parse(manifestFile.readText())
            require(manifest.format == ImageBundleManifest.FORMAT) { "Unsupported bundle" }
            val total = manifest.files.values.sumOf { it.bytes }
            var doneBefore = manifest.files.entries.filter { (n, s) -> File(dir, n).let { it.isFile && it.length() == s.bytes } }.sumOf { it.value.bytes }
            var lastUpdate = 0L
            for ((name, spec) in manifest.files) {
                ensureActive()
                val target = File(dir, ImageBundles.safePath(name))
                if (target.isFile && target.length() == spec.bytes) continue
                target.parentFile?.mkdirs()
                fetch(ImageBundles.resolveUrl(bundle, name), target, spec.bytes, spec.sha256) { fileBytes ->
                    val now = System.currentTimeMillis()
                    if (now - lastUpdate > 500) {
                        lastUpdate = now
                        val done = doneBefore + fileBytes
                        setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
                        runCatching { setForegroundAsync(foreground(done, total)) }
                    }
                }
                doneBefore += spec.bytes
            }
            Result.success()
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "ImageBundle: download failed")
            if (runAttemptCount < 3) Result.retry() else Result.failure(workDataOf(KEY_ERROR to (e.message ?: "error")))
        }
    }

    private suspend fun fetch(url: String, target: File, expectedBytes: Long?, sha256: String?, onBytes: (Long) -> Unit) {
        val part = File(target.path + ".part")
        val offset = if (part.exists()) part.length() else 0L
        val request = Request.Builder().url(url).apply { if (offset > 0) header("Range", "bytes=$offset-") }.build()
        okHttpClient.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP ${response.code}" }
            val resumed = offset > 0 && response.code == 206
            RandomAccessFile(part, "rw").use { it.setLength(if (resumed) offset else 0L) }
            var written = if (resumed) offset else 0L
            val body = requireNotNull(response.body)
            java.io.FileOutputStream(part, resumed).buffered(256 * 1024).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                        onBytes(written)
                    }
                }
            }
        }
        if (expectedBytes != null) check(part.length() == expectedBytes) { "Size mismatch for ${target.name}" }
        if (sha256 != null) {
            val md = MessageDigest.getInstance("SHA-256")
            part.inputStream().buffered(1 shl 20).use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (hex != sha256) { part.delete(); error("Checksum mismatch for ${target.name}") }
        }
        check(part.renameTo(target)) { "Rename failed for ${target.name}" }
    }

    private fun foreground(done: Long, total: Long): ForegroundInfo {
        val manager = applicationContext.getSystemService(android.app.NotificationManager::class.java)
        manager.createNotificationChannel(
            android.app.NotificationChannel(CHANNEL, applicationContext.getString(R.string.imagine_download_channel),
                android.app.NotificationManager.IMPORTANCE_LOW)
        )
        val pct = if (total > 0) (done * 100 / total).toInt() else 0
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setContentTitle(applicationContext.getString(R.string.imagine_download_title))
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
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_ERROR = "error"
        private const val CHANNEL = "image_model_download"
        private const val NOTIFICATION_ID = 4000
    }
}
