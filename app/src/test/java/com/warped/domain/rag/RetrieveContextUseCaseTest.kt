package com.warped.domain.rag

import com.google.common.truth.Truth.assertThat
import com.warped.data.library.LibraryPreferences
import com.warped.domain.repository.LibraryRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class RetrieveContextUseCaseTest {

    private val hits = listOf(
        RetrievedChunk(1, 1, "manual.md", 0, "Reset the router by holding the button for ten seconds.", 3.0),
        RetrievedChunk(2, 1, "manual.md", 4, "The warranty lasts two years.", 1.0),
    )

    private fun useCase(enabled: Boolean, repo: LibraryRepository, reranker: ChunkReranker = ChunkReranker.NONE) =
        RetrieveContextUseCase(
            repo,
            mockk<LibraryPreferences> { every { useLibrary } returns flowOf(enabled) },
            reranker,
        )

    @Test
    fun `toggle off returns null without searching`() = runTest {
        val repo = mockk<LibraryRepository>()
        assertThat(useCase(false, repo)("how do I reset the router", 4096, 1024)).isNull()
        coVerify(exactly = 0) { repo.search(any(), any()) }
    }

    @Test
    fun `toggle on fuses fitted hits with citations and sources`() = runTest {
        val repo = mockk<LibraryRepository> { coEvery { search(any(), any()) } returns hits }
        val ctx = useCase(true, repo)("how do I reset the router", 4096, 1024)!!
        assertThat(ctx.block).contains("[L1] manual.md #1")
        assertThat(ctx.block).contains("[L2] manual.md #5")
        assertThat(ctx.sources.map { it.url }).containsExactly("doc:[L1] manual.md #1", "doc:[L2] manual.md #5")
        val fused = ctx.fuse("how do I reset the router", "how do I reset the router")
        assertThat(fused).contains(ctx.block)
        assertThat(fused.indexOf(ctx.block)).isLessThan(fused.indexOf("how do I reset the router"))
    }

    @Test
    fun `reranker hook decides the order`() = runTest {
        val repo = mockk<LibraryRepository> { coEvery { search(any(), any()) } returns hits }
        val ctx = useCase(true, repo, ChunkReranker { _, c -> c.reversed() })("warranty", 4096, 1024)!!
        assertThat(ctx.sources.first().url).isEqualTo("doc:[L1] manual.md #5")
    }

    @Test
    fun `no hits, blank query or failure all return null`() = runTest {
        val empty = mockk<LibraryRepository> { coEvery { search(any(), any()) } returns emptyList() }
        assertThat(useCase(true, empty)("anything", 4096, 1024)).isNull()
        assertThat(useCase(true, empty)("   ", 4096, 1024)).isNull()
        val failing = mockk<LibraryRepository> { coEvery { search(any(), any()) } throws IllegalStateException("db") }
        assertThat(useCase(true, failing)("anything", 4096, 1024)).isNull()
    }
}
