package com.warped.ui.chat.imagegen

/**
 * High-precision bilingual (ES + EN) intent detector so users can generate
 * images naturally from normal chat or hands-free voice without switching
 * screens or toggling modes manually.
 *
 * Conservative by design: matches explicit imperative commands ("genera una
 * imagen de...", "dibújame...", "create an image of...", "/imagine ...") and
 * ignores informational questions ("how do I generate an image?", "cómo se
 * crea una imagen?") so normal chat never misfires.
 */
object ImageIntentDetector {

    private val SLASH_COMMAND = Regex(
        """^/(?:imagine|image|imagen|draw|dibuja)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    // Optional conversational lead-in common in hands-free voice ("por favor", "oye warped", "hey, can you")
    private const val LEAD_IN =
        """(?:(?:hey|hi|ok|okay|oye|hola|warped|please|por\s+favor|puedes|podr[ií]as|can\s+you|could\s+you|would\s+you)\b[\s,]*)*"""

    private val SPANISH_IMAGE_VERB = Regex(
        """^$LEAD_IN(?:gen[eé]ra(?:me)?|crea(?:me)?|haz(?:me)?|dise[ñn]a(?:me)?)\s+(?:una?\s+)?(?:imagen|foto(?:graf[ií]a)?|ilustraci[oó]n|dibujo)\s+(?:de|del|con|sobre)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val SPANISH_DRAW_VERB = Regex(
        """^$LEAD_IN(?:dib[uú]ja(?:me)?|p[ií]nta(?:me)?|il[uú]stra(?:me)?)\s+(?:(?:un|una|unos|unas|el|la|los|las|a)\s+)?(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val ENGLISH_IMAGE_VERB = Regex(
        """^$LEAD_IN(?:generate|create|make|render)\s+(?:me\s+)?(?:an?\s+)?(?:image|picture|photo(?:graph)?|illustration|drawing|artwork)\s+(?:of|with|showing|depicting)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val ENGLISH_DRAW_VERB = Regex(
        """^$LEAD_IN(?:draw|paint|sketch)\s+(?:me\s+)?(?:(?:a|an|the)\s+)(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    // Guard against meta-questions / coding requests ("how do I draw...", "cómo genero una imagen en Python?")
    private val QUESTION_OR_CODE_GUARD = Regex(
        """^(?:how|what|why|when|where|explain|tell\s+me|c[oó]mo|qu[eé]|por\s+qu[eé]|cu[aá]ndo|explica(?:me)?|dime)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val CODE_TARGET_GUARD = Regex(
        """\b(?:python|kotlin|java|javascript|html|css|svg|canvas|code|c[oó]digo|script|api|funcion|funci[oó]n|diagrama\s+uml|mermaid)\b""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Extracts the image prompt if [text] is an explicit image-generation
     * request, or returns `null` if it should be handled as normal chat.
     */
    fun extractPrompt(text: String): String? {
        val cleaned = text.trim()
        if (cleaned.length < 4) return null

        SLASH_COMMAND.matchEntire(cleaned)?.let { m ->
            return m.groupValues[1].trim().takeIf { it.length >= 2 }
        }

        if (QUESTION_OR_CODE_GUARD.containsMatchIn(cleaned)) return null
        if (CODE_TARGET_GUARD.containsMatchIn(cleaned)) return null

        val match = SPANISH_IMAGE_VERB.matchEntire(cleaned)
            ?: ENGLISH_IMAGE_VERB.matchEntire(cleaned)
            ?: SPANISH_DRAW_VERB.matchEntire(cleaned)
            ?: ENGLISH_DRAW_VERB.matchEntire(cleaned)
            ?: return null

        val prompt = match.groupValues[1]
            .trim()
            .trimEnd('.', '?', '!', '¿', '¡')
            .trim()

        return prompt.takeIf { it.length >= 2 }
    }
}
