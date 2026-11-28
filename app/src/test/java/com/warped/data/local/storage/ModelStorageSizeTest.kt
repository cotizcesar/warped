package com.warped.data.local.storage

import com.google.common.truth.Truth.assertThat
import com.warped.domain.model.LocalModel
import org.junit.jupiter.api.Test
import java.time.Instant

class ModelStorageSizeTest {

    private fun model(path: String, recorded: Long) = LocalModel(
        name = path,
        filePath = path,
        sizeBytes = recorded,
        quantization = "N/A",
        parameterCount = "Unknown",
        architecture = "LiteRT-LM",
        importedAt = Instant.EPOCH
    )

    @Test
    fun `on-disk sizes are summed`() {
        val models = listOf(model("/m/a", 1), model("/m/b", 2))
        val disk = mapOf("/m/a" to 100L, "/m/b" to 250L)

        val summary = aggregateModelSizes(models) { disk[it.filePath] }

        assertThat(summary.totalBytes).isEqualTo(350L)
        assertThat(summary.sizeByPath).containsExactly("/m/a", 100L, "/m/b", 250L)
    }

    @Test
    fun `missing file falls back to the recorded size`() {
        val models = listOf(model("/m/a", 40), model("/m/gone", 60))

        val summary = aggregateModelSizes(models) { if (it.filePath == "/m/a") 50L else null }

        assertThat(summary.sizeByPath["/m/gone"]).isEqualTo(60L)
        assertThat(summary.totalBytes).isEqualTo(110L)
    }

    @Test
    fun `negative sizes never reduce the total`() {
        val summary = aggregateModelSizes(listOf(model("/m/a", -5), model("/m/b", 10))) { null }
        assertThat(summary.totalBytes).isEqualTo(10L)
    }

    @Test
    fun `empty library totals zero`() {
        val summary = aggregateModelSizes(emptyList()) { 1L }
        assertThat(summary.totalBytes).isEqualTo(0L)
        assertThat(summary.sizeByPath).isEmpty()
    }

    @Test
    fun `sort by size is largest first and stable on ties`() {
        val a = model("/m/a", 10)
        val b = model("/m/b", 30)
        val c = model("/m/c", 30)
        val d = model("/m/d", 5)
        // Measured sizes override recorded ones.
        val sizes = mapOf("/m/a" to 100L, "/m/b" to 30L, "/m/c" to 30L)

        val sorted = sortModelsBySize(listOf(a, b, c, d), sizes)

        assertThat(sorted.map { it.filePath }).containsExactly("/m/a", "/m/b", "/m/c", "/m/d").inOrder()
    }
}
