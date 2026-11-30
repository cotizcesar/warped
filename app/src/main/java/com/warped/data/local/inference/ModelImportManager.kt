package com.warped.data.local.inference

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.warped.data.repository.ModelAllowlistRepository
import com.warped.domain.model.LocalModel
import com.warped.domain.model.prettyModelName
import com.warped.domain.repository.LocalModelRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Model containers Warped's hybrid local runtime can mount (LiteRT-LM + llama.cpp GGUF). */
val IMPORTABLE_MODEL_EXTENSIONS: Set<String> = setOf("litertlm", "task", "gguf")

/** Suffix of the in-flight copy; renamed to the final name only on success. */
const val IMPORT_TEMP_SUFFIX = ".importing"

/** Streamed-copy buffer (256 KB) — large enough for multi-GB files, small on the heap. */
const val IMPORT_BUFFER_BYTES = 256 * 1024

/**
 * Free-space headroom required on top of the file size (10%, minimum 64 MB):
 * same 1.1× rule as [com.warped.data.local.download.ModelDownloadManager.hasEnoughStorage],
 * with a floor so tiny files never fill the disk to the last byte.
 */
private const val MIN_HEADROOM_BYTES = 64L * 1024 * 1024

private const val UNKNOWN_SIZE_PROGRESS_STEP = 4L * 1024 * 1024

/** Why an import was refused or failed. Mapped to localized copy by the UI. */
sealed class ImportFailure {
    data object UnreadableSource : ImportFailure()
    data class UnsupportedExtension(val fileName: String) : ImportFailure()
    data class InsufficientSpace(val requiredBytes: Long, val availableBytes: Long) : ImportFailure()
    data class AlreadyImported(val fileName: String) : ImportFailure()
    data class FileExists(val fileName: String) : ImportFailure()
    data object EmptyFile : ImportFailure()
    data class CopyFailed(val cause: Throwable?) : ImportFailure()
}

class ModelImportException(val failure: ImportFailure) :
    Exception(failure.toString(), (failure as? ImportFailure.CopyFailed)?.cause)

/**
 * Reduce a provider-supplied display name to a safe bare file name.
 * `OpenableColumns.DISPLAY_NAME` is untrusted: strip any path components
 * (`../../databases/x`), control characters and leading dots. Null when
 * nothing usable remains.
 */
fun sanitizeImportFileName(raw: String?): String? {
    if (raw == null) return null
    val bare = raw.substringAfterLast('/').substringAfterLast('\\')
    val cleaned = bare.filter { it >= ' ' && it != ':' }.trim().trimStart('.')
    return cleaned.takeIf { it.isNotBlank() && it != "." && it != ".." }
}

fun hasImportableExtension(fileName: String): Boolean =
    fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase() in IMPORTABLE_MODEL_EXTENSIONS

private val GGUF_QUANT_REGEX = Regex(
    """(?i)(UD-)?((?:I?Q\d_[A-Z0-9_]+)|(?:F16|BF16|F32))(?=\.gguf$)"""
)

fun extractGgufQuantization(fileName: String): String =
    GGUF_QUANT_REGEX.find(fileName)?.value?.uppercase() ?: "GGUF"

/** Bytes that must be free before copying a [sizeBytes] file. */
fun requiredFreeBytes(sizeBytes: Long): Long =
    sizeBytes + maxOf(sizeBytes / 10, MIN_HEADROOM_BYTES)

/**
 * Pre-copy validation (pure, JVM-testable). [sizeBytes] < 0 means the
 * provider did not report a size: the space check is skipped and the copy
 * itself fails cleanly on ENOSPC (the partial file is deleted).
 */
fun validateImport(fileName: String?, sizeBytes: Long, availableBytes: Long): ImportFailure? {
    if (fileName == null) return ImportFailure.UnreadableSource
    if (!hasImportableExtension(fileName)) return ImportFailure.UnsupportedExtension(fileName)
    if (sizeBytes == 0L) return ImportFailure.EmptyFile
    if (sizeBytes > 0) {
        val required = requiredFreeBytes(sizeBytes)
        if (availableBytes < required) return ImportFailure.InsufficientSpace(required, availableBytes)
    }
    return null
}

/**
 * Streamed, cancellable copy. Checks for cancellation between every
 * buffer and reports progress at most once per percent (every 4 MB when
 * the size is unknown). Returns the bytes copied.
 */
suspend fun copyStreamCancellable(
    input: InputStream,
    output: OutputStream,
    totalBytes: Long,
    onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    bufferSize: Int = IMPORT_BUFFER_BYTES,
): Long {
    val buffer = ByteArray(bufferSize)
    var copied = 0L
    var lastReportedBucket = -1L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read == -1) break
        output.write(buffer, 0, read)
        copied += read
        // Known size: one report per percent. Unknown size: one per 4 MB.
        val bucket = if (totalBytes > 0) (copied * 100 / totalBytes) else copied / UNKNOWN_SIZE_PROGRESS_STEP
        if (bucket != lastReportedBucket) {
            lastReportedBucket = bucket
            onProgress(copied, totalBytes)
        }
    }
    output.flush()
    return copied
}

/**
 * Imports a user-picked `.litertlm` / `.task` file (SAF URI) into
 * `filesDir/models` and registers it in the local-model library so it is
 * selectable in chat. Deletion lives here too — every delete path
 * (Models, catalog, selector) goes through [deleteModel].
 */
@Singleton
class ModelImportManager @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val localModelRepository: LocalModelRepository,
    private val allowlistRepository: ModelAllowlistRepository,
) {
    private val modelsDir: File
        get() = File(context.filesDir, "models").also { it.mkdirs() }

    /**
     * Copy [uri] into the models dir. [onProgress] receives (copied, total);
     * total is -1 when the provider does not report a size. Cancelling the
     * calling coroutine aborts the copy and removes the partial file.
     * Failures are [ModelImportException]s carrying an [ImportFailure].
     */
    suspend fun importFromUri(
        uri: Uri,
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<LocalModel> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            val (rawName, reportedSize) = queryNameAndSize(uri)
            val fileName = sanitizeImportFileName(rawName)
            val dir = modelsDir
            val available = StatFs(dir.absolutePath).availableBytes
            validateImport(fileName, reportedSize, available)?.let { throw ModelImportException(it) }
            fileName!!

            val destFile = File(dir, fileName)
            if (localModelRepository.existsByFilePath(destFile.absolutePath)) {
                throw ModelImportException(ImportFailure.AlreadyImported(fileName))
            }
            // Unregistered file under the same name: a paused/in-flight
            // download. Never clobber it.
            if (destFile.exists()) throw ModelImportException(ImportFailure.FileExists(fileName))

            val temp = File(dir, fileName + IMPORT_TEMP_SUFFIX).also { tempFile = it }
            val input = context.contentResolver.openInputStream(uri)
                ?: throw ModelImportException(ImportFailure.UnreadableSource)
            val copied = input.use { source ->
                temp.outputStream().use { sink ->
                    copyStreamCancellable(source, sink, reportedSize, onProgress)
                }
            }
            if (copied == 0L) throw ModelImportException(ImportFailure.EmptyFile)
            if (!temp.renameTo(destFile)) {
                throw ModelImportException(ImportFailure.CopyFailed(IOException("rename failed: $destFile")))
            }
            tempFile = null

            val catalogEntry = allowlistRepository.findByModelFile(fileName)
            val isGguf = fileName.endsWith(".gguf", ignoreCase = true)
            val localModel = LocalModel(
                name = catalogEntry?.displayName ?: prettyModelName(fileName),
                filePath = destFile.absolutePath,
                sizeBytes = destFile.length(),
                quantization = if (isGguf) extractGgufQuantization(fileName) else "N/A",
                parameterCount = "Unknown",
                architecture = if (isGguf) "llama.cpp" else "LiteRT-LM",
                modelFormat = if (isGguf) "GGUF" else "LITERTLM",
                importedAt = Instant.now()
            )
            val id = try {
                localModelRepository.saveModel(localModel)
            } catch (e: Exception) {
                destFile.delete()
                throw e
            }
            Timber.d("ModelImportManager: imported %s (%d bytes, catalog=%b)", fileName, copied, catalogEntry != null)
            Result.success(localModel.copy(id = id))
        } catch (e: CancellationException) {
            tempFile?.delete()
            throw e
        } catch (e: ModelImportException) {
            tempFile?.delete()
            Result.failure(e)
        } catch (e: Exception) {
            tempFile?.delete()
            Timber.w(e, "ModelImportManager: import failed")
            Result.failure(ModelImportException(ImportFailure.CopyFailed(e)))
        }
    }

    suspend fun deleteModel(model: LocalModel) = withContext(Dispatchers.IO) {
        val file = File(model.filePath)
        val fileExists = file.exists()
        if (fileExists && !file.delete()) {
            throw IllegalStateException("Could not delete model file at ${model.filePath}")
        }
        val rowsDeleted = localModelRepository.deleteByFilePath(model.filePath)
        if (rowsDeleted == 0) {
            if (fileExists) {
                throw IllegalStateException("Model file removed but no library entry found for ${model.filePath}")
            }
            throw IllegalStateException("Model not found on device or in library: ${model.name}")
        }
    }

    /** DISPLAY_NAME + SIZE from the provider; size -1 when unknown. */
    private fun queryNameAndSize(uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = -1L
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) name = cursor.getString(nameIdx)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        if (size < 0) {
            size = try {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            } catch (_: Exception) {
                -1L
            }
        }
        return name to size
    }
}
