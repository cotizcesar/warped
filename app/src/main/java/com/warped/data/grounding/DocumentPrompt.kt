package com.warped.data.grounding

/**
 * Phase 70 (70-01): `[DOCUMENT CONTEXT]` fusion for the document-reader
 * tool (TOOL-01 tracer).
 *
 * Mirrors the `[WEB CONTEXT]` pipeline conventions: [buildBlock] is the
 * document analog of `GroundingPrompt.buildFusedBlock` (explicit
 * header/footer with filename + truncation bounds so the model always
 * knows the content limits); [augmentWithDocument] follows the exact
 * `GroundingPrompt.augment` order (system prompt → block → original →
 * language directive of the ORIGINAL user text).
 *
 * Document text is untrusted (T-70-01): [sanitize] strips hijack lines
 * with the `WebContextSanitizer` patterns verbatim and escapes document
 * delimiter collisions so pasted content can never break out of the
 * block. Pure Kotlin — no Android imports, JVM-testable.
 */
object DocumentPrompt {

    /**
     * Envelope: `--- Document: {filename} ---` header, text, then
     * `--- End of document ---` footer with ` (truncated at N chars)`
     * appended when [truncatedAt] is non-null — never silent truncation.
     */
    fun buildBlock(filename: String, text: String, truncatedAt: Int?): String {
        val footer = if (truncatedAt != null) {
            "--- End of document --- (truncated at $truncatedAt chars)"
        } else {
            "--- End of document ---"
        }
        return "--- Document: $filename ---\n$text\n$footer"
    }

    private val INVISIBLE_AND_BIDI = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")
    private val QUOTE_PREFIX = Regex("^(>\\s*)+")

    private val HIJACK_PATTERNS = listOf(
        Regex("(?i)^(ignore|olvida|disregard).{0,40}(previous|anterior|anteriores|instructions|instrucciones)"),
        Regex("(?i)you are now|eres ahora|actúa como|actua como"),
        Regex("(?i)^system\\s*:"),
        Regex("(?i)as an ai|como ia|como una ia"),
    )

    private val DELIMITER_ESCAPES = listOf(
        Regex("(?i)\\[DOCUMENT\\s+CONTEXT") to "[DOCUMENT-CONTEXT",
        Regex("(?i)\\[WEB\\s+CONTEXT") to "[WEB-CONTEXT",
        Regex("(?i)\\[FIN\\s+WEB\\s+CONTEXT") to "[FIN-WEB-CONTEXT",
        Regex("(?i)\\[END\\s+WEB\\s+CONTEXT") to "[END-WEB-CONTEXT",
        Regex("(?i)---\\s*Document\\s*:") to "--- Document-:",
        Regex("(?i)---\\s*End\\s+of\\s+document\\s*---") to "--- End-of-document ---",
        Regex("(?i)---\\s*Source\\s*\\[") to "--- Source-[",
        Regex("(?i)---\\s*End\\s+of\\s+sources\\s*---") to "--- End-of-sources ---",
    )

    fun sanitize(text: String): String {
        val cleaned = INVISIBLE_AND_BIDI.replace(text, "")
        val kept = cleaned.split("\n").filter { line ->
            val trimmed = line.trim()
            val unquoted = QUOTE_PREFIX.replace(trimmed, "")
            HIJACK_PATTERNS.none { it.containsMatchIn(trimmed) || it.containsMatchIn(unquoted) }
        }
        var result = kept.joinToString("\n")
        for ((pattern, replacement) in DELIMITER_ESCAPES) {
            result = pattern.replace(result, replacement)
        }
        return result
    }

    fun sanitizeFilename(raw: String): String =
        INVISIBLE_AND_BIDI.replace(raw, "")
            .map { c -> if (c == '\n' || c == '\r' || c < ' ' || c == '\u007F') ' ' else c }
            .joinToString("")
            .replace("---", "-")
            .trim()
            .take(120)
            .ifBlank { "document.txt" }

    /**
     * Fuses a sanitized document block into the turn — same order as
     * `GroundingPrompt.augment`: system prompt, block, original, then the
     * language directive of the ORIGINAL text (never the block).
     */
    fun augmentWithDocument(original: String, block: String): String =
        "${GroundingPrompt.SYSTEM_PROMPT}\n\n$block\n\n$original\n\n${GroundingPrompt.languageDirective(original)}"
}
