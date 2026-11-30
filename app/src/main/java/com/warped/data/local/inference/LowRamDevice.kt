package com.warped.data.local.inference

import android.app.ActivityManager
import android.content.Context

/**
 * Single source of truth for "this is a 2–3 GB / Android Go class phone".
 * Cached: total RAM and the low-RAM flag never change at runtime.
 */
object LowRamDevice {
    /** ≤3 GiB total RAM counts as low-RAM even without the Go flag. */
    const val LOW_RAM_TOTAL_BYTES: Long = 3L * 1024L * 1024L * 1024L

    /** KV-cache cap (tokens) for low-RAM devices (matches ULTRA_LOW preset & LlamaCppEngine). */
    const val LOW_RAM_MAX_NUM_TOKENS: Int = 1024

    @Volatile
    private var cached: Boolean? = null

    fun isLowRam(context: Context): Boolean {
        cached?.let { return it }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return false
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val result = am.isLowRamDevice || (info.totalMem in 1..LOW_RAM_TOTAL_BYTES)
        cached = result
        return result
    }
}
