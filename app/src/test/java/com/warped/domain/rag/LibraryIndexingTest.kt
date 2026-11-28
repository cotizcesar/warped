package com.warped.domain.rag

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class LibraryIndexingTest {

    @Test
    fun `index pads terms so a LIKE prefilter matches whole tokens only`() {
        val chunks = LibraryIndexing.index("La facturación de marzo incluye el hosting.")
        val terms = chunks.single().paddedTerms
        assertThat(terms).isEqualTo(" facturacion marzo incluye hosting ")
        assertThat(chunks.single().termCount).isEqualTo(4)
        assertThat(terms.contains(" host ")).isFalse()
        assertThat(LibraryIndexing.unpad(terms)).containsExactly("facturacion", "marzo", "incluye", "hosting").inOrder()
    }

    @Test
    fun `query terms are distinct and capped`() {
        assertThat(LibraryIndexing.queryTerms("hosting Hosting HÓSTING marzo")).containsExactly("hosting", "marzo")
        val long = (1..40).joinToString(" ") { "term$it" }
        assertThat(LibraryIndexing.queryTerms(long)).hasSize(LibraryIndexing.MAX_QUERY_TERMS)
    }

    @Test
    fun `scan sql binds every value as an argument`() {
        val (sql, args) = LibraryIndexing.scanSql(listOf("alpha", "beta"), afterId = 42, limit = 500)
        assertThat(sql).isEqualTo(
            "SELECT id, terms FROM library_chunks WHERE id > ? AND (terms LIKE ? OR terms LIKE ?) ORDER BY id ASC LIMIT ?",
        )
        assertThat(args.toList()).containsExactly(42L, "% alpha %", "% beta %", 500).inOrder()
        assertThat(sql).doesNotContain("alpha")
    }
}
