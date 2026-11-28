package com.warped.domain.rag

import com.google.common.truth.Truth.assertThat
import com.warped.domain.model.ContextWindow
import org.junit.jupiter.api.Test

class LibraryBudgetTest {

    private fun chunk(id: Long, len: Int, name: String = "notes.md") =
        RetrievedChunk(id, 1, name, id.toInt(), "word ".repeat(len / 5 + 1).take(len), 1.0 / id)

    @Test
    fun `budget is 35 percent of the input budget in chars`() {
        val input = ContextWindow.inputBudget(4096, 1024)
        assertThat(LibraryBudget.budgetChars(4096, 1024)).isEqualTo((input * 0.35).toInt() * 3)
        // Tiny contexts still get the ContextWindow floor, never zero.
        assertThat(LibraryBudget.budgetChars(256, 1024)).isGreaterThan(0)
    }

    @Test
    fun `fits whole chunks in rank order within the budget`() {
        val budget = 2000
        val fitted = LibraryBudget.fit((1L..6L).map { chunk(it, 500) }, budget)
        assertThat(fitted.map { it.chunkId }).containsExactly(1L, 2L, 3L).inOrder()
        val used = LibraryBudget.ENVELOPE_CHARS + fitted.mapIndexed { i, c ->
            LibraryPrompt.excerptHeader(i, c).length + 2 + c.text.length
        }.sum()
        assertThat(used).isAtMost(budget)
    }

    @Test
    fun `skips an oversized chunk but keeps a later one that fits`() {
        val fitted = LibraryBudget.fit(listOf(chunk(1, 300), chunk(2, 5000), chunk(3, 300)), 1200)
        assertThat(fitted.map { it.chunkId }).containsExactly(1L, 3L).inOrder()
    }

    @Test
    fun `truncates the best chunk when nothing fits whole`() {
        val budget = LibraryBudget.budgetChars(1024, 512)
        val fitted = LibraryBudget.fit(listOf(chunk(1, 800)), budget)
        assertThat(fitted).hasSize(1)
        assertThat(fitted.single().text).endsWith("…")
        assertThat(LibraryBudget.ENVELOPE_CHARS + LibraryPrompt.excerptHeader(0, fitted.single()).length + 2 + fitted.single().text.length)
            .isAtMost(budget)
    }

    @Test
    fun `returns nothing when even a minimal excerpt cannot fit`() {
        assertThat(LibraryBudget.fit(listOf(chunk(1, 800)), LibraryBudget.ENVELOPE_CHARS + 50)).isEmpty()
    }

    @Test
    fun `caps the number of excerpts and skips blank text`() {
        val many = (1L..20L).map { chunk(it, 50) }
        assertThat(LibraryBudget.fit(many, 100_000)).hasSize(LibraryBudget.MAX_CHUNKS)
        val blank = RetrievedChunk(9, 1, "a", 0, "   ", 1.0)
        assertThat(LibraryBudget.fit(listOf(blank), 100_000)).isEmpty()
    }
}
