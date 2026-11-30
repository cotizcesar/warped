package com.warped.data.local.inference

import android.app.ActivityManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class MemoryInfo(
    val availableBytes: Long,
    val totalBytes: Long,
    val usedPercent: Int
)

data class RamCheckResult(
    val hasEnough: Boolean,
    val availableBytes: Long,
    val requiredBytes: Long
)

@Singleton
class MemoryChecker @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    fun getMemoryInfo(): MemoryInfo {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val usedPct = if (memInfo.totalMem > 0L) {
            ((1.0 - memInfo.availMem.toDouble() / memInfo.totalMem) * 100).toInt().coerceIn(0, 100)
        } else {
            0
        }
        return MemoryInfo(
            availableBytes = memInfo.availMem,
            totalBytes = memInfo.totalMem,
            usedPercent = usedPct
        )
    }

    /**
     * Whether the model is loadable under current memory pressure.
     *
     * Heuristic, deliberately looser than file-size fitting: LiteRT-LM mmaps
     * weights, so residency is a fraction of the file — the real costs are
     * the resident set plus KV cache and runtime overhead. Estimated need =
     * 60% of file bytes + a fixed 512 MiB KV/overhead reserve, which must
     * fit in 90% of available RAM (10% system breathing room).
     *
     * This still blocks absurd cases (e.g. a 4.9 GB model on a 2 GB-free
     * device) but no longer rejects a 2.5 GB mmap'd model with 2.4 GB
     * available (device evidence 2026-10-01: the old file-size rule
     * blocked loads that succeed in practice). OOM under extreme pressure
     * remains possible — load failures surface as errors, never silent.
     */
    fun canLoadModel(modelSizeBytes: Long): Boolean {
        val info = getMemoryInfo()
        return fitsInMemory(modelSizeBytes, info.availableBytes, reserveFor(info.totalBytes, modelSizeBytes))
    }

    /**
     * Same check when switching away from an already-mounted model of
     * [reclaimableModelBytes]: its resident set is released before the new
     * init, so it counts as available. Without this, switching models on a
     * 2 GB phone was refused because the OLD model still occupied the RAM.
     */
    fun canLoadModel(modelSizeBytes: Long, reclaimableModelBytes: Long): Boolean {
        val info = getMemoryInfo()
        val reclaimed = reclaimableBytes(info.totalBytes, reclaimableModelBytes)
        return fitsInMemory(modelSizeBytes, info.availableBytes + reclaimed, reserveFor(info.totalBytes, modelSizeBytes))
    }

    /**
     * Android Go / ≤3 GB devices. Drives the smaller KV reserve here and the
     * ultra-low smart preset (short context ⇒ much smaller KV cache).
     */
    fun isLowRamDevice(): Boolean = LowRamDevice.isLowRam(context)

    fun shouldWarn(modelSizeBytes: Long): Boolean = shouldWarn(modelSizeBytes, 0L)

    fun shouldWarn(modelSizeBytes: Long, reclaimableModelBytes: Long): Boolean {
        val memInfo = getMemoryInfo()
        val reserve = reserveFor(memInfo.totalBytes, modelSizeBytes)
        val estimatedNeed = (modelSizeBytes * RESIDENT_FRACTION).toLong() + reserve
        val effectiveAvail = memInfo.availableBytes + reclaimableBytes(memInfo.totalBytes, reclaimableModelBytes)
        return estimatedNeed > (effectiveAvail * WARN_HEADROOM_FRACTION).toLong()
    }

    private fun reclaimableBytes(totalBytes: Long, reclaimableModelBytes: Long): Long {
        if (reclaimableModelBytes <= 0L) return 0L
        return (reclaimableModelBytes * RESIDENT_FRACTION).toLong() + reserveFor(totalBytes, reclaimableModelBytes)
    }

    companion object {
        private const val RESIDENT_FRACTION = 0.6
        private const val KV_RESERVE_BYTES = 512L * 1024L * 1024L
        /** Low-RAM devices run the ULTRA_LOW preset (≤1024 ctx) — far smaller KV cache. */
        private const val LOW_RAM_KV_RESERVE_BYTES = 256L * 1024L * 1024L
        private const val HEADROOM_FRACTION = 0.9
        private const val WARN_HEADROOM_FRACTION = 0.8
        private const val LOW_RAM_TOTAL_BYTES = LowRamDevice.LOW_RAM_TOTAL_BYTES

        private const val MIN_KV_RESERVE_BYTES = 128L * 1024L * 1024L

        /**
         * KV/runtime reserve scaled to the model: KV cache grows with layer
         * count/width, so a 270M model needs a fraction of a 4B model's.
         * A flat 512 MiB refused a 289 MB model with 737 MB free (device
         * evidence, Pixel 8, 2026-11-27) — and on 2 GB phones it blocked
         * exactly the tiny models that fit. Half the file size, clamped to
         * [128 MiB, cap], with a lower cap on low-RAM devices (short ctx).
         */
        internal fun reserveFor(totalBytes: Long, modelSizeBytes: Long = Long.MAX_VALUE): Long {
            val cap = if (totalBytes in 1..LOW_RAM_TOTAL_BYTES) LOW_RAM_KV_RESERVE_BYTES else KV_RESERVE_BYTES
            return (modelSizeBytes / 2).coerceIn(MIN_KV_RESERVE_BYTES, cap)
        }

        /**
         * Pure core of [canLoadModel] — unit-testable without Android.
         */
        internal fun fitsInMemory(
            modelSizeBytes: Long,
            availableBytes: Long,
            reserveBytes: Long = KV_RESERVE_BYTES,
        ): Boolean {
            val estimatedNeed = (modelSizeBytes * RESIDENT_FRACTION).toLong() + reserveBytes
            return estimatedNeed <= (availableBytes * HEADROOM_FRACTION).toLong()
        }
    }

    /**
     * Check if the device has enough available RAM to load a .litertlm model.
     * Uses an 80% threshold for safe model loading.
     * LiteRT-LM models typically require more RAM headroom for GPU/NPU backend overhead.
     *
     * @param modelSizeBytes The size of the .litertlm model file in bytes
     * @return true if the model can safely be loaded without OOM risk
     */
    fun canLoadLitertlmModel(modelSizeBytes: Long): Boolean {
        return canLoadModel(modelSizeBytes)
    }

    /**
     * Returns a human-readable warning message if the model exceeds 80% of available RAM.
     * Returns null if no warning is needed.
     *
     * @param modelSizeBytes The size of the .litertlm model file in bytes
     * @return Warning string or null
     */
    fun getLitertlmMemoryWarning(modelSizeBytes: Long): String? {
        val memInfo = getMemoryInfo()
        val modelMB = modelSizeBytes / (1024 * 1024)
        val availableMB = memInfo.availableBytes / (1024 * 1024)

        if (modelSizeBytes > memInfo.availableBytes * 0.8) {
            return "Warning: This model (${modelMB} MB) may not fit in available RAM " +
                    "(${availableMB} MB available). The app may crash or the model may " +
                    "fail to load. Consider downloading a smaller quantization."
        }
        if (modelSizeBytes > memInfo.availableBytes * 0.6) {
            return "Note: This model (${modelMB} MB) uses ${((modelSizeBytes.toDouble() / memInfo.availableBytes) * 100).toInt()}% " +
                    "of available RAM (${availableMB} MB). Other apps may be affected."
        }
        return null
    }
}
