package com.warped.data.local.inference

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream

class ModelImportValidationTest {

    private val gb = 1024L * 1024 * 1024
    private val mb = 1024L * 1024

    @Test
    fun `supported extensions are accepted case-insensitively`() {
        assertThat(hasImportableExtension("gemma.litertlm")).isTrue()
        assertThat(hasImportableExtension("Gemma.LITERTLM")).isTrue()
        assertThat(hasImportableExtension("model.task")).isTrue()
        assertThat(hasImportableExtension("model.gguf")).isTrue()
        assertThat(hasImportableExtension("Qwen3.5-2B-UD-Q4_K_XL.GGUF")).isTrue()
    }

    @Test
    fun `unsupported extensions are rejected`() {
        assertThat(hasImportableExtension("model.safetensors")).isFalse()
        assertThat(hasImportableExtension("model.litertlm.zip")).isFalse()
        assertThat(hasImportableExtension("litertlm")).isFalse()
        assertThat(validateImport("model.safetensors", gb, 100 * gb))
            .isEqualTo(ImportFailure.UnsupportedExtension("model.safetensors"))
    }

    @Test
    fun `missing file name is unreadable`() {
        assertThat(validateImport(null, gb, 100 * gb)).isEqualTo(ImportFailure.UnreadableSource)
    }

    @Test
    fun `empty file is rejected`() {
        assertThat(validateImport("a.litertlm", 0, 100 * gb)).isEqualTo(ImportFailure.EmptyFile)
    }

    @Test
    fun `enough free space passes`() {
        assertThat(validateImport("a.litertlm", 2 * gb, 3 * gb)).isNull()
    }

    @Test
    fun `insufficient free space fails with required and available bytes`() {
        val size = 2 * gb
        val available = 2 * gb + 10 * mb // under the 10% headroom
        val failure = validateImport("a.litertlm", size, available)
        assertThat(failure).isInstanceOf(ImportFailure.InsufficientSpace::class.java)
        failure as ImportFailure.InsufficientSpace
        assertThat(failure.requiredBytes).isEqualTo(requiredFreeBytes(size))
        assertThat(failure.availableBytes).isEqualTo(available)
    }

    @Test
    fun `headroom has a 64 MB floor for small files`() {
        assertThat(requiredFreeBytes(10 * mb)).isEqualTo(10 * mb + 64 * mb)
        assertThat(validateImport("small.task", 10 * mb, 70 * mb))
            .isInstanceOf(ImportFailure.InsufficientSpace::class.java)
    }

    @Test
    fun `unknown size skips the space check`() {
        assertThat(validateImport("a.litertlm", -1, 0)).isNull()
    }

    @Test
    fun `display names are reduced to a bare safe file name`() {
        assertThat(sanitizeImportFileName("../../databases/warped.db.litertlm")).isEqualTo("warped.db.litertlm")
        assertThat(sanitizeImportFileName("dir\\evil.task")).isEqualTo("evil.task")
        assertThat(sanitizeImportFileName(".hidden.litertlm")).isEqualTo("hidden.litertlm")
        assertThat(sanitizeImportFileName("  gemma.litertlm ")).isEqualTo("gemma.litertlm")
        assertThat(sanitizeImportFileName("..")).isNull()
        assertThat(sanitizeImportFileName("   ")).isNull()
        assertThat(sanitizeImportFileName(null)).isNull()
    }

    @Test
    fun `copy streams all bytes and reports final progress`() = runTest {
        val data = ByteArray(1_000_000) { (it % 251).toByte() }
        val out = ByteArrayOutputStream()
        var last = 0L
        val copied = copyStreamCancellable(
            ByteArrayInputStream(data), out, data.size.toLong(),
            onProgress = { c, _ -> last = c },
            bufferSize = 4096
        )
        assertThat(copied).isEqualTo(data.size.toLong())
        assertThat(out.toByteArray()).isEqualTo(data)
        assertThat(last).isEqualTo(data.size.toLong())
    }

    @Test
    fun `copy stops when the coroutine is cancelled`() = runTest {
        val firstChunk = CompletableDeferred<Unit>()
        // Endless source: only cancellation can stop the copy.
        val endless = object : InputStream() {
            override fun read(): Int = 1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                firstChunk.complete(Unit)
                Thread.sleep(1)
                return len
            }
        }
        val job = async(Dispatchers.Default) {
            copyStreamCancellable(endless, ByteArrayOutputStream(), -1, bufferSize = 1024)
        }
        withContext(Dispatchers.Default) { firstChunk.await() }
        job.cancel()
        val outcome = runCatching { job.await() }
        assertThat(outcome.exceptionOrNull()).isInstanceOf(CancellationException::class.java)
        assertThat(job.isCancelled).isTrue()
    }
}
