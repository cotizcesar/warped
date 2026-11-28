package com.warped.domain.rag

import com.warped.data.library.LibraryPreferences
import com.warped.domain.model.GroundedSource
import com.warped.domain.repository.LibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What a library-grounded turn carries: the `[LIBRARY CONTEXT]` block and
 * the Sources rows (`doc:[L1] file #n`) for the existing sources UI.
 */
data class LibraryContext(
    val block: String,
    val sources: List<GroundedSource>,
) {
    /** See [LibraryPrompt.fuse]. */
    fun fuse(current: String, original: String): String = LibraryPrompt.fuse(current, original, block)
}

/**
 * Library RAG entry point for the chat send path — the ONLY thing
 * `ChatViewModel` calls. Returns null (turn unchanged) when the toggle is
 * off, the query is blank, nothing matches, or anything fails: retrieval
 * must never break or delay a send beyond one bounded local query.
 */
@Singleton
class RetrieveContextUseCase @Inject constructor(
    private val repository: LibraryRepository,
    private val preferences: LibraryPreferences,
    private val reranker: ChunkReranker,
) {
    val enabled: Flow<Boolean> get() = preferences.useLibrary

    suspend operator fun invoke(query: String, contextSize: Int, maxOutputTokens: Int): LibraryContext? {
        if (query.isBlank()) return null
        return try {
            if (!preferences.useLibrary.first()) return null
            retrieve(query, contextSize, maxOutputTokens)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Library: retrieval failed — sending without library context")
            null
        }
    }

    /** Retrieval without the toggle check (also used by tests). */
    suspend fun retrieve(query: String, contextSize: Int, maxOutputTokens: Int): LibraryContext? {
        val candidates = repository.search(query, CANDIDATES)
        if (candidates.isEmpty()) return null
        val ranked = reranker.rerank(query, candidates)
        val fitted = LibraryBudget.fit(ranked, LibraryBudget.budgetChars(contextSize, maxOutputTokens))
        if (fitted.isEmpty()) return null
        return LibraryContext(LibraryPrompt.buildBlock(fitted), LibraryPrompt.sources(fitted))
    }

    private companion object {
        const val CANDIDATES = 8
    }
}
