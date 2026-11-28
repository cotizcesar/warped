package com.warped.domain.model

import com.warped.data.local.inference.MemoryChecker

/** Device-fit hint for a model file whose RAM needs are not curated. */
enum class DeviceFit {
    /** Fits comfortably (same size rule the catalog uses for unlabeled models). */
    GOOD,

    /** Likely loads, but only with little else running. */
    TIGHT,

    /** Estimated working set exceeds what this device can provide. */
    TOO_LARGE,

    /** Device RAM unknown. */
    UNKNOWN,
}

/**
 * Pure fit classification for uncurated (Hugging Face search) files.
 *
 * - GOOD: [LowRamCatalog.fitsBySize] (≤35% of total RAM).
 * - TIGHT: [MemoryChecker.fitsInMemory] passes against a typical free pool
 *   of half the total RAM (with the model-scaled KV reserve).
 * - TOO_LARGE otherwise.
 */
fun deviceFitFor(sizeBytes: Long, deviceTotalBytes: Long): DeviceFit {
    if (deviceTotalBytes <= 0L || sizeBytes <= 0L) return DeviceFit.UNKNOWN
    val totalGb = deviceTotalBytes / (1024f * 1024f * 1024f)
    if (LowRamCatalog.fitsBySize(sizeBytes, totalGb)) return DeviceFit.GOOD
    val typicalFree = deviceTotalBytes / 2
    val reserve = MemoryChecker.reserveFor(deviceTotalBytes, sizeBytes)
    return if (MemoryChecker.fitsInMemory(sizeBytes, typicalFree, reserve)) DeviceFit.TIGHT else DeviceFit.TOO_LARGE
}
