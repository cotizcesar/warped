package com.warped.domain.rag

import java.text.Normalizer

/**
 * Library RAG: lexical tokenizer shared by indexing and querying (both sides
 * MUST use the same function or BM25 terms never meet).
 *
 * - lowercases and folds accents (NFD + drop combining marks: "Canción" and
 *   "cancion" are the same term; ñ folds to n),
 * - splits on anything that is not a letter or digit,
 * - drops 1-char tokens and a small EN + ES stopword list,
 * - applies a deliberately light plural strip (trailing "s" on tokens of
 *   5+ chars) so "documentos"/"documento" and "models"/"model" meet without
 *   a full stemmer.
 *
 * Pure Kotlin (java.text is on both the JVM and Android) — unit-tested.
 */
object TextTokenizer {

    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{Nd}]+")

    /** Accent-folded stopwords (stored already folded). */
    val STOPWORDS: Set<String> = setOf(
        // English
        "the", "a", "an", "and", "or", "of", "to", "in", "on", "at", "for", "by", "with",
        "is", "are", "was", "were", "be", "been", "it", "its", "this", "that", "these", "those",
        "as", "from", "but", "not", "do", "does", "did", "what", "which", "who", "how", "why",
        "when", "where", "about", "can", "my", "me", "i", "you", "your", "we", "our", "they",
        "their", "there", "has", "have", "had", "if", "so", "than", "then", "into", "will",
        // Spanish (folded: "qué" -> "que", "cómo" -> "como", ...)
        "el", "la", "los", "las", "un", "una", "unos", "unas", "y", "o", "de", "del", "al",
        "en", "por", "para", "con", "sin", "que", "es", "son", "fue", "ser", "se", "su", "sus",
        "lo", "le", "les", "mi", "mis", "tu", "tus", "como", "cual", "cuales", "quien",
        "donde", "cuando", "esto", "esta", "este", "estos", "estas", "eso", "esa", "ese",
        "hay", "pero", "mas", "muy", "ya", "si", "no", "me", "te", "nos", "yo",
    )

    fun fold(text: String): String =
        COMBINING_MARKS.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD), "")

    fun tokenize(text: String, dropStopwords: Boolean = true): List<String> {
        if (text.isBlank()) return emptyList()
        return NON_WORD.split(fold(text))
            .asSequence()
            .filter { it.length > 1 }
            .filter { !dropStopwords || it !in STOPWORDS }
            .map(::stem)
            .toList()
    }

    private fun stem(token: String): String =
        if (token.length >= 5 && token.endsWith('s') && !token.endsWith("ss")) token.dropLast(1) else token
}
