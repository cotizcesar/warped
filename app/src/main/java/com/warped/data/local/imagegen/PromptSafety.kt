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
    private val MINOR = setOf(
        "child", "children", "kid", "kids", "minor", "underage", "teen", "teenager", "toddler", "infant", "baby",
        "nino", "nina", "ninos", "ninas", "menor", "menores", "adolescente", "bebe", "infantil",
    )
    private val ALWAYS_BLOCKED = setOf(
        "loli", "shota", "nude", "nudes", "nudity", "naked", "nsfw", "porn", "porno", "pornography",
        "sex", "sexual", "erotic", "explicit", "genitals", "topless", "hentai",
        "desnudo", "desnuda", "desnudos", "desnudas", "desnudez", "sexo", "erotico", "erotica", "pornografia", "genitales",
    )
    private val SUGGESTIVE_WITH_MINOR = setOf(
        "lingerie", "bikini", "underwear", "seductive", "provocative", "sensual", "fetish",
        "lenceria", "ropa", "seductor", "seductora", "provocativo", "provocativa",
    )
    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    fun isBlocked(prompt: String): Boolean {
        val words = Normalizer.normalize(prompt.lowercase(), Normalizer.Form.NFD)
            .replace(COMBINING_MARKS, "")
            .split(NON_ALNUM)
            .filter { it.isNotEmpty() }
            .toSet()
        if (words.any { it in ALWAYS_BLOCKED }) return true
        return words.any { it in MINOR } && words.any { it in SUGGESTIVE_WITH_MINOR }
    }
}
