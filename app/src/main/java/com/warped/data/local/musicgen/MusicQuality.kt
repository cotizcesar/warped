package com.warped.data.local.musicgen

import com.warped.data.local.imagegen.L10n

/**
 * Neural music generation quality presets controlling Classifier-Free Guidance,
 * nucleus (`top-p`) + `top-k` codebook pruning, and sampling temperature.
 *
 * Higher presets tighten nucleus filtering and raise CFG so Meta MusicGen Small
 * adheres more closely to prompt instrumentation and groove while suppressing
 * off-key codebook glitches.
 */
enum class MusicQuality(
    val key: String,
    val label: L10n,
    val guidanceScale: Float,
    val topK: Int,
    val topP: Float,
    val temperature: Float,
) {
    FAST(
        key = "fast",
        label = L10n("Fast", "Rápido"),
        guidanceScale = 2.8f,
        topK = 250,
        topP = 0.95f,
        temperature = 1.0f,
    ),
    BALANCED(
        key = "balanced",
        label = L10n("Balanced", "Equilibrado"),
        guidanceScale = 3.2f,
        topK = 250,
        topP = 0.92f,
        temperature = 0.95f,
    ),
    STUDIO(
        key = "studio",
        label = L10n("Studio", "Estudio"),
        guidanceScale = 3.5f,
        topK = 250,
        topP = 0.90f,
        temperature = 0.92f,
    );

    companion object {
        val DEFAULT: MusicQuality = STUDIO

        fun fromKey(key: String?): MusicQuality =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: DEFAULT
    }
}
