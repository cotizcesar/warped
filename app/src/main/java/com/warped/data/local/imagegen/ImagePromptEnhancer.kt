package com.warped.data.local.imagegen

/**
 * Lightweight, model-aware prompt conditioning helper for CLIP (77-token window).
 * Keeps the user's subject front-and-center and enriches short, underspecified
 * free prompts with style-matched quality cues without overriding explicit
 * artistic styles or blowing past CLIP's token cap.
 */
object ImagePromptEnhancer {

    private val WHITESPACE = Regex("\\s+")
    private val STYLE_OR_QUALITY_CUES = Regex(
        "\\b(lighting|light|cinematic|studio|sharp|detailed|high quality|masterpiece|" +
            "watercolor|oil painting|sketch|doodle|pixel art|anime|cartoon|3d render|" +
            "claymation|diorama|vector|logo|poster|photograph|photo|film|macro|bokeh)\\b",
        RegexOption.IGNORE_CASE,
    )

    private const val MAX_WORDS_FOR_ENRICHMENT = 18
    private const val QUALITY_SUFFIX = "sharp focus, rich detail, natural lighting, clean composition"
    private const val PHOTOREAL_SUFFIX = "RAW photo, 85mm lens, natural skin texture, crisp focus, balanced lighting, realistic depth of field"
    private const val ANIME_SUFFIX = "masterpiece, best quality, crisp anime cel shading, expressive eyes, luminous lighting, fine line art"

    fun enhance(
        prompt: String,
        isTemplate: Boolean = false,
        isImg2Img: Boolean = false,
        styleFamily: ImageBundles.StyleFamily = ImageBundles.StyleFamily.GENERAL,
    ): String {
        val cleaned = prompt
            .replace(WHITESPACE, " ")
            .replace(" ,", ",")
            .trim()
        if (cleaned.isEmpty() || isTemplate || isImg2Img) return cleaned

        val wordCount = cleaned.split(' ').count { it.isNotBlank() }
        if (wordCount > MAX_WORDS_FOR_ENRICHMENT) return cleaned
        if (STYLE_OR_QUALITY_CUES.containsMatchIn(cleaned)) return cleaned

        val suffix = when (styleFamily) {
            ImageBundles.StyleFamily.PHOTOREAL -> PHOTOREAL_SUFFIX
            ImageBundles.StyleFamily.ANIME -> ANIME_SUFFIX
            ImageBundles.StyleFamily.GENERAL -> QUALITY_SUFFIX
        }
        val separator = if (cleaned.endsWith(",") || cleaned.endsWith(".")) " " else ", "
        return "$cleaned$separator$suffix"
    }
}
