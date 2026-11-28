package com.warped.domain.rag

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TextChunkerTest {

    private fun paragraph(i: Int, words: Int = 40): String =
        (1..words).joinToString(" ") { "p${i}w$it" } + "."

    @Test
    fun `short text is a single chunk`() {
        val chunks = TextChunker.chunk("Hello world.")
        assertThat(chunks).hasSize(1)
        assertThat(chunks.single().text).isEqualTo("Hello world.")
        assertThat(chunks.single().start).isEqualTo(0)
    }

    @Test
    fun `blank text yields no chunks`() {
        assertThat(TextChunker.chunk("  \n\n  ")).isEmpty()
    }

    @Test
    fun `chunks never exceed max and are exact substrings`() {
        val text = (1..30).joinToString("\n\n") { paragraph(it) }
        val chunks = TextChunker.chunk(text)
        assertThat(chunks.size).isGreaterThan(1)
        chunks.forEachIndexed { i, c ->
            assertThat(c.ordinal).isEqualTo(i)
            assertThat(c.text.length).isAtMost(TextChunker.DEFAULT_MAX_CHARS)
            assertThat(text.substring(c.start, c.start + c.text.length)).isEqualTo(c.text)
        }
        // All but the last chunk respect the minimum.
        chunks.dropLast(1).forEach { assertThat(it.text.length).isAtLeast(TextChunker.DEFAULT_MIN_CHARS) }
    }

    @Test
    fun `cuts prefer paragraph breaks`() {
        // ~290-char paragraphs: two fit under 800, the cut lands on a blank line.
        val text = (1..12).joinToString("\n\n") { paragraph(it) }
        val chunks = TextChunker.chunk(text)
        chunks.dropLast(1).forEach { c ->
            assertThat(c.text).endsWith("\n\n")
        }
    }

    @Test
    fun `falls back to sentence then whitespace then hard cut`() {
        val sentences = (1..40).joinToString(" ") { "Sentence number $it is here." }
        sentences.let { text ->
            TextChunker.chunk(text).dropLast(1).forEach { assertThat(it.text.trimEnd()).endsWith(".") }
        }
        val noBreaks = "x".repeat(2000)
        val hard = TextChunker.chunk(noBreaks)
        assertThat(hard.first().text.length).isEqualTo(TextChunker.DEFAULT_MAX_CHARS)
        assertThat(TextChunker.reconstruct(hard)).isEqualTo(noBreaks)
    }

    @Test
    fun `consecutive chunks overlap on word boundaries`() {
        val text = (1..20).joinToString("\n\n") { paragraph(it) }
        val chunks = TextChunker.chunk(text)
        chunks.zipWithNext().forEach { (a, b) ->
            val aEnd = a.start + a.text.length
            assertThat(b.start).isLessThan(aEnd)
            assertThat(aEnd - b.start).isAtMost(TextChunker.DEFAULT_OVERLAP_CHARS)
            assertThat(text[b.start - 1].isWhitespace()).isTrue()
        }
    }

    @Test
    fun `reconstruct rebuilds the source exactly`() {
        val text = "Título: Guía\n\n" + (1..25).joinToString("\n\n") { paragraph(it, words = 15 + it * 3) }
        val chunks = TextChunker.chunk(text)
        assertThat(TextChunker.reconstruct(chunks.shuffled())).isEqualTo(text)
    }

    @Test
    fun `respects custom sizes`() {
        val text = (1..10).joinToString("\n\n") { paragraph(it) }
        val chunks = TextChunker.chunk(text, maxChars = 300, minChars = 100, overlapChars = 40)
        chunks.forEach { assertThat(it.text.length).isAtMost(300) }
        assertThat(TextChunker.reconstruct(chunks)).isEqualTo(text)
    }
}
