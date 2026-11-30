package com.warped.data.local.imagegen

import kotlin.math.abs

/**
 * Calibrated post-processing for on-device INT8 SD-Turbo VAE outputs.
 *
 * INT8 VAE decoding introduces slight softness and mild contrast compression
 * compared to FP16 PyTorch decoding. This stage operates in pure float CHW
 * space ([0, 1]) in ~15 ms on mobile CPU:
 * 1. Conservative auto-levels on Rec.709 luminance (0.5%–99.5% stretch capped
 *    at 1.08× gain) to remove haze without clipping highlights or shadows.
 * 2. Luminance-only 3×3 unsharp mask with noise threshold to restore crisp
 *    edges and micro-detail without color fringing or flat-area noise.
 */
object ImagePostProcessor {

    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f

    private const val LOW_PERCENTILE = 0.005f
    private const val HIGH_PERCENTILE = 0.995f
    private const val MAX_BLACK_SHIFT = 0.04f
    private const val MAX_CONTRAST_GAIN = 1.08f
    private const val USM_AMOUNT = 0.38f
    private const val USM_THRESHOLD = 0.012f

    /**
     * Enhances [chw] (`[3 * width * height]` in `[0, 1]`) and returns a new
     * enhanced float array. Pure and deterministic — JVM unit-testable.
     */
    fun enhance(chw: FloatArray, width: Int, height: Int): FloatArray {
        val plane = Math.multiplyExact(width, height)
        require(chw.size >= Math.multiplyExact(plane, 3)) { "CHW buffer too small for ${width}x${height}" }
        if (width < 3 || height < 3) return chw.copyOf()

        // 1. Compute luminance and 256-bin histogram for conservative contrast calibration.
        val luma = FloatArray(plane)
        val hist = IntArray(256)
        for (i in 0 until plane) {
            val r = chw[i].coerceIn(0f, 1f)
            val g = chw[plane + i].coerceIn(0f, 1f)
            val b = chw[2 * plane + i].coerceIn(0f, 1f)
            val y = LUMA_R * r + LUMA_G * g + LUMA_B * b
            luma[i] = y
            hist[(y * 255f + 0.5f).toInt().coerceIn(0, 255)]++
        }

        val lowTarget = (plane * LOW_PERCENTILE).toInt()
        val highTarget = (plane * HIGH_PERCENTILE).toInt()
        var acc = 0
        var lowBin = 0
        var highBin = 255
        for (b in 0..255) {
            acc += hist[b]
            if (acc >= lowTarget) {
                lowBin = b
                break
            }
        }
        acc = 0
        for (b in 0..255) {
            acc += hist[b]
            if (acc >= highTarget) {
                highBin = b
                break
            }
        }

        val rawBlack = (lowBin / 255f).coerceAtMost(MAX_BLACK_SHIFT)
        val rawWhite = (highBin / 255f).coerceAtLeast(rawBlack + 0.25f)
        val rawGain = (1f / (rawWhite - rawBlack)).coerceIn(1f, MAX_CONTRAST_GAIN)
        val applyLevels = rawGain > 1.005f || rawBlack > 0.004f

        val calibratedLuma = if (applyLevels) {
            FloatArray(plane) { i -> ((luma[i] - rawBlack) * rawGain).coerceIn(0f, 1f) }
        } else {
            luma
        }

        // 2. Separable 3x3 Gaussian blur [1, 2, 1] / 4 on luminance for halo-free USM.
        val horiz = FloatArray(plane)
        for (y in 0 until height) {
            val row = y * width
            horiz[row] = (3f * calibratedLuma[row] + calibratedLuma[row + 1]) * 0.25f
            for (x in 1 until width - 1) {
                val idx = row + x
                horiz[idx] = (calibratedLuma[idx - 1] + 2f * calibratedLuma[idx] + calibratedLuma[idx + 1]) * 0.25f
            }
            val last = row + width - 1
            horiz[last] = (calibratedLuma[last - 1] + 3f * calibratedLuma[last]) * 0.25f
        }

        val out = FloatArray(chw.size)
        for (y in 0 until height) {
            val rowPrev = (y - 1).coerceAtLeast(0) * width
            val row = y * width
            val rowNext = (y + 1).coerceAtMost(height - 1) * width
            for (x in 0 until width) {
                val idx = row + x
                val blur = (horiz[rowPrev + x] + 2f * horiz[idx] + horiz[rowNext + x]) * 0.25f
                val detail = calibratedLuma[idx] - blur
                val sharpenDelta = if (abs(detail) > USM_THRESHOLD) {
                    detail * USM_AMOUNT
                } else {
                    0f
                }

                val r0 = chw[idx].coerceIn(0f, 1f)
                val g0 = chw[plane + idx].coerceIn(0f, 1f)
                val b0 = chw[2 * plane + idx].coerceIn(0f, 1f)

                val r1 = if (applyLevels) ((r0 - rawBlack) * rawGain) else r0
                val g1 = if (applyLevels) ((g0 - rawBlack) * rawGain) else g0
                val b1 = if (applyLevels) ((b0 - rawBlack) * rawGain) else b0

                out[idx] = (r1 + sharpenDelta).coerceIn(0f, 1f)
                out[plane + idx] = (g1 + sharpenDelta).coerceIn(0f, 1f)
                out[2 * plane + idx] = (b1 + sharpenDelta).coerceIn(0f, 1f)
            }
        }
        return out
    }
}
