package com.warped.domain.repository

import com.warped.domain.rag.LibraryDocument
import com.warped.domain.rag.LibraryImportResult
import com.warped.domain.rag.RetrievedChunk
import kotlinx.coroutines.flow.Flow

/** Local document Library for offline RAG (chunks live in the encrypted Room DB). */
interface LibraryRepository {
    fun observeDocuments(): Flow<List<LibraryDocument>>

    /** Imports a SAF document uri: read, sanitize, chunk, index. */
    suspend fun importDocument(uri: String): LibraryImportResult

    /** Re-reads the source (falls back to the stored chunks) and rebuilds the index. */
    suspend fun reindex(documentId: Long): LibraryImportResult

    suspend fun delete(documentId: Long)

    /** BM25 top-[topK] chunks for [query]; empty when nothing matches. */
    suspend fun search(query: String, topK: Int): List<RetrievedChunk>
}
