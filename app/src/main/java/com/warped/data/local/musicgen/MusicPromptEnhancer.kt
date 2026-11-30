package com.warped.data.local.musicgen

/**
 * Lightweight, deterministic prompt enhancer for Meta MusicGen Small.
 *
 * MusicGen's T5 encoder responds strongly to production and instrumentation
 * descriptors. When a user writes a short freeform prompt (e.g. "jazz piano"
 * or "epic orchestral"), this appends clean studio-mix cues while leaving rich
 * prompts and curated templates untouched.
 */
object MusicPromptEnhancer {

    private val PRODUCTION_HINTS = listOf(
        "studio", "mastered", "hi-fi", "hifi", "high fidelity",
        "crisp", "warm mix", "balanced mix", "clean mix", "vinyl",
        "lo-fi", "lofi", "bpm", "acoustic", "orchestral",
    )

    private const val STUDIO_SUFFIX =
        ", high fidelity studio recording, rich instrumentation, clean balanced mix"

    fun enhance(
        prompt: String,
        isTemplatePrompt: Boolean = false,
    ): String {
        val clean = prompt.trim()
        if (clean.isEmpty() || isTemplatePrompt) return clean
        val wordCount = clean.split(Regex("\\s+")).count { it.isNotEmpty() }
        if (wordCount > 14) return clean
        val lower = clean.lowercase()
        if (PRODUCTION_HINTS.any { it in lower }) return clean
        val trimmed = clean.trimEnd('.', ',', ';')
        return "$trimmed$STUDIO_SUFFIX"
    }
}
