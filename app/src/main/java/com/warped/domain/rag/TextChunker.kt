package com.warped.domain.rag

/**
 * One chunk of a library document. [text] is the EXACT substring
 * `source[start, start + text.length)` (untrimmed) so the source can be
 * rebuilt from the stored chunks alone ([TextChunker.reconstruct]); trim at
 * render time.
 */
data class TextChunk(val ordinal: Int, val start: Int, val text: String)

/**
 * Library RAG: paragraph-aware chunker with overlap.
 *
 * Each chunk is at most [maxChars] long. The cut point prefers, in order, the
 * last paragraph break (blank line), the last sentence end, the last
 * whitespace — each only when it leaves at least [minChars] in the chunk —
 * and falls back to a hard cut at [maxChars]. The next chunk starts
 * [overlapChars] before the previous end, snapped forward to a word start, so
 * a fact split across a boundary still lands whole in one chunk.
 *
 * Defaults (~500–800 chars, 120 overlap) keep one chunk ≈ 200 tokens — small
 * enough that 1–2 chunks fit a 1k-token window on a 2 GB phone. Pure Kotlin.
 */
object TextChunker {

    const val DEFAULT_MAX_CHARS = 800
    const val DEFAULT_MIN_CHARS = 500
    const val DEFAULT_OVERLAP_CHARS = 120

    private val PARAGRAPH_BREAK = Regex("\\n[ \\t]*\\n")
    private val SENTENCE_END = Regex("[.!?…。](?=\\s)")

    fun chunk(
        text: String,
        maxChars: Int = DEFAULT_MAX_CHARS,
        minChars: Int = DEFAULT_MIN_CHARS,
        overlapChars: Int = DEFAULT_OVERLAP_CHARS,
    ): List<TextChunk> {
        require(maxChars > 0 && minChars in 0..maxChars && overlapChars in 0 until maxChars)
        val n = text.length
        if (text.isBlank()) return emptyList()
        // Boundary = index right AFTER the break/sentence (chunk end, exclusive).
        val paragraphEnds = PARAGRAPH_BREAK.findAll(text).map { it.range.last + 1 }.toList()
        val sentenceEnds = SENTENCE_END.findAll(text).map { it.range.last + 1 }.toList()

        val out = mutableListOf<TextChunk>()
        var start = 0
        var prevEnd = 0
        while (start < n) {
            if ((start until n).all { text[it].isWhitespace() }) break
            val limit = minOf(n, start + maxChars)
            val end = if (limit == n) {
                n
            } else {
                val lower = maxOf(start + minChars, prevEnd + 1)
                lastIn(paragraphEnds, lower, limit)
                    ?: lastIn(sentenceEnds, lower, limit)
                    ?: lastWhitespace(text, lower, limit)
                    ?: safeCut(text, limit)
            }
            out += TextChunk(out.size, start, text.substring(start, end))
            if (end >= n) break
            prevEnd = end
            var next = end - overlapChars
            if (next <= start) {
                next = end
            } else {
                // Snap forward to the start of the next word (never past end).
                while (next < end && !text[next - 1].isWhitespace()) next++
            }
            start = next
        }
        return out
    }

    /** Rebuilds the source text from chunks ordered by ordinal (overlaps removed). */
    fun reconstruct(chunks: List<TextChunk>): String {
        val sb = StringBuilder()
        for (c in chunks.sortedBy { it.ordinal }) {
            val skip = sb.length - c.start
            when {
                skip <= 0 -> sb.append(c.text)
                skip < c.text.length -> sb.append(c.text, skip, c.text.length)
            }
        }
        return sb.toString()
    }

    private fun lastIn(sorted: List<Int>, lower: Int, upper: Int): Int? =
        sorted.lastOrNull { it in lower..upper }

    private fun lastWhitespace(text: String, lower: Int, upper: Int): Int? {
        var i = upper
        while (i > lower) {
            if (text[i - 1].isWhitespace()) return i
            i--
        }
        return null
    }

    /** Never split a surrogate pair on a hard cut. */
    private fun safeCut(text: String, limit: Int): Int =
        if (limit in 1 until text.length && text[limit - 1].isHighSurrogate()) limit - 1 else limit
}
