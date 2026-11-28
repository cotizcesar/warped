package com.warped.domain.rag

import com.warped.domain.model.ContextWindow

/**
 * Library RAG: how much retrieved text a turn may carry.
 *
 * The library block gets at most [INPUT_SHARE] of the model's input budget
 * ([ContextWindow.inputBudget]: context minus the reply reservation), priced
 * with the same ~3 chars/token estimate [ContextWindow] uses. On a 1k
 * context with 512 reply tokens that is ~180 tokens ≈ one excerpt; on 4k it
 * is ~4–5 excerpts. Pure — unit-tested.
 */
object LibraryBudget {
    const val INPUT_SHARE = 0.35
    const val CHARS_PER_TOKEN = 3
    const val MAX_CHUNKS = 5

    /** A truncated lone excerpt shorter than this is useless — skip instead. */
    const val MIN_EXCERPT_CHARS = 160

    /** Fixed cost of the block envelope + library system prompt, in chars. */
    val ENVELOPE_CHARS: Int =
        LibraryPrompt.SYSTEM_PROMPT.length + LibraryPrompt.HEADER.length + LibraryPrompt.FOOTER.length + 8

    fun budgetChars(contextSize: Int, maxOutputTokens: Int, share: Double = INPUT_SHARE): Int =
        (ContextWindow.inputBudget(contextSize, maxOutputTokens) * share).toInt() * CHARS_PER_TOKEN

    /**
     * Greedy fit in rank order: an excerpt that does not fit is skipped (a
     * later, shorter one may still fit). When even the best excerpt does not
     * fit, it is cut at a word boundary to the remaining budget — a 1k
     * context still gets the most relevant passage instead of nothing.
     */
    fun fit(ranked: List<RetrievedChunk>, budgetChars: Int, maxChunks: Int = MAX_CHUNKS): List<RetrievedChunk> {
        var remaining = budgetChars - ENVELOPE_CHARS
        val out = mutableListOf<RetrievedChunk>()
        for (chunk in ranked) {
            if (out.size >= maxChunks) break
            val text = chunk.text.trim()
            if (text.isEmpty()) continue
            val overhead = LibraryPrompt.excerptHeader(out.size, chunk).length + 2
            val cost = overhead + text.length
            if (cost <= remaining) {
                out += chunk.copy(text = text)
                remaining -= cost
            } else if (out.isEmpty()) {
                val room = remaining - overhead
                if (room >= MIN_EXCERPT_CHARS) {
                    out += chunk.copy(text = cutAtWord(text, room))
                    remaining = 0
                }
            }
        }
        return out
    }

    private fun cutAtWord(text: String, max: Int): String {
        if (text.length <= max) return text
        val ellipsis = "…"
        val limit = max - ellipsis.length
        val space = text.lastIndexOf(' ', limit)
        val end = if (space > limit / 2) space else limit
        return text.substring(0, end).trimEnd() + ellipsis
    }
}
