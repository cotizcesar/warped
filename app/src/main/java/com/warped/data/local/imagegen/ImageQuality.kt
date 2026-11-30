package com.warped.data.local.imagegen

/**
 * Quality preset for on-device image generation across both LiteRT and GGML engines.
 *
 * Defaults to [HIGH] (peak per-model fidelity: 4-step Euler Ancestral for
 * SD-Turbo, 8-step LCM for DreamShaper 8 Q8, 24-step DPM++ 2M Karras for
 * Realistic Vision V6 / epiCRealism / Anything V5 Q8).
 */
enum class ImageQuality(
    val key: String,
    val steps: Int,
    val enhanceOutput: Boolean,
) {
    FAST(key = "fast", steps = 1, enhanceOutput = true),
    BALANCED(key = "balanced", steps = 2, enhanceOutput = true),
    HIGH(key = "high", steps = 4, enhanceOutput = true);

    companion object {
        val DEFAULT: ImageQuality = HIGH

        fun fromKey(key: String?): ImageQuality =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * Output aspect ratio for GGML (`stable-diffusion.cpp`) image models.
 * Static LiteRT bundles always render at their compiled 512×512 resolution.
 */
enum class ImageAspectRatio(
    val key: String,
    val width: Int,
    val height: Int,
    val badge: String,
) {
    SQUARE(key = "square", width = 512, height = 512, badge = "1:1"),
    PORTRAIT(key = "portrait", width = 512, height = 768, badge = "2:3"),
    LANDSCAPE(key = "landscape", width = 768, height = 512, badge = "3:2");

    val shortLabel: String get() = badge

    companion object {
        val DEFAULT: ImageAspectRatio = SQUARE

        fun fromKey(key: String?): ImageAspectRatio =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
