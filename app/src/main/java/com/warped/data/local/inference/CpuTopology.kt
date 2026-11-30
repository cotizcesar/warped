package com.warped.data.local.inference

import java.io.File

/**
 * Detects heterogeneous big.LITTLE performance-core counts on Android SoCs.
 *
 * Scheduling compute-bound XNNPACK / LiteRT-LM CPU threads onto efficiency
 * (LITTLE) cores causes severe barrier-synchronization stalls because fast
 * threads spin waiting on the slowest core. Pinning thread count to the
 * non-minimal-frequency core cluster (prime + performance cores) yields
 * higher token/s and lower latency with less heat.
 */
object CpuTopology {

    @Volatile
    private var cachedPerfCores: Int? = null

    /** Optimal CPU thread count for LiteRT-LM CPU inference (2..6). */
    fun optimalLlmCpuThreads(lowRam: Boolean = false): Int {
        val perf = performanceCoreCount()
        return if (lowRam) perf.coerceIn(2, 4) else perf.coerceIn(2, 6)
    }

    /** Optimal XNNPACK thread count for on-device LiteRT image generation (2..5). */
    fun optimalImageGenThreads(): Int = performanceCoreCount().coerceIn(2, 5)

    fun performanceCoreCount(): Int {
        cachedPerfCores?.let { return it }
        val detected = readCpuMaxFreqsKhz()
            ?.let(::countPerformanceCores)
            ?: (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
        cachedPerfCores = detected
        return detected
    }

    /**
     * Pure classifier for per-core max frequencies (in kHz).
     * - Heterogeneous SoC (e.g. Pixel 8: 4×1.7GHz + 4×2.37GHz + 1×2.91GHz):
     *   counts cores strictly above the minimum cluster frequency (5).
     * - Homogeneous CPU (all equal frequencies): uses half the logical cores
     *   (at least 2, capped at 6).
     */
    internal fun countPerformanceCores(maxFreqsKhz: List<Long>): Int {
        val valid = maxFreqsKhz.filter { it > 0L }
        if (valid.isEmpty()) return 4
        val minFreq = valid.min()
        val maxFreq = valid.max()
        return if (maxFreq > minFreq) {
            // Threshold slightly above minFreq to avoid minor rounding jitter.
            val threshold = minFreq + (maxFreq - minFreq) / 10L
            valid.count { it > threshold }.coerceAtLeast(2)
        } else {
            (valid.size / 2).coerceIn(2, 6)
        }
    }

    private fun readCpuMaxFreqsKhz(): List<Long>? = runCatching {
        val cpuCount = Runtime.getRuntime().availableProcessors().coerceIn(1, 32)
        val freqs = ArrayList<Long>(cpuCount)
        for (i in 0 until cpuCount) {
            val f = File("/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_max_freq")
            if (!f.canRead()) continue
            f.readText().trim().toLongOrNull()?.let { freqs += it }
        }
        freqs.takeIf { it.size >= 2 }
    }.getOrNull()
}
