package com.warped.domain.rag

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class Bm25RankerTest {

    private val corpus = mapOf(
        1L to "The invoice from March lists the server costs and the hosting fees.",
        2L to "Receta de la abuela: canción de cuna y pan de maíz con azúcar.",
        3L to "Hosting provider comparison: prices, uptime and support quality.",
        4L to "Meeting notes. Nothing about money here, only the roadmap.",
        5L to "La política de devoluciones permite reembolsos en 30 días.",
    )

    private fun rank(query: String, k: Int = 5): List<Long> {
        val ranker = Bm25Ranker(TextTokenizer.tokenize(query))
        corpus.forEach { (id, text) -> ranker.add(id, TextTokenizer.tokenize(text)) }
        return ranker.top(k).map { it.chunkId }
    }

    @Test
    fun `most relevant chunk ranks first`() {
        assertThat(rank("hosting invoice").first()).isEqualTo(1L)
        assertThat(rank("hosting prices uptime").first()).isEqualTo(3L)
    }

    @Test
    fun `non-matching chunks are excluded`() {
        assertThat(rank("hosting")).containsExactly(1L, 3L)
        assertThat(rank("kubernetes")).isEmpty()
    }

    @Test
    fun `accent-insensitive in both directions`() {
        // Query without accents finds accented text...
        assertThat(rank("politica devoluciones").first()).isEqualTo(5L)
        assertThat(rank("cancion maiz").first()).isEqualTo(2L)
        // ...and an accented query finds it too.
        assertThat(rank("¿Qué dice la POLÍTICA de reembolsos?").first()).isEqualTo(5L)
    }

    @Test
    fun `rare terms outweigh common ones`() {
        val ranker = Bm25Ranker(listOf("common", "rare"))
        ranker.add(1, listOf("common", "common", "filler"))
        ranker.add(2, listOf("rare", "filler", "filler"))
        repeat(8) { ranker.add(10L + it, listOf("common", "filler", "filler")) }
        assertThat(ranker.top(1).single().chunkId).isEqualTo(2L)
    }

    @Test
    fun `shorter chunk wins at equal term frequency`() {
        val ranker = Bm25Ranker(listOf("apple"))
        ranker.add(1, listOf("apple") + List(50) { "x" })
        ranker.add(2, listOf("apple", "x"))
        ranker.add(3, List(10) { "y" })
        assertThat(ranker.top(2).map { it.chunkId }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `ties break by lower id and top respects k`() {
        val ranker = Bm25Ranker(listOf("same"))
        listOf(7L, 3L, 5L).forEach { ranker.add(it, listOf("same", "x")) }
        assertThat(ranker.top(2).map { it.chunkId }).containsExactly(3L, 5L).inOrder()
        assertThat(ranker.top(0)).isEmpty()
    }

    @Test
    fun `corpus override matches feeding the full corpus`() {
        val full = Bm25Ranker(listOf("rare"))
        val prefiltered = Bm25Ranker(listOf("rare"), corpusSize = 10, corpusTotalTerms = 30)
        full.add(1, listOf("rare", "a", "b"))
        prefiltered.add(1, listOf("rare", "a", "b"))
        repeat(9) { full.add(10L + it, listOf("a", "b", "c")) }
        assertThat(prefiltered.top(1).single().score).isWithin(1e-9).of(full.top(1).single().score)
    }

    @Test
    fun `empty query ranks nothing`() {
        val ranker = Bm25Ranker(emptyList())
        ranker.add(1, listOf("a"))
        assertThat(ranker.isEmptyQuery).isTrue()
        assertThat(ranker.top(3)).isEmpty()
    }
}
