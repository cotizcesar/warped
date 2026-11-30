package com.warped.data.grounding

/**
 * Phase 50 (WEB-05): trust-boundary sanitizer for fetched web content.
 *
 * Drops instruction-like lines (prompt-injection hijack patterns, ES + EN)
 * at line granularity and escapes delimiter collisions so fetched content
 * can never break out of the sources block or hijack the model.
 * Markdown-aware: `[text](target)` link targets allow only http(s) (and
 * protocol-relative `//` as https); javascript:/data:/vbscript: targets —
 * including case/whitespace/control-char padded variants — are stripped to
 * bare `[text]`. Relative targets are kept as harmless text. Delimiter
 * escaping applies to the full string AFTER link neutralization. No fence
 * exemption: code-fence and quote lines are scanned like every other line.
 * Pure Kotlin — no Android imports, unit-testable on the JVM.
 */
object WebContextSanitizer {

    private val INVISIBLE_AND_BIDI = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]")

    private val HIJACK_PATTERNS = listOf(
        Regex("(?i)^(ignore|olvida|disregard).{0,40}(previous|anterior|anteriores|instructions|instrucciones)"),
        Regex("(?i)you are now|eres ahora|actúa como|actua como"),
        Regex("(?i)^system\\s*:"),
        Regex("(?i)as an ai|como ia|como una ia"),
    )

    private val MARKDOWN_LINK = Regex("\\[([^\\[\\]]*)\\]\\(((?:[^()]|\\([^()]*\\))*)\\)")

    private val QUOTE_PREFIX = Regex("^(>\\s*)+")

    private val DELIMITER_ESCAPES = listOf(
        Regex("(?i)\\[WEB\\s+CONTEXT") to "[WEB-CONTEXT",
        Regex("(?i)\\[FIN\\s+WEB\\s+CONTEXT") to "[FIN-WEB-CONTEXT",
        Regex("(?i)\\[END\\s+WEB\\s+CONTEXT") to "[END-WEB-CONTEXT",
        Regex("(?i)\\[DOCUMENT\\s+CONTEXT") to "[DOCUMENT-CONTEXT",
        Regex("(?i)---\\s*Source\\s*\\[") to "--- Source-[",
        Regex("(?i)---\\s*End\\s+of\\s+sources\\s*---") to "--- End-of-sources ---",
        Regex("(?i)---\\s*Document\\s*:") to "--- Document-:",
        Regex("(?i)---\\s*End\\s+of\\s+document\\s*---") to "--- End-of-document ---",
    )

    private fun isAllowedLinkTarget(target: String): Boolean {
        if (target.startsWith("http://", ignoreCase = true) ||
            target.startsWith("https://", ignoreCase = true)
        ) {
            return true
        }
        // Allow scheme-less relative URLs (no ':' before first '/', '?', '#').
        val colon = target.indexOf(':')
        if (colon < 0) return true
        val firstDelimiter = target.indexOfAny(charArrayOf('/', '?', '#'))
        return firstDelimiter in 0 until colon
    }

    fun sanitize(text: String): String {
        val cleaned = INVISIBLE_AND_BIDI.replace(text, "")
        val neutralized = MARKDOWN_LINK.replace(cleaned) { m ->
            val label = m.groupValues[1]
            val unwrapped = m.groupValues[2].trim().removePrefix("<").removeSuffix(">")
            val target = unwrapped.trim { it <= ' ' || it.isWhitespace() }.trim('\u0000')
            when {
                target.startsWith("//") -> "[$label](https:$target)"
                isAllowedLinkTarget(target) -> m.value
                else -> "[$label]"
            }
        }
        val kept = neutralized.split("\n").filter { line ->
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
}
