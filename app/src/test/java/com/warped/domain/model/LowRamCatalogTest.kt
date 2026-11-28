package com.warped.domain.model

import com.google.common.truth.Truth.assertThat
import com.warped.data.repository.AllowlistedModel
import org.junit.jupiter.api.Test

class LowRamCatalogTest {

    private fun model(
        name: String,
        sizeMb: Long,
        ramNote: String?,
        recommended: Boolean = false,
        comingSoon: Boolean = false,
    ): AllowlistedModel = AllowlistedModel(
        name = name,
        displayName = name,
        modelFile = "$name.litertlm",
        sizeInBytes = sizeMb * 1024 * 1024,
        ramNote = ramNote,
        recommended = recommended,
        comingSoon = comingSoon,
    )

    @Test
    fun `parses minimum RAM from free-text notes`() {
        assertThat(LowRamCatalog.minRamGb("From ~2 GB RAM")).isEqualTo(2f)
        assertThat(LowRamCatalog.minRamGb("6 GB or more recommended")).isEqualTo(6f)
        assertThat(LowRamCatalog.minRamGb(null)).isNull()
        assertThat(LowRamCatalog.minRamGb("no number")).isNull()
    }

    @Test
    fun `2 GB phone gets small models smallest first, never 4 GB+ picks`() {
        val models = listOf(
            model("e2b", 2468, "From ~4 GB RAM", recommended = true),
            model("g1b", 557, "From ~2 GB RAM", recommended = true),
            model("g270m", 290, "From ~1 GB RAM"),
            model("q05", 521, "From ~2 GB RAM", comingSoon = true),
        )
        val result = LowRamCatalog.recommendedFor(models, deviceTotalGb = 1.8f, lowRam = true)
        assertThat(result.map { it.name }).containsExactly("g270m", "g1b").inOrder()
    }

    @Test
    fun `high-end phone keeps the curated set only`() {
        val models = listOf(
            model("e2b", 2468, "From ~4 GB RAM", recommended = true),
            model("g270m", 290, "From ~1 GB RAM"),
            model("big", 7000, "12 GB or more recommended", recommended = true),
        )
        val result = LowRamCatalog.recommendedFor(models, deviceTotalGb = 7.6f, lowRam = false)
        assertThat(result.map { it.name }).containsExactly("e2b")
    }
}
