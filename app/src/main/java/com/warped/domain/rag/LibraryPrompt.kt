package com.warped.domain.rag

import com.warped.data.grounding.DocumentPrompt
import com.warped.data.grounding.GroundingPrompt
import com.warped.domain.model.DOCUMENT_SOURCE_PREFIX
import com.warped.domain.model.GroundedSource
import com.warped.domain.model.GroundedSourceStatus

/**
 * Library RAG: `[LIBRARY CONTEXT]` block + fusion into the user turn.
 *
 * Mirrors [DocumentPrompt] / [GroundingPrompt]: explicit header/footer per
 * excerpt so the model knows the bounds, untrusted text sanitized (hijack
 * lines dropped, delimiters escaped), and the language directive of the
 * ORIGINAL user text. Excerpts are cited `[L1]`, `[L2]` — a separate
 * namespace from web sources `[1]`, `[2]` so both can coexist in one turn.
 */
object LibraryPrompt {

    const val SYSTEM_PROMPT =
        "The user's own documents may answer this. Use the library excerpts below when relevant " +
            "and cite them with their [L1]/[L2] markers. If the excerpts do not contain the answer, " +
            "say so instead of guessing."

    const val HEADER = "[LIBRARY CONTEXT]"
    const val FOOTER = "--- End of library ---"

    /** `[L{n}]` marker for the 0-based position [index]. */
    fun marker(index: Int): String = "[L${index + 1}]"

    /** Human label used for citations and the Sources row: `[L1] notes.md #3`. */
    fun label(index: Int, chunk: RetrievedChunk): String =
        "${marker(index)} ${chunk.documentName} #${chunk.ordinal + 1}"

    /** Excerpt header (also used by the budget to price an excerpt). */
    fun excerptHeader(index: Int, chunk: RetrievedChunk): String = "--- ${label(index, chunk)} ---"

    fun sanitize(text: String): String =
        DocumentPrompt.sanitize(text)
            .replace("[LIBRARY CONTEXT", "[LIBRARY-CONTEXT")
            .replace("--- [L", "--- (L")
            .replace(FOOTER, "--- End-of-library ---")
            .trim()

    fun buildBlock(chunks: List<RetrievedChunk>): String =
        (listOf(HEADER) + chunks.mapIndexed { i, c -> "${excerptHeader(i, c)}\n${sanitize(c.text)}" } + FOOTER)
            .joinToString("\n\n")

    /**
     * Fuses [block] into the outgoing turn. When [current] is still the
     * plain [original] the turn gets the full envelope (prompt, block,
     * original, language directive); when an earlier stage (web grounding /
     * attached document) already augmented it, the library block is
     * prepended and the existing directive stays last.
     */
    fun fuse(current: String, original: String, block: String): String =
        if (current == original) {
            "$SYSTEM_PROMPT\n\n$block\n\n$original\n\n${GroundingPrompt.languageDirective(original)}"
        } else {
            "$SYSTEM_PROMPT\n\n$block\n\n$current"
        }

    /** Sources rows (reuse the `doc:` document-source UI: filename label, preview, no browser). */
    fun sources(chunks: List<RetrievedChunk>): List<GroundedSource> = chunks.mapIndexed { i, c ->
        GroundedSource(
            url = DOCUMENT_SOURCE_PREFIX + label(i, c),
            extractedText = sanitize(c.text),
            status = GroundedSourceStatus.OK,
        )
    }
}
