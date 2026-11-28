package com.warped.data.local.imagegen

import kotlin.math.exp

/**
 * Turns runner step counts into an honest progress bar. Steps are far from
 * uniform: on a Pixel 8 the text encoder takes ~1 s, the UNet ~10 s and the
 * single VAE decode ~60 s. Counting steps would jump to 95% and then freeze
 * for a minute, so the last (decode) step is time-based instead: it eases
 * towards 98% using how long the previous decode took on this device.
 */
object ImageProgressEstimator {
    enum class Stage { PREPARE, ENCODE, DENOISE, DECODE }

    data class View(val fraction: Float, val stage: Stage)

    /** Share of the bar for everything before the decode. */
    private const val PRE_DECODE_SHARE = 0.16f

    /** First decode on a device has no history: a mid-range guess. */
    const val DEFAULT_DECODE_MS = 45_000L

    /**
     * @param progress last completed step (index = steps done), null before the first one.
     * @param msSinceLastStep time since that step finished.
     * @param expectedDecodeMs how long the decode took last time on this device.
     */
    fun view(progress: ImageGenProgress?, msSinceLastStep: Long, expectedDecodeMs: Long): View {
        if (progress == null || progress.total <= 1 || progress.phase == "prepare") {
            return View(0f, Stage.PREPARE)
        }
        val decodeIndex = progress.total - 1
        return when {
            progress.index >= progress.total -> View(1f, Stage.DECODE)
            progress.index == decodeIndex -> {
                val t = msSinceLastStep.coerceAtLeast(0L).toDouble() / expectedDecodeMs.coerceAtLeast(1_000L)
                // 1 - e^-1.6t: ~80% of the decode share at the expected time, never reaches 100%.
                val eased = (1.0 - exp(-1.6 * t)).toFloat()
                View(PRE_DECODE_SHARE + (0.98f - PRE_DECODE_SHARE) * eased, Stage.DECODE)
            }
            else -> View(
                PRE_DECODE_SHARE * progress.index / decodeIndex,
                if (progress.phase == "denoise") Stage.DENOISE else Stage.ENCODE,
            )
        }
    }
}
