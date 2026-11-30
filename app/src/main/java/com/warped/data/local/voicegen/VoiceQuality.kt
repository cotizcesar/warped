package com.warped.data.local.voicegen

import com.warped.data.local.imagegen.L10n

/**
 * Synthesis quality tier for on-device neural TTS (Supertonic flow-matching
 * denoising steps). Defaults to [STUDIO] (12 steps) for peak articulation,
 * crisp consonants, and highest speaker fidelity.
 */
enum class VoiceQuality(
    val key: String,
    val label: L10n,
    val supertonicSteps: Int,
) {
    FAST(key = "fast", label = L10n("Fast", "Rápido"), supertonicSteps = 5),
    BALANCED(key = "balanced", label = L10n("Balanced", "Equilibrado"), supertonicSteps = 8),
    STUDIO(key = "studio", label = L10n("Studio", "Estudio"), supertonicSteps = 12);

    companion object {
        val DEFAULT: VoiceQuality = STUDIO

        fun fromKey(key: String?): VoiceQuality =
            entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}
