package com.warped.data.local.imagegen

import java.text.Normalizer

/**
 * Minimal prompt guard for local image generation (Google Play AI-generated
 * content policy: prevent sexual content involving minors and explicit
 * sexual imagery). The model has no built-in safety checker, so obviously
 * disallowed prompts are refused before generation; users can also report
 * outputs. Accent/case-insensitive, EN + ES. Pure (unit-tested).
 */
object PromptSafety {
    private val MINOR = listOf(
        "child", "children", "kid", "kids", "minor", "underage", "teen", "teenager", "loli", "shota", "toddler", "infant", "baby",
        "nino", "nina", "ninos", "ninas", "menor", "menores", "adolescente", "bebe", "infantil",
    )
    private val SEXUAL = listOf(
        "nude", "naked", "nsfw", "porn", "porno", "sex", "sexual", "erotic", "explicit", "genitals", "topless", "hentai",
        "desnudo", "desnuda", "desnudos", "sexo", "erotico", "erotica", "pornografia", "genitales",
    )

    fun isBlocked(prompt: String): Boolean {
        val words = Normalizer.normalize(prompt.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()
        val sexual = words.any { it in SEXUAL }
        val minor = words.any { it in MINOR }
        // Explicit sexual imagery is refused outright; minors + sexual always.
        return sexual || (minor && sexual)
    }
}
