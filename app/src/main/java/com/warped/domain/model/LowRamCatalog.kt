package com.warped.domain.model

import com.warped.data.repository.AllowlistedModel

/**
 * Device-aware catalog curation. The curated "recommended" set is tuned for
 * mid/high-end phones (6 of 7 picks need 4–8 GB), so on a 2–3 GB phone the
 * Recommended section only listed models that could not load. Pure — tested
 * without Android.
 */
object LowRamCatalog {
    private val GB_REGEX = Regex("""(\d+(?:\.\d+)?)\s*GB""", RegexOption.IGNORE_CASE)

    /** Minimum RAM in GB parsed from the free-text `ramNote` ("From ~2 GB RAM", "6 GB or more"). */
    fun minRamGb(ramNote: String?): Float? =
        ramNote?.let { GB_REGEX.find(it)?.groupValues?.get(1)?.toFloatOrNull() }

    /** True when the model's stated minimum fits the device (unknown note ⇒ size heuristic). */
    fun fitsDevice(model: AllowlistedModel, deviceTotalGb: Float): Boolean {
        // Devices report slightly under their marketing size (2 GB → ~1.8).
        val deviceClassGb = kotlin.math.ceil(deviceTotalGb.toDouble()).toFloat()
        val min = minRamGb(model.ramNote)
        return if (min != null) {
            min <= deviceClassGb
        } else {
            fitsBySize(model.sizeInBytes, deviceTotalGb)
        }
    }

    /** Size-only heuristic: a file up to 35% of total RAM loads comfortably. */
    fun fitsBySize(sizeBytes: Long, deviceTotalGb: Float): Boolean =
        sizeBytes <= (deviceTotalGb * COMFORT_FRACTION * 1024 * 1024 * 1024).toLong()

    private const val COMFORT_FRACTION = 0.35f

    /**
     * Recommended list for this device: curated picks that fit; on low-RAM
     * devices (≤3 GB) also every downloadable small model that fits,
     * smallest first, so the section is never empty or misleading.
     */
    fun recommendedFor(
        models: List<AllowlistedModel>,
        deviceTotalGb: Float,
        lowRam: Boolean,
    ): List<AllowlistedModel> {
        if (deviceTotalGb <= 0f) return models.filter { it.recommended && !it.comingSoon }
        val usable = models.filter { !it.comingSoon && fitsDevice(it, deviceTotalGb) }
        val curated = usable.filter { it.recommended }
        if (!lowRam) return curated
        return (curated + usable.filter { !it.recommended })
            .distinctBy { it.name }
            .sortedBy { it.sizeInBytes }
    }
}
